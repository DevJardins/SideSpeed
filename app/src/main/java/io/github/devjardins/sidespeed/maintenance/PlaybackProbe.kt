package io.github.devjardins.sidespeed.maintenance

import android.content.Context
import android.media.AudioManager

fun interface PlaybackProbe {
    fun isPlaying(): Boolean
}

class AndroidPlaybackProbe(private val context: Context) : PlaybackProbe {
    override fun isPlaying(): Boolean = try {
        context.getSystemService(AudioManager::class.java)?.isMusicActive == true
    } catch (_: Exception) {
        false
    }
}
