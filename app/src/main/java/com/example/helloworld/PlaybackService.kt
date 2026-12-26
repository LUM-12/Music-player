package com.example.helloworld

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore

class PlaybackService : Service() {

    interface Listener {
        fun onPlaybackChanged()
    }

    inner class LocalBinder : Binder() {
        fun getService(): PlaybackService = this@PlaybackService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager by lazy {
        getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private lateinit var mediaSession: MediaSession

    private val library = mutableListOf<Track>()
    private val queue = mutableListOf<Track>()
    val tracks: List<Track> get() = library
    var queueLoaded = false
        private set
    var currentIndex = -1
        private set

    private var player: MediaPlayer? = null
    private var consecutiveFailures = 0
    private var hasAudioFocus = false
    private var ducked = false
    private var resumeOnFocusGain = false
    private var isForeground = false
    private var noisyReceiverRegistered = false
    private var listener: Listener? = null
    private var currentArt: Bitmap? = null
    private lateinit var albumArtLoader: AlbumArtLoader

    val isPlaying: Boolean
        get() = player?.isPlaying == true

    fun currentTrack(): Track? = queue.getOrNull(currentIndex)

    fun currentPosition(): Int {
        val mp = player ?: return 0
        return runCatching { mp.currentPosition }.getOrDefault(0).coerceAtLeast(0)
    }

    fun currentDuration(): Int {
        val mp = player ?: return 0
        return runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(0)
    }

    fun seekTo(positionMs: Int) {
        val mp = player ?: return
        val duration = currentDuration()
        val target = if (duration > 0) {
            positionMs.coerceIn(0, duration)
        } else {
            positionMs.coerceAtLeast(0)
        }
        runCatching { mp.seekTo(target) }
        notifyPlaybackChanged()
    }

    private val audioPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            android.Manifest.permission.READ_MEDIA_AUDIO
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                if (ducked) {
                    player?.setVolume(1f, 1f)
                    ducked = false
                }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    val mp = player
                    if (mp != null && !mp.isPlaying) {
                        mp.start()
                        notifyPlaybackChanged()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val mp = player
                if (mp != null && mp.isPlaying) {
                    resumeOnFocusGain = true
                    mp.pause()
                    notifyPlaybackChanged()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                val mp = player
                if (mp != null && mp.isPlaying) {
                    mp.setVolume(0.2f, 0.2f)
                    ducked = true
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                val mp = player
                if (mp != null) {
                    if (ducked) {
                        mp.setVolume(1f, 1f)
                        ducked = false
                    }
                    if (mp.isPlaying) {
                        mp.pause()
                    }
                }
                abandonAudioFocus()
                notifyPlaybackChanged()
            }
        }
    }

    private val audioFocusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
            .build()
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                // Headphones were unplugged or disconnected: pause until the user resumes.
                pauseByExternalEvent()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        albumArtLoader = AlbumArtLoader(this)
        createNotificationChannel()
        mediaSession = MediaSession(this, "MusicPlayerSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resumePlayback()
                override fun onPause() = pausePlayback()
                override fun onSkipToNext() = playNext()
                override fun onSkipToPrevious() = playPrevious()
                override fun onSeekTo(pos: Long) = seekTo(pos.toInt())
                override fun onStop() = stopPlaybackAndStopSelf()
            })
            setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setSessionActivity(contentPendingIntent())
            isActive = true
        }
        updateMediaSession()
        registerNoisyReceiver()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun loadQueueIfNeeded(): Boolean {
        if (queueLoaded) return true
        if (!hasAudioPermission()) return false
        val found = queryAudioTracks() ?: return false
        library.clear()
        library.addAll(found)
        queue.clear()
        queue.addAll(found)
        queueLoaded = true
        if (currentIndex !in queue.indices) currentIndex = -1
        listener?.onPlaybackChanged()
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopPlaybackAndStopSelf()
            return START_NOT_STICKY
        }
        if (library.isEmpty()) {
            stopPlaybackAndStopSelf()
            return START_NOT_STICKY
        }
        startForegroundIfNeeded()
        when (action) {
            ACTION_PLAY_INDEX -> {
                val index = intent?.getIntExtra(EXTRA_INDEX, -1) ?: -1
                if (index in library.indices) {
                    queue.clear()
                    queue.addAll(library)
                    playIndex(index)
                } else {
                    stopPlaybackAndStopSelf()
                }
            }
            ACTION_PLAY_QUEUE -> {
                val ids = intent?.getLongArrayExtra(EXTRA_TRACK_IDS)
                val index = intent?.getIntExtra(EXTRA_INDEX, -1) ?: -1
                if (ids != null && index in ids.indices) {
                    val byId = library.associateBy { it.id }
                    val selected = mutableListOf<Track>()
                    for (id in ids) {
                        byId[id]?.let { selected.add(it) }
                    }
                    if (index in selected.indices) {
                        queue.clear()
                        queue.addAll(selected)
                        playIndex(index)
                    } else {
                        stopPlaybackAndStopSelf()
                    }
                } else {
                    stopPlaybackAndStopSelf()
                }
            }
            ACTION_TOGGLE -> togglePlayback()
            ACTION_PREV -> playPrevious()
            ACTION_NEXT -> playNext()
            ACTION_SEEK -> {
                val position = intent?.getIntExtra(EXTRA_POSITION, 0) ?: 0
                seekTo(position)
            }
            else -> notifyPlaybackChanged()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (noisyReceiverRegistered) {
            unregisterReceiver(noisyReceiver)
            noisyReceiverRegistered = false
        }
        if (::albumArtLoader.isInitialized) {
            albumArtLoader.shutdown()
        }
        currentArt = null
        releasePlayer(abandonFocus = true)
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        if (::mediaSession.isInitialized) {
            mediaSession.isActive = false
            mediaSession.release()
        }
        listener = null
        super.onDestroy()
    }

    private fun hasAudioPermission(): Boolean =
        checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED

    private fun queryAudioTracks(): List<Track>? {
        val found = mutableListOf<Track>()
        val supportsDiscNumber = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.TRACK
        )
        if (supportsDiscNumber) {
            projection.add(MediaStore.Audio.Media.DISC_NUMBER)
        }
        return try {
            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection.toTypedArray(),
                null,
                null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
                val discCol = if (supportsDiscNumber) {
                    cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISC_NUMBER)
                } else {
                    -1
                }
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val rawTitle = cursor.getString(titleCol)
                    val filename = cursor.getString(nameCol)
                    val title = rawTitle?.takeIf { it.isNotBlank() }
                        ?: filename?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.unknown_title)
                    val rawArtist = cursor.getString(artistCol)
                    val artist = rawArtist?.takeIf {
                        it.isNotBlank() && it != MediaStore.UNKNOWN_STRING
                    } ?: getString(R.string.unknown_artist)
                    val rawAlbum = cursor.getString(albumCol)
                    val album = rawAlbum?.takeIf {
                        it.isNotBlank() && it != MediaStore.UNKNOWN_STRING
                    } ?: getString(R.string.unknown_album)
                    val trackNumber = if (cursor.isNull(trackCol)) {
                        0
                    } else {
                        cursor.getInt(trackCol)
                    }
                    val discNumber = if (discCol >= 0 && !cursor.isNull(discCol)) {
                        cursor.getInt(discCol)
                    } else {
                        0
                    }
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
                    )
                    found.add(Track(id, title, artist, uri, album, discNumber, trackNumber))
                }
            }
            found
        } catch (e: Exception) {
            null
        }
    }

    // ---- Foreground notification / MediaSession ----

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.setShowBadge(false)
            channel.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun startForegroundIfNeeded() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForeground = true
    }

    private fun buildNotification(): Notification {
        val track = currentTrack()
        val playing = isPlaying
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val toggleIcon = if (playing) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val toggleTitle = getString(if (playing) R.string.pause else R.string.play)

        builder.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(track?.title ?: getString(R.string.nothing_playing))
            .setContentText(track?.artist ?: "")
            .setContentIntent(contentPendingIntent())
            .setDeleteIntent(servicePendingIntent(ACTION_STOP, REQUEST_STOP))
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_previous,
                    getString(R.string.previous),
                    servicePendingIntent(ACTION_PREV, REQUEST_PREV)
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    toggleIcon,
                    toggleTitle,
                    servicePendingIntent(ACTION_TOGGLE, REQUEST_TOGGLE)
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_next,
                    getString(R.string.next),
                    servicePendingIntent(ACTION_NEXT, REQUEST_NEXT)
                ).build()
            )
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        currentArt?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun contentPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_CONTENT,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun updateMediaSession() {
        if (!::mediaSession.isInitialized) return
        val track = currentTrack()
        val playing = isPlaying
        val state = when {
            playing -> PlaybackState.STATE_PLAYING
            player != null -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_STOPPED
        }
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP
        val position = if (player != null) {
            currentPosition().toLong()
        } else {
            PlaybackState.PLAYBACK_POSITION_UNKNOWN
        }
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    state,
                    position,
                    if (playing) 1f else 0f
                )
                .build()
        )
        if (track != null) {
            val metadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist)
            val duration = currentDuration()
            if (duration > 0) {
                metadata.putLong(MediaMetadata.METADATA_KEY_DURATION, duration.toLong())
            }
            currentArt?.let { art ->
                metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                metadata.putBitmap(MediaMetadata.METADATA_KEY_ART, art)
            }
            mediaSession.setMetadata(metadata.build())
        } else {
            mediaSession.setMetadata(null)
        }
    }

    private fun notifyPlaybackChanged() {
        updateMediaSession()
        if (isForeground) {
            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        }
        listener?.onPlaybackChanged()
    }

    private fun registerNoisyReceiver() {
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, filter)
        }
        noisyReceiverRegistered = true
    }

    // ---- Playback ----

    private fun playIndex(index: Int, isFailureSkip: Boolean = false) {
        if (index !in queue.indices) return
        ensureForeground()
        releasePlayer(abandonFocus = false)
        if (!isFailureSkip) consecutiveFailures = 0
        currentIndex = index
        requestAlbumArt(queue[index])
        mediaSession.isActive = true
        updateMediaSession()

        val mp = createPlayer(queue[index])
        if (mp == null) {
            handlePlaybackFailure()
            return
        }
        player = mp
        consecutiveFailures = 0

        if (!requestAudioFocus()) {
            releasePlayer(abandonFocus = true)
            notifyPlaybackChanged()
            return
        }
        mp.start()
        notifyPlaybackChanged()
    }

    private fun requestAlbumArt(track: Track) {
        currentArt = null
        if (!::albumArtLoader.isInitialized) return
        val trackId = track.id
        albumArtLoader.load(track.uri, ALBUM_ART_SIZE_PX) { bitmap ->
            if (currentTrack()?.id != trackId) {
                bitmap?.recycle()
                return@load
            }
            if (bitmap == null) return@load
            currentArt = bitmap
            updateMediaSession()
            if (isForeground) {
                notificationManager.notify(NOTIFICATION_ID, buildNotification())
            }
        }
    }

    private fun ensureForeground() {
        if (isForeground) return
        startForegroundIfNeeded()
        // Also mark the service as started so playback survives the activity unbinding.
        startService(Intent(this, PlaybackService::class.java))
    }

    private fun createPlayer(track: Track): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(audioAttributes)
            mp.setDataSource(this, track.uri)
            mp.prepare()
            mp.setOnCompletionListener { onTrackCompleted() }
            mp.setOnErrorListener { _, _, _ ->
                onPlayerError()
                true
            }
            mp
        } catch (e: Exception) {
            runCatching { mp.release() }
            null
        }
    }

    private fun onTrackCompleted() {
        val next = currentIndex + 1
        if (next in queue.indices) {
            playIndex(next)
        } else {
            // End of the playlist: stop cleanly and remove the notification.
            stopPlaybackAndStopSelf()
        }
    }

    private fun onPlayerError() {
        releasePlayer(abandonFocus = false)
        handlePlaybackFailure()
    }

    private fun handlePlaybackFailure() {
        consecutiveFailures++
        if (queue.isEmpty() || consecutiveFailures >= queue.size) {
            // Every track failed: stop instead of looping forever.
            consecutiveFailures = 0
            stopPlaybackAndStopSelf()
            return
        }
        val next = (currentIndex + 1) % queue.size
        playIndex(next, isFailureSkip = true)
    }

    private fun togglePlayback() {
        val mp = player
        if (mp != null) {
            if (mp.isPlaying) {
                mp.pause()
                resumeOnFocusGain = false
                abandonAudioFocus()
                notifyPlaybackChanged()
            } else {
                resumePlayback()
            }
        } else if (queue.isNotEmpty()) {
            playIndex(if (currentIndex in queue.indices) currentIndex else 0)
        } else {
            notifyPlaybackChanged()
        }
    }

    private fun resumePlayback() {
        val mp = player
        if (mp != null) {
            if (!mp.isPlaying) {
                if (requestAudioFocus()) {
                    if (ducked) {
                        mp.setVolume(1f, 1f)
                        ducked = false
                    }
                    mp.start()
                }
            }
        } else if (queue.isNotEmpty()) {
            playIndex(if (currentIndex in queue.indices) currentIndex else 0)
            return
        }
        notifyPlaybackChanged()
    }

    private fun pausePlayback() {
        resumeOnFocusGain = false
        val mp = player
        if (mp != null && mp.isPlaying) {
            mp.pause()
            abandonAudioFocus()
        }
        notifyPlaybackChanged()
    }

    private fun playNext() {
        if (queue.isEmpty()) return
        val next = if (currentIndex in queue.indices) {
            (currentIndex + 1) % queue.size
        } else {
            0
        }
        playIndex(next)
    }

    private fun playPrevious() {
        if (queue.isEmpty()) return
        val prev = if (currentIndex in queue.indices) {
            (currentIndex - 1 + queue.size) % queue.size
        } else {
            0
        }
        playIndex(prev)
    }

    private fun pauseByExternalEvent() {
        resumeOnFocusGain = false
        val mp = player
        if (mp != null && mp.isPlaying) {
            mp.pause()
            abandonAudioFocus()
            notifyPlaybackChanged()
        }
    }

    private fun stopPlaybackAndStopSelf() {
        resumeOnFocusGain = false
        if (::albumArtLoader.isInitialized) {
            albumArtLoader.clear()
        }
        currentArt = null
        releasePlayer(abandonFocus = true)
        queue.clear()
        queue.addAll(library)
        currentIndex = -1
        consecutiveFailures = 0
        if (::mediaSession.isInitialized) {
            mediaSession.isActive = false
            updateMediaSession()
        }
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        notificationManager.cancel(NOTIFICATION_ID)
        listener?.onPlaybackChanged()
        stopSelf()
    }

    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.requestAudioFocus(audioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasAudioFocus
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.abandonAudioFocusRequest(audioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
        hasAudioFocus = false
    }

    private fun releasePlayer(abandonFocus: Boolean) {
        ducked = false
        player?.let { mp ->
            mp.setOnCompletionListener(null)
            mp.setOnErrorListener(null)
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        player = null
        if (abandonFocus) {
            abandonAudioFocus()
        }
    }

    companion object {
        const val ACTION_PLAY_INDEX = "com.example.helloworld.action.PLAY_INDEX"
        const val ACTION_PLAY_QUEUE = "com.example.helloworld.action.PLAY_QUEUE"
        const val ACTION_TOGGLE = "com.example.helloworld.action.TOGGLE"
        const val ACTION_PREV = "com.example.helloworld.action.PREV"
        const val ACTION_NEXT = "com.example.helloworld.action.NEXT"
        const val ACTION_SEEK = "com.example.helloworld.action.SEEK"
        const val ACTION_STOP = "com.example.helloworld.action.STOP"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_POSITION = "extra_position"
        const val EXTRA_TRACK_IDS = "extra_track_ids"

        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 42
        private const val ALBUM_ART_SIZE_PX = 512
        private const val REQUEST_CONTENT = 1
        private const val REQUEST_PREV = 2
        private const val REQUEST_TOGGLE = 3
        private const val REQUEST_NEXT = 4
        private const val REQUEST_STOP = 5
    }
}
