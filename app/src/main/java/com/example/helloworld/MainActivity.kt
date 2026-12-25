package com.example.helloworld

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView

class MainActivity : Activity() {

    private data class Track(val title: String, val artist: String, val uri: Uri)

    private lateinit var adapter: TrackAdapter
    private lateinit var messageContainer: View
    private lateinit var statusText: TextView
    private lateinit var retryButton: Button
    private lateinit var audioList: ListView
    private lateinit var nowPlayingTitle: TextView
    private lateinit var nowPlayingArtist: TextView
    private lateinit var playPauseButton: Button

    private val tracks = mutableListOf<Track>()
    private var loaded = false
    private var permissionDenied = false

    // Playback state
    private var player: MediaPlayer? = null
    private var currentIndex = -1
    private var consecutiveFailures = 0
    private var hasAudioFocus = false
    private var ducked = false
    private var resumeOnFocusGain = false
    private var noisyReceiverRegistered = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager by lazy {
        getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val audioFocusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
            .build()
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
                        updatePlaybackUi()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val mp = player
                if (mp != null && mp.isPlaying) {
                    resumeOnFocusGain = true
                    mp.pause()
                    updatePlaybackUi()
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
                updatePlaybackUi()
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                // Headphones were unplugged or disconnected: pause until the user resumes.
                pauseByExternalEvent()
            }
        }
    }

    private val audioPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root)
        messageContainer = findViewById(R.id.messageContainer)
        statusText = findViewById(R.id.statusText)
        retryButton = findViewById(R.id.retryButton)
        audioList = findViewById(R.id.audioList)
        nowPlayingTitle = findViewById(R.id.nowPlayingTitle)
        nowPlayingArtist = findViewById(R.id.nowPlayingArtist)
        playPauseButton = findViewById(R.id.playPauseButton)

        applyEdgeToEdge(root)

        adapter = TrackAdapter(this, mutableListOf())
        audioList.adapter = adapter
        audioList.setOnItemClickListener { _, _, position, _ ->
            playIndex(position)
        }

        retryButton.setOnClickListener { onRetryPermissionClicked() }
        playPauseButton.setOnClickListener { togglePlayback() }
        findViewById<Button>(R.id.prevButton).setOnClickListener { playPrevious() }
        findViewById<Button>(R.id.nextButton).setOnClickListener { playNext() }

        registerNoisyReceiver()

        if (hasAudioPermission()) {
            loadAudio()
        } else {
            showMessage(getString(R.string.permission_needed), showRetry = true)
            requestAudioPermission()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!loaded && hasAudioPermission()) {
            loadAudio()
        }
    }

    override fun onDestroy() {
        if (noisyReceiverRegistered) {
            unregisterReceiver(noisyReceiver)
            noisyReceiverRegistered = false
        }
        releasePlayer(abandonFocus = true)
        super.onDestroy()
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

    private fun hasAudioPermission(): Boolean =
        checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED

    private fun requestAudioPermission() {
        requestPermissions(arrayOf(audioPermission), REQUEST_AUDIO_PERMISSION)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_AUDIO_PERMISSION) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            permissionDenied = false
            loadAudio()
        } else {
            permissionDenied = true
            loaded = false
            adapter.clear()
            adapter.notifyDataSetChanged()
            showMessage(getString(R.string.permission_denied), showRetry = true)
        }
    }

    private fun onRetryPermissionClicked() {
        if (!permissionDenied) {
            requestAudioPermission()
            return
        }
        if (shouldShowRequestPermissionRationale(audioPermission)) {
            requestAudioPermission()
        } else {
            // The system will no longer show the dialog: send the user to app settings.
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)
            )
            startActivity(intent)
        }
    }

    private fun loadAudio() {
        releasePlayer(abandonFocus = true)
        currentIndex = -1
        consecutiveFailures = 0
        updateNowPlaying()
        updatePlaybackUi()

        val found = mutableListOf<Track>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DISPLAY_NAME
        )
        try {
            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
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
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
                    )
                    found.add(Track(title, artist, uri))
                }
            }
        } catch (e: Exception) {
            loaded = false
            showMessage(getString(R.string.load_failed), showRetry = true)
            return
        }

        loaded = true
        tracks.clear()
        tracks.addAll(found)
        adapter.clear()
        adapter.addAll(tracks)
        adapter.notifyDataSetChanged()

        if (tracks.isEmpty()) {
            showMessage(getString(R.string.no_audio_files), showRetry = false)
        } else {
            showList()
        }
    }

    // ---- Playback ----

    private fun playIndex(index: Int, isFailureSkip: Boolean = false) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        releasePlayer(abandonFocus = false)
        if (!isFailureSkip) consecutiveFailures = 0
        currentIndex = index
        updateNowPlaying()

        val mp = createPlayer(tracks[index])
        if (mp == null) {
            handlePlaybackFailure()
            return
        }
        player = mp
        consecutiveFailures = 0

        if (!requestAudioFocus()) {
            releasePlayer(abandonFocus = true)
            updatePlaybackUi()
            return
        }
        mp.start()
        updatePlaybackUi()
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
        if (next in tracks.indices) {
            playIndex(next)
        } else {
            // End of the playlist.
            resumeOnFocusGain = false
            releasePlayer(abandonFocus = true)
            updatePlaybackUi()
        }
    }

    private fun onPlayerError() {
        releasePlayer(abandonFocus = false)
        handlePlaybackFailure()
    }

    private fun handlePlaybackFailure() {
        consecutiveFailures++
        if (tracks.isEmpty() || consecutiveFailures >= tracks.size) {
            // Every track failed: stop instead of looping forever.
            consecutiveFailures = 0
            player = null
            resumeOnFocusGain = false
            abandonAudioFocus()
            updatePlaybackUi()
            return
        }
        val next = (currentIndex + 1) % tracks.size
        playIndex(next, isFailureSkip = true)
    }

    private fun togglePlayback() {
        val mp = player
        if (mp != null) {
            if (mp.isPlaying) {
                mp.pause()
                resumeOnFocusGain = false
                abandonAudioFocus()
            } else {
                if (requestAudioFocus()) {
                    if (ducked) {
                        mp.setVolume(1f, 1f)
                        ducked = false
                    }
                    mp.start()
                }
            }
            updatePlaybackUi()
        } else {
            if (tracks.isEmpty()) return
            val index = if (currentIndex in tracks.indices) currentIndex else 0
            playIndex(index)
        }
    }

    private fun playNext() {
        if (tracks.isEmpty()) return
        val next = if (currentIndex in tracks.indices) {
            (currentIndex + 1) % tracks.size
        } else {
            0
        }
        playIndex(next)
    }

    private fun playPrevious() {
        if (tracks.isEmpty()) return
        val prev = if (currentIndex in tracks.indices) {
            (currentIndex - 1 + tracks.size) % tracks.size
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
            updatePlaybackUi()
        }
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

    private fun updateNowPlaying() {
        val track = tracks.getOrNull(currentIndex)
        if (track != null) {
            nowPlayingTitle.text = track.title
            nowPlayingArtist.text = track.artist
        } else {
            nowPlayingTitle.text = getString(R.string.nothing_playing)
            nowPlayingArtist.text = ""
        }
    }

    private fun updatePlaybackUi() {
        val playing = player?.isPlaying == true
        playPauseButton.text = getString(if (playing) R.string.pause else R.string.play)
    }

    private fun showMessage(message: String, showRetry: Boolean) {
        statusText.text = message
        retryButton.visibility = if (showRetry) View.VISIBLE else View.GONE
        messageContainer.visibility = View.VISIBLE
        audioList.visibility = View.GONE
    }

    private fun showList() {
        messageContainer.visibility = View.GONE
        audioList.visibility = View.VISIBLE
    }

    private fun applyEdgeToEdge(root: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            @Suppress("DEPRECATION")
            run {
                window.statusBarColor = Color.TRANSPARENT
                window.navigationBarColor = Color.TRANSPARENT
                window.decorView.systemUiVisibility = flags
            }
        }

        root.setOnApplyWindowInsetsListener { view, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            view.setPadding(left, top, right, bottom)
            insets
        }
        root.requestApplyInsets()
    }

    private class TrackAdapter(
        context: Context,
        items: MutableList<Track>
    ) : ArrayAdapter<Track>(context, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.audio_list_item, parent, false)
            val track = getItem(position)!!
            view.findViewById<TextView>(R.id.trackTitle).text = track.title
            view.findViewById<TextView>(R.id.trackArtist).text = track.artist
            return view
        }
    }

    companion object {
        private const val REQUEST_AUDIO_PERMISSION = 1001
    }
}
