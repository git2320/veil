package app.veil.download

import app.veil.R
import app.veil.core.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.veil.MainActivity
import app.veil.VeilApp
import kotlinx.coroutines.*

class DownloadService : Service() {
    private var channelName: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = (application as VeilApp).state
    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }
    private fun ensureChannel() {
        val name = tr(R.string.ui_downloads)
        if (channelName == name) return
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW).apply {
                lockscreenVisibility = Notification.VISIBILITY_SECRET
                setShowBadge(false)
            },
        )
        channelName = name
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = notification()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, notification)
        scope.coroutineContext.cancelChildren()
        scope.launch {
            while (app.downloads.working && !app.prefs.autoClear) {
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID, notification())
                delay(1000)
            }
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun notification(): Notification {
        ensureChannel()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra("veil_downloads", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentTitle(if (app.downloads.activeCount > 0) tr(R.string.ui_veil_downloads ,(app.downloads.activeCount).toString()) else tr(R.string.ui_veil_is_exporting))
            .setVisibility(NotificationCompat.VISIBILITY_SECRET).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open).setProgress(100, ((app.downloads.exports.progress ?: app.downloads.aggregateProgress) * 100).toInt(), false)
            .build()
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        app.downloads.tasks.filter { it.active }.forEach { app.downloads.pause(it) }
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object {
        private const val CHANNEL = "veil.downloads"
        private const val ID = 14
        fun update(context: Context, running: Boolean) {
            val intent = Intent(context, DownloadService::class.java)
            if (running) runCatching { ContextCompat.startForegroundService(context, intent) }
            else context.stopService(intent)
        }
    }
}
