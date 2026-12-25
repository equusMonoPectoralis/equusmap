package io.github.equusmap.navigation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.text.format.DateFormat
import io.github.equusmap.AppLanguage
import io.github.equusmap.EquusApp
import io.github.equusmap.MainActivity
import io.github.equusmap.R
import io.github.equusmap.ui.maneuverIcon
import io.github.equusmap.ui.plainDistance
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Shows the next manoeuvre and lets the guidance continue with the screen off. */
class NavigationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val navigator get() = (application as EquusApp).navigator

    private data class Content(val title: String, val text: String, val icon: Int)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            navigator.stop()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.navigation_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val first = navigator.state.value
        startForeground(ID, build(content(first)), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        if (first == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            navigator.state.filterNotNull().map(::content).distinctUntilChanged().collect { manager.notify(ID, build(it)) }
        }
        return START_NOT_STICKY
    }

    private fun content(g: Guidance?): Content {
        if (g == null) return Content(getString(R.string.app_name), "", R.drawable.ic_route)
        if (g.arrived) return Content(getString(R.string.arrived), g.destination.name, R.drawable.ic_arrive)
        if (g.recalculating) return Content(getString(R.string.rerouting), g.destination.name, R.drawable.ic_route)
        val primary = g.instruction?.primaryContent
        val title = listOfNotNull(if (g.gpsLost) getString(R.string.gps_lost) else plainDistance(resources, g.metersToManeuver), primary?.text).joinToString(" · ")
        val arrival = DateFormat.getTimeFormat(this).format(Date(System.currentTimeMillis() + (g.secondsLeft * 1000).toLong()))
        return Content(
            title, getString(R.string.arrival_summary, arrival, plainDistance(resources, g.metersLeft)),
            maneuverIcon(primary?.maneuverType, primary?.maneuverModifier),
        )
    }

    private fun build(c: Content): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, NavigationService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(c.icon).setContentTitle(c.title).setContentText(c.text)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_NAVIGATION)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build()).build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "navigation"
        const val ID = 1
        const val STOP = "io.github.equusmap.STOP"
    }
}
