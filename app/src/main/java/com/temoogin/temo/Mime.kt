package com.temoogin.temo

import java.io.File
import java.util.Locale

/** Maps a downloaded file's extension to the MIME type used to play or share it. */
object Mime {
    fun of(file: File): String = when (file.extension.lowercase(Locale.US)) {
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "opus" -> "audio/ogg"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        else -> "*/*"
    }

    /** Audio-only files get the audio player layout; everything else is treated as video. */
    fun isAudio(file: File): Boolean = of(file).startsWith("audio/")
}
