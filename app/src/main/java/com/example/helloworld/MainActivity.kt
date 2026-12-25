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
import android.os.IBinder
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

class MainActivity : Activity(), PlaybackService.Listener {

    private lateinit var adapter: TrackAdapter
    private lateinit var messageContainer: View
    private lateinit var statusText: TextView
    private lateinit var retryButton: Button
    private lateinit var audioList: ListView
    private lateinit var nowPlayingTitle: TextView
    private lateinit var nowPlayingArtist: TextView
    private lateinit var playPauseButton: Button

    private var service: PlaybackService? = null
    private var bound = false
    private var permissionDenied = false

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
            if (service?.tracks?.isNotEmpty() == true) {
                sendPlayIndex(position)
            }
        }

        retryButton.setOnClickListener { onRetryClicked() }
        playPauseButton.setOnClickListener {
            if (service?.tracks?.isNotEmpty() == true) {
                sendServiceAction(PlaybackService.ACTION_TOGGLE)
            }
        }
        findViewById<Button>(R.id.prevButton).setOnClickListener {
            if (service?.tracks?.isNotEmpty() == true) {
                sendServiceAction(PlaybackService.ACTION_PREV)
            }
        }
        findViewById<Button>(R.id.nextButton).setOnClickListener {
            if (service?.tracks?.isNotEmpty() == true) {
                sendServiceAction(PlaybackService.ACTION_NEXT)
            }
        }

        if (hasAudioPermission()) {
            maybeRequestNotificationPermission()
        } else {
            permissionDenied = false
            showMessage(getString(R.string.permission_needed), showRetry = true)
            requestRuntimePermissions()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!bound) {
            val intent = Intent(this, PlaybackService::class.java)
            bound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onStop() {
        service?.setListener(null)
        if (bound) {
            unbindService(serviceConnection)
            bound = false
        }
        service = null
        super.onStop()
    }

    override fun onPlaybackChanged() {
        updateUiFromService()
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
            showMessage(getString(R.string.permission_denied), showRetry = true)
        }
    }

    private fun onRetryClicked() {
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

    private fun refreshFromService() {
        val svc = service ?: return
        if (!hasAudioPermission()) return
        if (!svc.loadQueueIfNeeded()) {
            showMessage(getString(R.string.load_failed), showRetry = true)
            return
        }
        updateUiFromService()
    }

    private fun updateUiFromService() {
        val svc = service ?: return
        if (!hasAudioPermission()) return
        adapter.clear()
        adapter.addAll(svc.tracks)
        adapter.notifyDataSetChanged()

        if (!svc.queueLoaded) return
        if (svc.tracks.isEmpty()) {
            showMessage(getString(R.string.no_audio_files), showRetry = false)
        } else {
            showList()
        }

        val track = svc.currentTrack()
        nowPlayingTitle.text = track?.title ?: getString(R.string.nothing_playing)
        nowPlayingArtist.text = track?.artist ?: ""
        playPauseButton.text = getString(if (svc.isPlaying) R.string.pause else R.string.play)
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
        private const val REQUEST_RUNTIME_PERMISSIONS = 1001
        private const val REQUEST_NOTIFICATION_PERMISSION = 1002
    }
}
