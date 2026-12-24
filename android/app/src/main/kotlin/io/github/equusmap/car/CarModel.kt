package io.github.equusmap.car

import android.location.Location
import androidx.car.app.CarContext
import io.github.equusmap.EquusApp
import io.github.equusmap.data.Place
import io.github.equusmap.data.TravelMode
import io.github.equusmap.map.PhoneLocation
import io.github.equusmap.net.Point
import io.github.equusmap.net.Region
import io.github.equusmap.net.ServerException
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.ferrostar.Route

/** What the map of the car shows besides the guidance. */
data class CarView(
    val pin: Place? = null,
    val routes: List<Route> = emptyList(),
    val selected: Int = 0,
    val following: Boolean = true,
)

/** Shared by the map and the screens of one car session. */
class CarModel(car: CarContext, private val scope: CoroutineScope) {
    private val app = car.applicationContext as EquusApp
    val store = app.store
    val backend = app.backend
    val navigator = app.navigator
    val phone = PhoneLocation(app)
    val dark = MutableStateFlow(car.isDarkMode)
    val view = MutableStateFlow(CarView())
    val position = MutableStateFlow<Location?>(null)
    val region = MutableStateFlow<Region?>(null)
    /** Set while there is a map to zoom. */
    var zoom: (Double) -> Unit = {}
    private var fixes: Job? = null
    private val language get() = Locale.getDefault().language.takeIf { it.length == 2 } ?: "en"

    /** Runs while the app is on the screen of the car. */
    suspend fun watch() {
        backend.use(this, true)
        try {
            coroutineScope {
                locate(this)
                backend.offline.collect { if (region.value == null) region.value = try { backend.region() } catch (_: ServerException) { null } }
            }
        } finally {
            backend.use(this, false)
        }
    }

    /** Also called once the permission is granted. */
    fun locate(within: CoroutineScope = scope) {
        if (fixes?.isActive == true || !phone.allowed) return
        position.value = position.value ?: phone.last()
        fixes = within.launch { phone.updates().collect { position.value = it } }
    }

    fun follow(on: Boolean) = view.update { it.copy(following = on) }

    fun here() = position.value?.let { Point(it.latitude, it.longitude) }

    suspend fun search(text: String) = backend.search(text.trim(), here(), language)

    suspend fun routes(from: Point, to: Place) = backend.routes(from, Point(to.lat, to.lon), TravelMode.CAR, language)

    fun start(route: Route, to: Place) {
        store.update { it.withRecent(to) }
        view.value = CarView()
        navigator.start(route, to, TravelMode.CAR)
    }
}
