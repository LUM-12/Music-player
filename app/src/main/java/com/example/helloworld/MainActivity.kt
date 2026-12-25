package com.example.helloworld

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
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

    private data class Track(val title: String, val artist: String)

    private lateinit var adapter: TrackAdapter
    private lateinit var messageContainer: View
    private lateinit var statusText: TextView
    private lateinit var retryButton: Button
    private lateinit var audioList: ListView

    private var loaded = false
    private var permissionDenied = false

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

        applyEdgeToEdge(root)

        adapter = TrackAdapter(this, mutableListOf())
        audioList.adapter = adapter

        retryButton.setOnClickListener { onRetryPermissionClicked() }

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
        val tracks = mutableListOf<Track>()
        val projection = arrayOf(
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
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val rawTitle = cursor.getString(titleCol)
                    val filename = cursor.getString(nameCol)
                    val title = rawTitle?.takeIf { it.isNotBlank() }
                        ?: filename?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.unknown_title)
                    val rawArtist = cursor.getString(artistCol)
                    val artist = rawArtist?.takeIf {
                        it.isNotBlank() && it != MediaStore.UNKNOWN_STRING
                    } ?: getString(R.string.unknown_artist)
                    tracks.add(Track(title, artist))
                }
            }
        } catch (e: Exception) {
            loaded = false
            showMessage(getString(R.string.load_failed), showRetry = true)
            return
        }

        loaded = true
        adapter.clear()
        adapter.addAll(tracks)
        adapter.notifyDataSetChanged()

        if (tracks.isEmpty()) {
            showMessage(getString(R.string.no_audio_files), showRetry = false)
        } else {
            showList()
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
        private const val REQUEST_AUDIO_PERMISSION = 1001
    }
}
