package io.github.chamukalabs.ekigere.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import io.github.chamukalabs.ekigere.EkigereApp
import io.github.chamukalabs.ekigere.MainActivity
import io.github.chamukalabs.ekigere.R
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.TrackPoint
import io.github.chamukalabs.ekigere.data.Store

private const val CHANNEL = "walk"
private const val NOTIFICATION_ID = 1
private const val GPS_LOST_AFTER_MS = 60_000L
private const val GPS_LOST_TONE_MS = 1_500
private const val TONE_TAIL_MS = 200L

/**
 * Keeps the walk going with the screen off. It writes each fix as it arrives, so a kill loses at most the fix in flight.
 * Whether a walk is on lives in the store, not here: a restarted service picks up the walk that was never ended.
 */
class RecordingService : Service() {
    private val app get() = application as EkigereApp
    private var wakeLock: PowerManager.WakeLock? = null
    private val sink: (Fix) -> Unit = ::store
    private val handler = Handler(Looper.getMainLooper())
    private val gpsLost = Runnable { warnGpsLost() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification())
        if (app.store.state.value.openWalk == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) begin()
        return START_STICKY
    }

    private fun begin() {
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ekigere:recording")
            .apply { acquire() }
        app.locator.addSink(sink)
        app.locator.acquire(this)
        watchForLoss()
    }

    private fun watchForLoss() {
        handler.removeCallbacks(gpsLost)
        handler.postDelayed(gpsLost, GPS_LOST_AFTER_MS)
    }

    /** Repeats until a fix arrives. With the screen off nobody sees that the track stopped growing. A sound, because the device has no vibration motor. */
    private fun warnGpsLost() {
        val tone = ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME)
        tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, GPS_LOST_TONE_MS)
        handler.postDelayed(tone::release, GPS_LOST_TONE_MS + TONE_TAIL_MS)
        watchForLoss()
    }

    private fun store(fix: Fix) {
        val walk = app.store.state.value.openWalk ?: return
        val speed = if (fix.location.hasSpeed()) fix.location.speed else null
        val point = TrackPoint(walk.id, fix.position(), fix.location.time, speed)
        watchForLoss()
        try {
            app.store.addTrackPoint(point)
            app.onTrackPoint(point)
        } catch (e: SQLiteException) {
            app.onStorageFailure(e)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(gpsLost)
        app.locator.removeSink(sink)
        app.locator.release(this)
        wakeLock?.release()
        wakeLock = null
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Walk recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_walk)
            .setContentTitle("Recording your walk")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        fun startWalk(app: EkigereApp) {
            app.updates.standDown()
            if (app.store.state.value.openWalk == null) {
                app.store.record(Event.WalkStarted(Store.newId(), "${Build.MANUFACTURER} ${Build.MODEL}"))
            }
            resume(app)
        }

        /** Safe to call at any time: it does nothing without an open walk. */
        fun resume(context: Context) {
            context.startForegroundService(Intent(context, RecordingService::class.java))
        }

        fun endWalk(app: EkigereApp) {
            app.store.state.value.openWalk?.let { app.store.record(Event.WalkEnded(it.id)) }
            app.stopService(Intent(app, RecordingService::class.java))
        }
    }
}
