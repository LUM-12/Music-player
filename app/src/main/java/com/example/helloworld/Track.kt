package com.example.helloworld

import android.net.Uri

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val uri: Uri
)
