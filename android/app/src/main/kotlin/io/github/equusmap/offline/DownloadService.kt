package io.github.equusmap.offline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.equusmap.AppLanguage
import io.github.equusmap.EquusApp
import io.github.equusmap.MainActivity
import io.github.equusmap.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Shows the progress and lets the download continue when the app is not on screen. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.offline_maps), NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, build(null, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            (application as EquusApp).download.current
                .map { d -> d?.takeIf { it.running }?.let { it.request.name to percent(it) } }.distinctUntilChanged()
                .collect { if (it == null) stopSelf() else manager.notify(ID, build(it.first, it.second)) }
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits the time of such services; the download goes on while the app is open, and can be resumed. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    private fun build(name: String?, percent: Int?): Notification =
        Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.downloading_area, name.orEmpty()))
            .setProgress(100, percent ?: 0, percent == null).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "offline"
        const val ID = 2
    }
}

/** Null while the length of the work is unknown. */
fun percent(d: Download): Int? = if (d.phase == Phase.DOWNLOADING && d.total > 0) (d.done * 100 / d.total).toInt() else null
