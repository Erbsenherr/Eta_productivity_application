package com.example.eta.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.example.eta.EtaApplication
import com.example.eta.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Lets Eta make a sound while none of its screens is open.
 *
 * **Android 17's "background audio hardening"** silences an app's playback —
 * and ignores its focus requests and `setStreamVolume` — unless the app shows
 * an activity or runs a foreground service, with no exception and no message.
 * Every one of Eta's sounds is played by Eta itself from an alarm receiver (see
 * [EtaSound]), so on Android 17 every one of them went quiet at once, while
 * other apps, whose sounds the system plays through their channels, carried on.
 *
 * So a sound played from the background runs inside [AudioHoldService], a
 * `mediaPlayback` foreground service that lives exactly as long as something
 * holds it. Targeting API 37 a background-started service would further need
 * "while-in-use" rights; that is waived for an app holding the exact-alarm
 * permission (`USE_EXACT_ALARM`) that plays on `USAGE_ALARM` — which is what
 * all of Eta's sounds ride. Starting the service from the background is allowed
 * because each sound follows an exact alarm going off.
 *
 * With a screen of Eta's open, or below Android 17, the work runs at once and
 * no service is started.
 */
object AudioHold {

    /** Android 17, where the hardening applies. */
    private const val HARDENED_SDK = 37

    /** Work waiting for the service to be in the foreground. */
    private val pending = ConcurrentHashMap<String, (release: () -> Unit) -> Unit>()

    /** Who holds the service; it stops when the last lets go. */
    internal val holders: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val main = Handler(Looper.getMainLooper())

    /**
     * Runs [work] where it may be heard — at once, or on the main thread once
     * the service is in the foreground. [work] is handed a `release` to call
     * when its sound is over; [timeoutMillis] lets go anyway, so a listener
     * that never fires cannot keep the service up. Null waits for `release`.
     */
    fun run(
        context: Context,
        key: String,
        timeoutMillis: Long? = DEFAULT_TIMEOUT,
        work: (release: () -> Unit) -> Unit,
    ) {
        val app = context.applicationContext
        if (!needsService(app)) {
            work {}
            return
        }
        pending[key] = { release ->
            timeoutMillis?.let { main.postDelayed({ release() }, it) }
            work(release)
        }
        val started = runCatching {
            ContextCompat.startForegroundService(
                app,
                Intent(app, AudioHoldService::class.java).putExtra(AudioHoldService.EXTRA_KEY, key),
            )
        }.isSuccess
        // Refused (no exemption to start it from the background): try anyway —
        // late or perhaps quiet beats not trying.
        if (!started) pending.remove(key)?.invoke {}
    }

    private fun needsService(app: Context): Boolean =
        Build.VERSION.SDK_INT >= HARDENED_SDK &&
            (app as? EtaApplication)?.isInForeground != true

    /** Called by the service once it is in the foreground. */
    internal fun take(key: String): ((release: () -> Unit) -> Unit)? = pending.remove(key)

    private const val DEFAULT_TIMEOUT = 60_000L
}

/** The foreground service behind [AudioHold]: up while a sound plays, gone after. */
class AudioHoldService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Into the foreground first, every time: a start must be answered
        // with startForeground within seconds, whatever it was for.
        ensureChannel(this)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
        }

        val key = intent?.getStringExtra(EXTRA_KEY)
        val work = key?.let { AudioHold.take(it) }
        if (key == null || work == null) {
            stopIfIdle()
            return START_NOT_STICKY
        }
        AudioHold.holders += key
        var released = false
        val release = {
            if (!released) {
                released = true
                AudioHold.holders -= key
                stopIfIdle()
            }
        }
        runCatching { work { main.post(release) } }.onFailure { release() }
        return START_NOT_STICKY
    }

    private val main = Handler(Looper.getMainLooper())

    private fun stopIfIdle() {
        if (AudioHold.holders.isNotEmpty()) return
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Eta spielt einen Ton")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()

    companion object {
        const val EXTRA_KEY = "key"
        private const val CHANNEL_ID = "eta_audio_hold"
        private const val NOTIFICATION_ID = 4711

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager: NotificationManager = context.getSystemService() ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Wiedergabe", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Erscheint kurz, während Eta im Hintergrund einen Ton spielt."
                    setSound(null, null)
                    setShowBadge(false)
                },
            )
        }
    }
}
