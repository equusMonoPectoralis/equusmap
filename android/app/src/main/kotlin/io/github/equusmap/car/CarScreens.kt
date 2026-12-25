package io.github.equusmap.car

import android.Manifest
import android.text.SpannableString
import android.text.Spanned
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MapController
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.TravelEstimate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import io.github.equusmap.Load
import io.github.equusmap.R
import io.github.equusmap.data.FavoriteKind
import io.github.equusmap.data.Place
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.navigation.Guidance
import io.github.equusmap.navigation.RouteStatus
import io.github.equusmap.net.AlongPlace
import io.github.equusmap.net.ServerException
import io.github.equusmap.net.durationSeconds
import io.github.equusmap.net.point
import io.github.equusmap.ui.icon
import io.github.equusmap.ui.plainDistance
import io.github.equusmap.ui.plainDuration
import io.github.equusmap.ui.text
import java.time.ZonedDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.ferrostar.Route

internal fun CarContext.icon(@DrawableRes id: Int): CarIcon = CarIcon.Builder(IconCompat.createWithResource(this, id)).setTint(CarColor.DEFAULT).build()

private fun CarContext.action(@DrawableRes id: Int, onClick: () -> Unit) = Action.Builder().setIcon(icon(id)).setOnClickListener(onClick).build()

/** Buttons beside the map. The car itself adds the way to leave the moving mode. */
private fun CarContext.mapActions(model: CarModel) = ActionStrip.Builder()
    .addAction(Action.PAN)
    .addAction(action(R.drawable.ic_locate) { model.follow(true) })
    .addAction(action(R.drawable.ic_zoom_in) { model.zoom(1.0) })
    .addAction(action(R.drawable.ic_zoom_out) { model.zoom(-1.0) })
    .build()

private fun CarContext.listLimit() = getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)

/** The car writes the distance itself, in its own units. */
private fun placeRow(car: CarContext, place: Place, title: String, @DrawableRes icon: Int, model: CarModel, onClick: () -> Unit): Row {
    val row = Row.Builder().setTitle(title).setImage(car.icon(icon)).setBrowsable(true).setOnClickListener(onClick)
    val meters = model.here()?.let { FloatArray(1).also { r -> android.location.Location.distanceBetween(it.lat, it.lon, place.lat, place.lon, r) }[0].toDouble() }
    if (meters != null) {
        val text = SpannableString("  " + if (place.detail.isEmpty()) "" else "· ${place.detail}")
        text.setSpan(DistanceSpan.create(distance(meters)), 0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        row.addText(text)
    } else if (place.detail.isNotEmpty()) row.addText(place.detail)
    return row.build()
}

internal fun distance(meters: Double): Distance =
    if (meters < 950) Distance.create(io.github.equusmap.ui.roundDistance(meters).toDouble(), Distance.UNIT_METERS)
    else Distance.create(meters / 1000, if (meters < 9_950) Distance.UNIT_KILOMETERS_P1 else Distance.UNIT_KILOMETERS)

/** Home, work, saved and recent places, beside the map. */
class HomeScreen(car: CarContext, private val model: CarModel) : Screen(car) {
    /** Opened as soon as this screen is there. */
    var next: Screen? = null

    init {
        lifecycleScope.launch { model.store.data.map { listOf(it.sealedToken, it.favorites, it.recents) }.distinctUntilChanged().collect { invalidate() } }
        lifecycleScope.launch { model.position.map { it != null }.distinctUntilChanged().collect { invalidate() } }
    }

    override fun onGetTemplate(): Template {
        if (model.backend.client == null) return message(R.string.car_connect, R.drawable.ic_server)
        if (!model.phone.allowed) return message(R.string.car_location, R.drawable.ic_locate) {
            carContext.requestPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) { granted, _ ->
                if (granted.isNotEmpty()) model.locate()
                invalidate()
            }
        }
        next?.let { next = null; screenManager.push(it) }
        val data = model.store.data.value
        val list = ItemList.Builder().setNoItemsMessage(carContext.getString(R.string.car_no_places))
        val favorites = data.visibleFavorites.sortedBy { it.kind }
        val rows = favorites.map { f ->
            val title = when (f.kind) { FavoriteKind.HOME -> carContext.getString(R.string.home); FavoriteKind.WORK -> carContext.getString(R.string.work); else -> f.place.name }
            Triple(f.place, title, f.kind.icon())
        } + data.recents.filter { r -> favorites.none { it.place.isSameSpot(r) } }.map { Triple(it, it.name, R.drawable.ic_recent) }
        for ((place, title, icon) in rows.take(carContext.listLimit())) list.addItem(placeRow(carContext, place, title, icon, model) { screenManager.push(RouteScreen(carContext, model, place)) })
        val header = Header.Builder().setStartHeaderAction(Action.APP_ICON).setTitle(carContext.getString(R.string.app_name))
            .addEndHeaderAction(carContext.action(R.drawable.ic_search) { screenManager.push(SearchScreen(carContext, model)) }).build()
        return MapWithContentTemplate.Builder()
            .setContentTemplate(ListTemplate.Builder().setHeader(header).setSingleList(list.build()).build())
            .setMapController(MapController.Builder().setMapActionStrip(carContext.mapActions(model)).build()).build()
    }

    private fun message(text: Int, @DrawableRes icon: Int, onAllow: (() -> Unit)? = null): Template {
        val header = Header.Builder().setStartHeaderAction(Action.APP_ICON).setTitle(carContext.getString(R.string.app_name)).build()
        val template = MessageTemplate.Builder(carContext.getString(text)).setHeader(header).setIcon(carContext.icon(icon))
        if (onAllow != null) template.addAction(Action.Builder().setTitle(carContext.getString(R.string.car_allow)).setOnClickListener(androidx.car.app.model.ParkedOnlyOnClickListener.create(onAllow)).build())
        return template.build()
    }
}

class SearchScreen(car: CarContext, private val model: CarModel, private val first: String = "") : Screen(car) {
    private var results: Load<List<Place>> = Load.Idle
    private var job: Job? = null

    init { if (first.isNotBlank()) search(first, 0) }

    private fun search(text: String, pause: Long) {
        job?.cancel()
        if (text.isBlank()) { results = Load.Idle; invalidate(); return }
        job = lifecycleScope.launch {
            delay(pause)
            if (results !is Load.Ready) { results = Load.Loading; invalidate() }
            results = try { Load.Ready(model.search(text)) } catch (e: ServerException) { Load.Failed(e.problem) }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val template = SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) = search(searchText, TYPING_PAUSE_MILLIS)
            override fun onSearchSubmitted(searchText: String) = search(searchText, 0)
        }).setHeaderAction(Action.BACK).setInitialSearchText(first).setShowKeyboardByDefault(first.isBlank())
        val list = ItemList.Builder()
        when (val r = results) {
            Load.Loading -> return template.setLoading(true).build()
            is Load.Failed -> list.setNoItemsMessage(carContext.getString(r.problem.text()))
            is Load.Ready -> {
                for (place in r.value.take(carContext.listLimit())) list.addItem(placeRow(carContext, place, place.name, R.drawable.ic_place, model) { screenManager.push(RouteScreen(carContext, model, place)) })
                if (r.value.isEmpty()) list.setNoItemsMessage(carContext.getString(R.string.car_no_result))
            }
            else -> return template.build()
        }
        return template.setItemList(list.build()).build()
    }

    private companion object { const val TYPING_PAUSE_MILLIS = 400L }
}

/** One route at a time, with two large buttons: start, or see another one. */
class RouteScreen(car: CarContext, private val model: CarModel, private val to: Place) : Screen(car) {
    private var routes: Load<List<Route>> = Load.Loading
    private var selected = 0

    init {
        model.view.value = CarView(pin = to, following = false)
        load()
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { model.view.value = CarView() }
        })
    }

    private fun load() = lifecycleScope.launch {
        routes = Load.Loading
        invalidate()
        val here = model.position.filterNotNull().first()
        routes = try { Load.Ready(model.routes(here.point, to)) } catch (e: ServerException) { Load.Failed(e.problem) }
        (routes as? Load.Ready)?.value?.let { found -> model.view.update { it.copy(routes = found) } }
        invalidate()
    }

    override fun onGetTemplate(): Template {
        val header = Header.Builder().setStartHeaderAction(Action.BACK).setTitle(to.name).build()
        val pane = Pane.Builder()
        when (val r = routes) {
            is Load.Failed -> pane.addRow(Row.Builder().setTitle(carContext.getString(r.problem.text())).setImage(carContext.icon(r.problem.icon())).build())
                .addAction(Action.Builder().setTitle(carContext.getString(R.string.retry)).setOnClickListener { load() }.build())
            is Load.Ready -> {
                val route = r.value[selected]
                val resources = carContext.resources
                pane.addRow(
                    Row.Builder().setTitle(plainDuration(resources, route.durationSeconds)).addText(plainDistance(resources, route.distance))
                        .addText(if (selected == 0) carContext.getString(R.string.fastest) else carContext.getString(R.string.alternative, selected)).setImage(carContext.icon(R.drawable.ic_car)).build(),
                )
                pane.addAction(Action.Builder().setTitle(carContext.getString(R.string.start)).setIcon(carContext.icon(R.drawable.ic_navigate)).setBackgroundColor(CarColor.BLUE).setFlags(Action.FLAG_PRIMARY).setOnClickListener { model.start(route, to) }.build())
                if (r.value.size > 1) pane.addAction(
                    Action.Builder().setTitle(carContext.getString(R.string.car_other_route)).setOnClickListener {
                        selected = (selected + 1) % r.value.size
                        model.view.update { it.copy(selected = selected) }
                        invalidate()
                    }.build(),
                )
            }
            // Without this the car would wait for ever.
            else -> if (model.position.value == null && !model.phone.enabled) pane.addRow(Row.Builder().setTitle(carContext.getString(R.string.gps_off)).setImage(carContext.icon(R.drawable.ic_alert)).build()) else pane.setLoading(true)
        }
        return MapWithContentTemplate.Builder().setContentTemplate(PaneTemplate.Builder(pane.build()).setHeader(header).build())
            .setMapController(MapController.Builder().setMapActionStrip(carContext.mapActions(model)).build()).build()
    }
}

class GuidanceScreen(car: CarContext, private val model: CarModel) : Screen(car) {
    init {
        marker = GUIDANCE
        val muted = model.store.data.map { it.muted }.distinctUntilChanged()
        // The car limits how often a screen changes: only what can be read counts.
        lifecycleScope.launch {
            combine(model.navigator.state.filterNotNull(), muted) { g, m -> listOf(distance(g.metersToManeuver), g.instruction, (g.secondsLeft / 60).toInt(), distance(g.metersLeft), g.arrived, g.recalculating, g.gpsLost, g.status, m) }
                .distinctUntilChanged().collect { invalidate() }
        }
    }

    override fun onGetTemplate(): Template {
        val g = model.navigator.state.value
        val muted = model.store.data.value.muted
        val actions = ActionStrip.Builder()
        if (g?.arrived == false) actions.addAction(carContext.action(R.drawable.ic_search) { screenManager.push(AheadScreen(carContext, model)) })
        if (g?.arrived != true) actions.addAction(carContext.action(if (muted) R.drawable.ic_mute else R.drawable.ic_volume) { model.navigator.mute(!muted) })
        actions.addAction(Action.Builder().setTitle(carContext.getString(if (g?.arrived == true) R.string.finish else R.string.stop)).setOnClickListener { model.navigator.stop() }.build())
        val template = NavigationTemplate.Builder().setActionStrip(actions.build()).setMapActionStrip(carContext.mapActions(model)).setBackgroundColor(CarColor.GREEN)
        if (g != null) template.setNavigationInfo(info(g))
        if (g != null && !g.arrived && !g.recalculating) template.setDestinationTravelEstimate(estimate(g.metersLeft, g.secondsLeft))
        return template.build()
    }

    private fun info(g: Guidance): NavigationTemplate.NavigationInfo {
        if (g.arrived) return MessageInfo.Builder(carContext.getString(R.string.arrived)).setText(g.destination.name).setImage(carContext.whiteIcon(R.drawable.ic_arrive)).build()
        if (g.gpsLost) return MessageInfo.Builder(carContext.getString(R.string.gps_lost)).setText(g.instruction?.primaryContent?.text.orEmpty()).setImage(carContext.whiteIcon(R.drawable.ic_locate)).build()
        if (g.recalculating) return MessageInfo.Builder(carContext.getString(R.string.rerouting)).setImage(carContext.whiteIcon(R.drawable.ic_route)).build()
        if (g.status == RouteStatus.OFF_ROUTE_OFFLINE) return MessageInfo.Builder(carContext.getString(R.string.off_route_offline)).setImage(carContext.whiteIcon(R.drawable.ic_offline)).build()
        val step = carStep(carContext, g)
        return if (step == null) RoutingInfo.Builder().setLoading(true).build() else RoutingInfo.Builder().setCurrentStep(step, distance(g.metersToManeuver)).build()
    }
}

/** What to look for on what is left of the route. */
class AheadScreen(car: CarContext, private val model: CarModel) : Screen(car) {
    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        for (kind in PlaceKind.onTheWay.take(carContext.listLimit())) list.addItem(
            Row.Builder().setTitle(carContext.getString(kind.label)).setImage(carContext.icon(kind.icon)).setBrowsable(true)
                .setOnClickListener { screenManager.push(AheadPlacesScreen(carContext, model, kind)) }.build(),
        )
        return carContext.besideMap(model, carContext.getString(R.string.along_route), ListTemplate.Builder().setSingleList(list.build()))
    }
}

/** Places of one kind along the route: one touch makes it a stop. */
class AheadPlacesScreen(car: CarContext, private val model: CarModel, private val kind: PlaceKind) : Screen(car) {
    private var places: Load<List<AlongPlace>> = Load.Loading

    init {
        lifecycleScope.launch {
            places = try { Load.Ready(model.navigator.ahead(kind)) } catch (e: ServerException) { Load.Failed(e.problem) }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val template = ListTemplate.Builder()
        when (val p = places) {
            is Load.Ready -> {
                val list = ItemList.Builder().setNoItemsMessage(carContext.getString(R.string.nothing_along))
                for (found in p.value.take(carContext.listLimit())) list.addItem(row(found))
                template.setSingleList(list.build())
            }
            is Load.Failed -> template.setSingleList(ItemList.Builder().setNoItemsMessage(carContext.getString(p.problem.text())).build())
            else -> template.setLoading(true)
        }
        return carContext.besideMap(model, carContext.getString(kind.label), template)
    }

    private fun row(found: AlongPlace): Row {
        val detour = if (found.detourSeconds < 30) carContext.getString(R.string.no_detour) else carContext.getString(R.string.detour, plainDuration(carContext.resources, found.detourSeconds))
        val text = SpannableString("  · $detour")
        text.setSpan(DistanceSpan.create(distance(found.meters)), 0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        return Row.Builder().setTitle(found.place.name).addText(text).setImage(carContext.icon(kind.icon)).setOnClickListener {
            model.navigator.addStop(found.place)
            screenManager.popTo(GUIDANCE)
        }.build()
    }
}

private const val GUIDANCE = "guidance"

/** A list with its title, the map staying visible beside it. */
private fun CarContext.besideMap(model: CarModel, title: String, list: ListTemplate.Builder): Template =
    MapWithContentTemplate.Builder()
        .setContentTemplate(list.setHeader(Header.Builder().setStartHeaderAction(Action.BACK).setTitle(title).build()).build())
        .setMapController(MapController.Builder().setMapActionStrip(mapActions(model)).build()).build()

internal fun estimate(meters: Double, seconds: Double): TravelEstimate =
    TravelEstimate.Builder(distance(meters), DateTimeWithZone.create(ZonedDateTime.now().plusSeconds(seconds.toLong()))).setRemainingTimeSeconds(seconds.toLong()).build()
