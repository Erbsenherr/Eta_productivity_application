package com.example.eta.alarm

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.getSystemService
import com.example.eta.domain.sound.SoundGroup

/**
 * The sound and the buzz, held outside any screen.
 *
 * Process-wide rather than owned by [WakeAlarmActivity], because the two can come
 * apart: the full-screen intent may be refused, the activity may be rotated away
 * and rebuilt, and the "Aus" button lives on the notification, which is a
 * receiver. A ringer tied to a screen would keep playing after the screen was
 * gone, which is the one failure a wake alarm must not have.
 *
 * [start] is idempotent — a second call while it is already ringing does nothing
 * rather than layering a second player on top.
 */
object WakeAlarmRinger {

    private var player: MediaPlayer? = null
    private var holdsVolume = false
    private const val VOLUME_HOLDER = -0x3a7e

    /** The ringing asked for and not yet stopped — set before the player exists, see [start]. */
    private var ringing: Any? = null

    /** Lets go of [AudioHold] when the ringing stops. */
    private var releaseHold: (() -> Unit)? = null

    val isRinging: Boolean get() = player != null || ringing != null

    /**
     * Rings — inside [AudioHold], because on Android 17 a ringer started from
     * the alarm receiver with no screen open would play into silence. The
     * hold lasts until [stop], with no timeout of its own.
     */
    fun start(context: Context) {
        if (isRinging) return
        val token = Any()
        ringing = token
        AudioHold.run(context, "wake", timeoutMillis = null) { release ->
            // Stopped, or rung anew, before the service was up.
            if (ringing !== token || player != null) return@run release()
            releaseHold = release
            ring(context.applicationContext)
        }
    }

    private fun ring(context: Context) {
        val uri = WakeAlarmNotifications.soundUri(context) ?: return stop(context)

        // A chosen sound that will not play — gone with an update, or on storage
        // Eta may not read — must not leave the morning silent: the phone's own
        // alarm tone stands in.
        // A constant volume for the alarms holds for the whole ringing (step 52);
        // the quiet switches do not reach the wake alarm, which always rings.
        EtaSound.groupAudio(context, SoundGroup.ALARM).constantVolume?.let { percent ->
            AlarmStreamVolume.acquire(context, VOLUME_HOLDER, percent.coerceIn(1, 100) / 100f)
            holdsVolume = true
        }
        player = loop(context, uri) ?: EtaSound.phoneAlarmTone()?.takeIf { it != uri }?.let { loop(context, it) }

        vibrate(context)
    }

    private fun loop(context: Context, uri: Uri): MediaPlayer? = runCatching {
        MediaPlayer().apply {
            setAudioAttributes(WakeAlarmNotifications.audioAttributes)
            setDataSource(context.applicationContext, uri)
            // Looping is what separates an alarm from a notification: a tone
            // that plays once and stops cannot wake anyone who slept through
            // its twenty seconds.
            isLooping = true
            prepare()
            start()
        }
    }.getOrNull()

    fun stop(context: Context) {
        player?.let { runCatching { it.stop() }; runCatching { it.release() } }
        player = null
        ringing = null
        if (holdsVolume) AlarmStreamVolume.release(VOLUME_HOLDER)
        holdsVolume = false
        runCatching { vibrator(context)?.cancel() }
        releaseHold?.invoke()
        releaseHold = null
    }

    private fun vibrate(context: Context) {
        val vibrator = vibrator(context) ?: return
        val pattern = longArrayOf(0, 700, 900)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
        }
    }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService<VibratorManager>()?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService()
        }
}
