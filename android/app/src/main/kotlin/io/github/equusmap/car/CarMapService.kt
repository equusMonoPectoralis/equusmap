package io.github.equusmap.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.equusmap.GeoLink
import io.github.equusmap.data.Place
import io.github.equusmap.parseGeo
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Entry point for the screen of the car (Android Auto). The phone does all the work. */
class CarMapService : CarAppService() {
    /** Only the known car systems may connect; any test tool in a debug build. */
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(sessionInfo: SessionInfo): Session = CarSession()
}

class CarSession : Session(), DefaultLifecycleObserver {
    private lateinit var model: CarModel
    private var trip: CarTrip? = null

    init { lifecycle.addObserver(this) }

    override fun onCreateScreen(intent: Intent): Screen {
        model = CarModel(carContext, lifecycleScope)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(CarMap(carContext, model))
        trip = CarTrip(carContext, model.navigator)
        lifecycleScope.launch { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.watch() } }
        lifecycleScope.launch { model.navigator.state.collect { trip?.show(it) } }
        // The guidance may also be started or stopped on the phone.
        lifecycleScope.launch {
            model.navigator.state.map { it != null }.distinctUntilChanged().collect { on ->
                val screens = carContext.getCarService(ScreenManager::class.java)
                // The first screen is only there once this function has returned.
                if (screens.stackSize == 0) return@collect
                if (on) guide(screens) else screens.popToRoot()
            }
        }
        val home = HomeScreen(carContext, model)
        destination(intent)?.let { home.next = it }
        return home
    }

    private fun guide(screens: ScreenManager) {
        screens.popToRoot()
        screens.push(GuidanceScreen(carContext, model))
    }

    override fun onNewIntent(intent: Intent) {
        val screens = carContext.getCarService(ScreenManager::class.java)
        destination(intent)?.let { screens.popToRoot(); screens.push(it) }
    }

    /** "Navigate to…" said to the car, or a tap on an address in another app. */
    private fun destination(intent: Intent): Screen? {
        if (intent.action != CarContext.ACTION_NAVIGATE) return null
        return when (val link = intent.data?.toString()?.let(::parseGeo)) {
            is GeoLink.Spot -> RouteScreen(carContext, model, Place(link.label ?: carContext.getString(io.github.equusmap.R.string.dropped_pin), "", link.point.lat, link.point.lon))
            is GeoLink.Search -> SearchScreen(carContext, model, link.query)
            null -> null
        }
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) { model.dark.value = carContext.isDarkMode }

    override fun onDestroy(owner: LifecycleOwner) { trip?.close() }
}
