package com.example.helloworld

import android.net.Uri

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val uri: Uri,
    val album: String = "",
    val discNumber: Int = 0,
    val trackNumber: Int = 0
)
