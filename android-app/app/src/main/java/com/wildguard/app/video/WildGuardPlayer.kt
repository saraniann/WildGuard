
package com.wildguard.app.video

import android.content.Context
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

private const val TAG = "WildGuardPlayer"

@UnstableApi
private val emulatorSafeSelector = MediaCodecSelector {
        mimeType, secure, tunneling ->

    val allDecoders = MediaCodecUtil.getDecoderInfos(
        mimeType,
        secure,
        tunneling
    )

    val filteredDecoders = allDecoders.filterNot {
        it.name.startsWith("c2.goldfish") ||
                it.name.startsWith("OMX.goldfish")
    }

    if (filteredDecoders.isNotEmpty()) {
        filteredDecoders
    } else {
        allDecoders
    }
}

@UnstableApi
fun createWildGuardPlayer(context: Context): ExoPlayer {

    val renderersFactory = DefaultRenderersFactory(
        context.applicationContext
    )
        .setMediaCodecSelector(emulatorSafeSelector)
        .setEnableDecoderFallback(true)

    return ExoPlayer.Builder(
        context.applicationContext,
        renderersFactory
    ).build().apply {

        addListener(object : Player.Listener {

            override fun onPlayerError(error: PlaybackException) {
                Log.e(
                    TAG,
                    "Playback error: ${error.errorCodeName}",
                    error
                )
            }
        })
    }
}
