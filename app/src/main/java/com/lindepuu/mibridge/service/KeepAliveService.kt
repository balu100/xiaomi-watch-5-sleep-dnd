package com.lindepuu.mibridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.lindepuu.mibridge.R
import com.lindepuu.mibridge.sleep.SleepMonitor
import com.lindepuu.mibridge.sleep.SleepDiagnostics
import com.lindepuu.mibridge.sleep.AutoSleepDnd
import com.lindepuu.mibridge.manager.BridgeManager
import com.lindepuu.mibridge.manager.BridgeManager.ForegroundStatus
import com.lindepuu.mibridge.presentation.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

/** Existing default-process service, now dedicated to Sleep DND. */
class KeepAliveService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sleepMonitor by lazy { SleepMonitor(this) { BridgeManager.notifyStatusChanged() } }
    private var screenReceiverRegistered = false
    private var destroyed = false
    private var foregroundReady = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_ON || destroyed) return
            AutoSleepDnd.retryPending(this@KeepAliveService, "screen on")
        }
    }

    override fun onCreate() {
        super.onCreate()
        BridgeManager.KeepAliveServiceRunningHolder.running = true
        foregroundReady = try {
            startAsForeground()
            true
        } catch (e: RuntimeException) {
            Log.e(TAG, "Sleep foreground promotion failed", e)
            SleepDiagnostics.critical(this, "Sleep foreground promotion failed: ${e.message}")
            false
        }
        updateForegroundStatus(if (foregroundReady) ForegroundStatus.RUNNING else ForegroundStatus.PROMOTION_FAILED)
        if (!foregroundReady) {
            // Do not subscribe, install a receiver or return sticky without foreground status.
            stopSelf()
            return
        }
        SleepDiagnostics.critical(this, "Sleep service created; foreground ready")
        AutoSleepDnd.recoverSession(this, "service startup recovery")
        registerScreenReceiver()
        serviceScope.launch {
            BridgeManager.statusVersion.collect {
                if (!destroyed && !BridgeManager.shouldRunService(this@KeepAliveService)) stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundReady) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (SleepDiagnostics.isEnabled(this)) {
            SleepDiagnostics.critical(this, "Sleep service start command source=" +
                (intent?.getStringExtra(EXTRA_SOURCE) ?: "sticky restart") + " startId=" + startId)
        }
        sleepMonitor.setEnabled(BridgeManager.isSleepMonitorEnabled(this))
        if (!BridgeManager.shouldRunService(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        SleepDiagnostics.critical(this, "Sleep service destroyed; foregroundReady=$foregroundReady")
        serviceScope.cancel()
        if (foregroundReady) {
            sleepMonitor.setEnabled(false)
            AutoSleepDnd.endSession(this, "service stopped")
        } else {
            // No monitor was started; restore any previous app-owned cleanup and its deadline.
            AutoSleepDnd.recoverSession(this, "foreground startup rejected")
        }
        unregisterScreenReceiver()
        BridgeManager.KeepAliveServiceRunningHolder.running = false
        if (foregroundReady) updateForegroundStatus(ForegroundStatus.NOT_RUNNING)
        BridgeManager.notifyStatusChanged()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_MIN   // not shown on the watch face
                ).apply {
                    description = getString(R.string.notif_channel_desc)
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
            )
        }

        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.notif_running_title))
            .setContentText(getString(R.string.notif_running_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateForegroundStatus(status: ForegroundStatus) {
        val holder = BridgeManager.KeepAliveServiceRunningHolder
        if (holder.foregroundStatus == status) return
        holder.foregroundStatus = status
        BridgeManager.notifyStatusChanged()
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        try {
            registerReceiver(screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON))
            screenReceiverRegistered = true
        } catch (_: Throwable) {
            // registered on a destroyed service - ignore
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        try {
            unregisterReceiver(screenOnReceiver)
        } catch (_: Throwable) {
        }
        screenReceiverRegistered = false
    }

    companion object {
        private const val TAG = "SleepKeepAlive"
        private const val EXTRA_SOURCE = "extra_source"
        private const val CHANNEL_ID = "mi_bridge_keepalive"
        private const val NOTIFICATION_ID = 1001
        const val PREFS_NAME = "mi_bridge_prefs"

        fun start(context: Context, source: String) {
            val intent = Intent(context, KeepAliveService::class.java).putExtra(EXTRA_SOURCE, source)
            try {
                context.startForegroundService(intent)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Sleep service start failed (source=$source)", e)
                SleepDiagnostics.critical(context, "Sleep service start failed (source=$source): ${e.message}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeepAliveService::class.java))
        }
    }
}
