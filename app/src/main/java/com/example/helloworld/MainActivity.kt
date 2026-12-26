package com.example.helloworld

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

class MainActivity : Activity(), PlaybackService.Listener {

    private lateinit var songListPage: SongListPage
    private lateinit var albumsPage: AlbumsPage
    private lateinit var artistsPage: ArtistsPage
    private lateinit var nowPlayingPage: NowPlayingPage
    private lateinit var pageManager: PageManager

    private var service: PlaybackService? = null
    private var bound = false
    private var permissionDenied = false
    private var backCallback: Any? = null
    private var libraryTracks: List<Track> = emptyList()
    private var lastTrack: Track? = null
    private var lastPlaying = false

    private val progressHandler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            progressHandler.postDelayed(this, PROGRESS_UPDATE_INTERVAL_MS)
        }
    }

    private val audioPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val local = binder as? PlaybackService.LocalBinder ?: return
            val svc = local.getService()
            service = svc
            svc.setListener(this@MainActivity)
            if (hasAudioPermission()) {
                refreshFromService()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root)
        applyEdgeToEdge(root)

        songListPage = SongListPage(this)
        albumsPage = AlbumsPage(this)
        artistsPage = ArtistsPage(this)
        nowPlayingPage = NowPlayingPage(this)
        pageManager = PageManager(
            findViewById(R.id.pageContainer),
            listOf(songListPage, albumsPage, artistsPage, nowPlayingPage)
        ) { pageId -> createPageForId(pageId) }
        pageManager.onPageChanged = { updateBackHandling() }
        if (savedInstanceState != null) {
            pageManager.restoreState(savedInstanceState)
        } else {
            pageManager.show(SongListPage.PAGE_ID)
        }
        updateBackHandling()

        if (hasAudioPermission()) {
            maybeRequestNotificationPermission()
        } else {
            permissionDenied = false
            songListPage.showMessage(getString(R.string.permission_needed), showRetry = true)
            requestRuntimePermissions()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!bound) {
            val intent = Intent(this, PlaybackService::class.java)
            bound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
        progressHandler.removeCallbacks(progressRunnable)
        progressHandler.post(progressRunnable)
    }

    override fun onStop() {
        progressHandler.removeCallbacks(progressRunnable)
        nowPlayingPage.cancelSeeking()
        service?.setListener(null)
        if (bound) {
            unbindService(serviceConnection)
            bound = false
        }
        service = null
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pageManager.saveState(outState)
    }

    override fun onDestroy() {
        pageManager.dispose()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
            backCallback = null
        }
        super.onDestroy()
    }

    override fun onPlaybackChanged() {
        updateUiFromService()
    }

    fun openNowPlaying() {
        pageManager.navigateTo(NowPlayingPage.PAGE_ID)
    }

    fun openAlbumSongs(albumName: String) {
        pageManager.navigateTo(DetailSongListPage.albumPageId(albumName))
    }

    fun openArtistSongs(artistName: String) {
        pageManager.navigateTo(DetailSongListPage.artistPageId(artistName))
    }

    fun selectTab(tab: MainTab) {
        val pageId = when (tab) {
            MainTab.SONGS -> SongListPage.PAGE_ID
            MainTab.ALBUMS -> AlbumsPage.PAGE_ID
            MainTab.ARTISTS -> ArtistsPage.PAGE_ID
        }
        val tabBackStack = when (tab) {
            MainTab.SONGS -> emptyList()
            MainTab.ALBUMS, MainTab.ARTISTS -> listOf(SongListPage.PAGE_ID)
        }
        pageManager.switchTab(pageId, tabBackStack)
    }

    fun navigateBack() {
        if (pageManager.goBack()) {
            updateBackHandling()
        }
    }

    fun playTrack(position: Int) {
        if (service?.tracks?.isNotEmpty() == true) {
            sendPlayIndex(position)
        }
    }

    fun playQueue(tracks: List<Track>, position: Int) {
        if (tracks.isEmpty() || position !in tracks.indices) return
        val ids = LongArray(tracks.size) { tracks[it].id }
        val intent = Intent(this, PlaybackService::class.java)
            .setAction(PlaybackService.ACTION_PLAY_QUEUE)
            .putExtra(PlaybackService.EXTRA_INDEX, position)
            .putExtra(PlaybackService.EXTRA_TRACK_IDS, ids)
        startPlaybackService(intent)
    }

    fun togglePlayback() {
        if (service?.tracks?.isNotEmpty() == true) {
            sendServiceAction(PlaybackService.ACTION_TOGGLE)
        }
    }

    fun skipPrevious() {
        if (service?.tracks?.isNotEmpty() == true) {
            sendServiceAction(PlaybackService.ACTION_PREV)
        }
    }

    fun skipNext() {
        if (service?.tracks?.isNotEmpty() == true) {
            sendServiceAction(PlaybackService.ACTION_NEXT)
        }
    }

    fun seekTo(positionMs: Int) {
        val svc = service ?: return
        if (svc.tracks.isNotEmpty()) {
            sendSeek(positionMs)
        }
    }

    fun onRetryClicked() {
        if (!hasAudioPermission()) {
            if (permissionDenied && !shouldShowRequestPermissionRationale(audioPermission)) {
                // The system will no longer show the dialog: send the user to app settings.
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
                startActivity(intent)
            } else {
                requestRuntimePermissions()
            }
            return
        }
        refreshFromService()
        maybeRequestNotificationPermission()
    }

    private fun handleBack(): Boolean {
        if (pageManager.goBack()) {
            updateBackHandling()
            return true
        }
        return false
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!handleBack()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun updateBackHandling() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val dispatcher = onBackInvokedDispatcher
            val existing = backCallback as? OnBackInvokedCallback
            if (pageManager.canGoBack()) {
                if (existing == null) {
                    val callback = OnBackInvokedCallback {
                        if (!handleBack()) {
                            updateBackHandling()
                        }
                    }
                    backCallback = callback
                    dispatcher.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                        callback
                    )
                }
            } else if (existing != null) {
                dispatcher.unregisterOnBackInvokedCallback(existing)
                backCallback = null
            }
        }
    }

    private fun hasAudioPermission(): Boolean =
        checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotificationPermission()
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION_PERMISSION
            )
        }
    }

    private fun requestRuntimePermissions() {
        val permissions = mutableListOf(audioPermission)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotificationPermission()
        ) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissions(permissions.toTypedArray(), REQUEST_RUNTIME_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_RUNTIME_PERMISSIONS &&
            requestCode != REQUEST_NOTIFICATION_PERMISSION
        ) {
            return
        }
        val audioIndex = permissions.indexOf(audioPermission)
        val audioGranted = if (audioIndex >= 0) {
            grantResults.getOrNull(audioIndex) == PackageManager.PERMISSION_GRANTED
        } else {
            hasAudioPermission()
        }
        if (audioGranted) {
            permissionDenied = false
            refreshFromService()
        } else {
            permissionDenied = true
            songListPage.showMessage(getString(R.string.permission_denied), showRetry = true)
        }
    }

    private fun refreshFromService() {
        val svc = service ?: return
        if (!hasAudioPermission()) return
        if (!svc.loadQueueIfNeeded()) {
            songListPage.showMessage(getString(R.string.load_failed), showRetry = true)
            return
        }
        updateUiFromService()
    }

    private fun updateUiFromService() {
        val svc = service ?: return
        if (!hasAudioPermission()) return
        if (!svc.queueLoaded) return

        if (libraryTracks != svc.tracks) {
            libraryTracks = svc.tracks.toList()
        }
        if (svc.tracks.isEmpty()) {
            songListPage.showMessage(getString(R.string.no_audio_files), showRetry = false)
        } else {
            songListPage.showList()
        }
        for (page in pageManager.allPages()) {
            page.onLibraryChanged(libraryTracks)
        }

        val track = svc.currentTrack()
        val playing = svc.isPlaying
        lastTrack = track
        lastPlaying = playing
        for (page in pageManager.allPages()) {
            page.updateNowPlaying(track, playing)
        }
        updateProgress()
    }

    private fun createPageForId(pageId: String): Page? {
        val page = when {
            pageId.startsWith(DetailSongListPage.ALBUM_PREFIX) -> DetailSongListPage(
                this,
                DetailSongListPage.Kind.ALBUM,
                pageId.substring(DetailSongListPage.ALBUM_PREFIX.length)
            )
            pageId.startsWith(DetailSongListPage.ARTIST_PREFIX) -> DetailSongListPage(
                this,
                DetailSongListPage.Kind.ARTIST,
                pageId.substring(DetailSongListPage.ARTIST_PREFIX.length)
            )
            else -> return null
        }
        page.onLibraryChanged(libraryTracks)
        page.updateNowPlaying(lastTrack, lastPlaying)
        return page
    }

    private fun updateProgress() {
        val svc = service
        val duration = svc?.currentDuration() ?: 0
        val position = svc?.currentPosition() ?: 0
        val hasTrack = svc?.currentTrack() != null
        nowPlayingPage.updateProgress(duration, position, hasTrack)
    }

    private fun sendSeek(positionMs: Int) {
        val intent = Intent(this, PlaybackService::class.java)
            .setAction(PlaybackService.ACTION_SEEK)
            .putExtra(PlaybackService.EXTRA_POSITION, positionMs)
        startPlaybackService(intent)
    }

    private fun sendPlayIndex(index: Int) {
        val intent = Intent(this, PlaybackService::class.java)
            .setAction(PlaybackService.ACTION_PLAY_INDEX)
            .putExtra(PlaybackService.EXTRA_INDEX, index)
        startPlaybackService(intent)
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        startPlaybackService(intent)
    }

    private fun startPlaybackService(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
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

    companion object {
        private const val REQUEST_RUNTIME_PERMISSIONS = 1001
        private const val REQUEST_NOTIFICATION_PERMISSION = 1002
        private const val PROGRESS_UPDATE_INTERVAL_MS = 500L
    }
}
