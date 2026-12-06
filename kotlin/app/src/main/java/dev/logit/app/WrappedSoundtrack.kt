package dev.logit.app

import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer

/** Owned by the activity, so chapter renders never replace the player. */
internal class WrappedSoundtrack(private val context: Context, private val changed: () -> Unit) {
    private val files = listOf("chill-cc0.mp3", "miracle.mp3", "am-i-dreaming.mp3", "glimpse-of-us.mp3", "unsweetened-lemonade.mp3")
    private val titles = listOf("Chill · CC0 · Alex McCulloch", "Miracle · Benjamin Steer", "Am I Dreaming · Metro Boomin, A\$AP Rocky, Roisee", "Glimpse of Us · Joji", "Unsweetened Lemonade · Amélie Farren")
    private val manager = context.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var prepared = false
    private var active = false
    private var wanted = true
    private var focused = false
    private var index = 0
    private var observingHeadphones = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                wanted = false
                stopPlaying()
                abandonFocus()
            }
        }
    }
    var playing = false
        private set
    var failed = false
        private set
    val title get() = titles[index]
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { event ->
            focused = event == AudioManager.AUDIOFOCUS_GAIN
            if (focused) startIfReady()
            else {
                if (event == AudioManager.AUDIOFOCUS_LOSS) wanted = false
                stopPlaying()
            }
        }.build()

    fun resume() {
        active = true
        if (!observingHeadphones) {
            ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            observingHeadphones = true
        }
        if (wanted) {
            acquireFocus()
            if (player == null) load() else startIfReady()
        }
    }
    fun pause() {
        active = false
        if (observingHeadphones) { context.unregisterReceiver(noisy); observingHeadphones = false }
        stopPlaying()
        abandonFocus()
    }
    fun toggle() {
        if (playing) {
            wanted = false
            stopPlaying()
            abandonFocus()
        } else {
            wanted = true
            acquireFocus()
            if (player == null) load() else startIfReady()
        }
    }
    fun next() {
        index = (index + 1) % files.size
        if (wanted) acquireFocus()
        load()
    }
    private fun acquireFocus() {
        if (active && wanted) focused = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }
    private fun abandonFocus() {
        manager.abandonAudioFocusRequest(focus)
        focused = false
    }
    private fun load() {
        closePlayer()
        failed = false
        changed()
        try {
            val media = MediaPlayer()
            player = media
            media.setAudioAttributes(attributes)
            media.setVolume(.35f, .35f)
            context.assets.openFd(files[index]).use { asset ->
                media.setDataSource(asset.fileDescriptor, asset.startOffset, asset.length)
            }
            media.setOnPreparedListener {
                if (player === it) { prepared = true; startIfReady() }
            }
            media.setOnCompletionListener { if (player === it) next() }
            media.setOnErrorListener { failedPlayer, _, _ ->
                if (player === failedPlayer) markFailed()
                true
            }
            media.prepareAsync()
        } catch (_: Exception) { markFailed() }
    }
    private fun markFailed() {
        closePlayer()
        abandonFocus()
        failed = true
        changed()
    }
    private fun startIfReady() {
        if (prepared && active && wanted && focused) {
            player?.start()
            playing = true
            changed()
        }
    }
    private fun stopPlaying() {
        if (prepared && playing) player?.pause()
        playing = false
        changed()
    }
    private fun closePlayer() {
        player?.release()
        player = null
        prepared = false
        playing = false
    }
    fun close() { pause(); closePlayer() }
}
