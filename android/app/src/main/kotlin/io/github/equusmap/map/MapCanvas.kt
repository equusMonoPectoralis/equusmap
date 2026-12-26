package io.github.equusmap.map

import android.annotation.SuppressLint
import android.graphics.PointF
import android.graphics.RectF
import android.location.Location
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.equusmap.R
import io.github.equusmap.data.MapOptions
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.net.Point
import io.github.equusmap.net.Region
import io.github.equusmap.ui.theme.RouteColors
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory as P
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Polygon

/** How the camera moves with the phone. Both DRIVING ones are for the guidance: the road up, or the north up. */
enum class Tracking { NONE, NORTH, DRIVING, DRIVING_NORTH }

/** Part of a journey by public transport, in the colour of its line. */
data class MapLeg(val points: List<Point>, val color: String?, val onFoot: Boolean)

/** [image] is the one of a kind of place, or [STOP]. */
data class Mark(val at: Point, val image: String)

/** What the map must show. The map never decides anything by itself. */
data class MapContent(
    /** Address of a style, or the style itself. */
    val style: String?,
    val dark: Boolean,
    val region: Region?,
    val options: MapOptions = MapOptions(),
    /** Places to show. */
    val kinds: Set<PlaceKind> = emptySet(),
    /** Where the map opens; the whole region otherwise. */
    val openAt: Point? = null,
    /** Always seen from above, north up. */
    val flat: Boolean = false,
    /** Rings of an area to point out. */
    val shape: List<List<Point>> = emptyList(),
    val pin: Point? = null,
    /** Small drawings that can be touched. */
    val marks: List<Mark> = emptyList(),
    /** Where to look, without a marker. */
    val lookAt: Point? = null,
    val routes: List<List<Point>> = emptyList(),
    val selected: Int = 0,
    /** The way already travelled, in grey over the route. */
    val passed: List<List<Point>> = emptyList(),
    val legs: List<MapLeg> = emptyList(),
    /** Points joined by straight lines. */
    val measure: List<Point> = emptyList(),
    /** Polygons with their holes, shown whole once. */
    val reach: List<List<List<Point>>> = emptyList(),
    val location: Location? = null,
    val tracking: Tracking = Tracking.NONE,
    /** Each new value shows the whole route once. */
    val overview: Int = 0,
    /** Guidance: the whole route is shown only when [overview] changes, and the screen draws its own compass. */
    val guiding: Boolean = false,
    /** Pixels hidden by bars and sheets. */
    val top: Int = 0,
    /** Where the compass goes; just below [top] unless a button is already there. */
    val compassTop: Int = top,
    val bottom: Int = 0,
    val start: Int = 0,
    val end: Int = 0,
) {
    companion object {
        /** Space in dp between the bars and what [MapEvents.onFrame] reports. */
        const val FRAME = 20
        const val OPEN_ZOOM = 9.5
    }
}

/** Each screen says what it cares about. */
interface MapEvents {
    fun onLongPress(at: Point) = Unit
    fun onRouteTap(index: Int) = Unit
    fun onMoved(centre: Point, zoom: Double) = Unit
    fun onMark(index: Int) = Unit
    fun onTap(at: Point) = Unit

    /** Degrees between the north and the top of the screen. */
    fun onTurned(bearing: Double) = Unit

    /** The user moved the map: stop following. */
    fun onTrackingLost() = Unit

    /** The area seen between the bars, when the map is flat. */
    fun onFrame(shown: Region) = Unit
}

@Composable
fun MapCanvas(content: MapContent, events: MapEvents, description: String, modifier: Modifier = Modifier, onMap: (MapLibreMap) -> Unit = {}) {
    val context = LocalContext.current
    val res = LocalResources.current
    val listener by rememberUpdatedState(events)
    val shown by rememberUpdatedState(content)
    var saved by rememberSaveable { mutableStateOf<CameraPosition?>(null) }
    var placed by rememberSaveable { mutableStateOf(false) }
    // A new view starts on the whole world: that must not replace the position to restore.
    var restored by remember { mutableStateOf(false) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val view = remember {
        val options = MapLibreMapOptions.createFromAttributes(context).textureMode(false)
            .logoEnabled(false).attributionEnabled(false).compassEnabled(true)
            .compassImage(ResourcesCompat.getDrawable(res, R.drawable.map_compass, null))
        MapView(context, options).apply {
            onCreate(null)
            getMapAsync { m ->
                m.addOnMapLongClickListener { p -> listener.onLongPress(Point(p.latitude, p.longitude)); true }
                m.addOnMapClickListener { p ->
                    val at = m.projection.toScreenLocation(p)
                    val slop = 24 * resources.displayMetrics.density
                    val around = RectF(at.x - slop, at.y - slop, at.x + slop, at.y + slop)
                    val mark = m.queryRenderedFeatures(around, MARKS).firstOrNull()?.getNumberProperty("index")?.toInt()
                    if (mark != null) { listener.onMark(mark); return@addOnMapClickListener true }
                    val hit = m.queryRenderedFeatures(around, ROUTES)
                    val index = hit.firstOrNull()?.getNumberProperty("index")?.toInt()
                    if (index != null) listener.onRouteTap(index) else listener.onTap(Point(p.latitude, p.longitude))
                    index != null
                }
                m.addOnCameraMoveListener { listener.onTurned(m.cameraPosition.bearing) }
                m.addOnCameraIdleListener {
                    if (restored) saved = m.cameraPosition
                    if (shown.flat) listener.onFrame(frame(m, this, shown))
                    m.cameraPosition.target?.let { listener.onMoved(Point(it.latitude, it.longitude), m.cameraPosition.zoom) }
                }
                map = m
                onMap(m)
            }
        }
    }
    BindLifecycle(view)
    AndroidView({ view }, modifier) { it.contentDescription = description }

    val m = map ?: return
    LaunchedEffect(m, content.style) {
        val source = content.style ?: return@LaunchedEffect
        style = null
        m.setStyle(if (source.startsWith("{")) Style.Builder().fromJson(source) else Style.Builder().fromUri(source)) { loaded -> prepare(res, loaded, content.dark); style = loaded }
    }
    val driving = content.tracking == Tracking.DRIVING
    LaunchedEffect(m, content.top, content.bottom, content.start, content.end, content.compassTop, driving) {
        // While driving, the road ahead matters more than the road behind.
        val ahead = if (driving) ((view.height - content.top - content.bottom) * 0.35f).toInt().coerceAtLeast(0) else 0
        // Its replacement moves the camera, which would disturb the one that follows the position.
        @Suppress("DEPRECATION")
        m.setPadding(content.start, content.top + ahead, content.end, content.bottom)
        val margin = (12 * res.displayMetrics.density).toInt()
        m.uiSettings.isCompassEnabled = !content.guiding
        m.uiSettings.isRotateGesturesEnabled = !content.flat
        m.uiSettings.isTiltGesturesEnabled = !content.flat
        if (content.flat && restored) listener.onFrame(frame(m, view, content))
        m.uiSettings.setCompassMargins(margin, content.compassTop + margin, content.end + margin, margin)
    }
    LaunchedEffect(m, content.region) {
        val r = content.region ?: return@LaunchedEffect
        val position = saved
        if (placed && position != null) m.cameraPosition = CameraPosition.Builder(position).padding(null).build()
        else if (content.openAt != null) m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(content.openAt.lat, content.openAt.lon), MapContent.OPEN_ZOOM))
        else m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(r.north, r.east, r.south, r.west), 0))
        placed = true
        restored = true
    }
    val ready = style ?: return
    LaunchedEffect(ready, content.options, content.kinds) {
        // An older server may not know these layers.
        fun show(layer: String, on: Boolean) { ready.getLayer(layer)?.setProperties(P.visibility(if (on) Property.VISIBLE else Property.NONE)) }
        show("poi", content.kinds.isNotEmpty())
        ready.getLayerAs<SymbolLayer>("poi")?.let { choosePlaces(it, content.kinds) }
        show("building", !content.options.buildings3d || ready.getLayer("building-3d") == null)
        show("building-3d", content.options.buildings3d)
        show(CYCLING, content.options.cycling)
        // The places have their own list.
        for (layer in ready.layers) if (layer is SymbolLayer && layer.id != "poi" && layer.sourceLayer.isNotEmpty()) show(layer.id, content.options.names)
    }
    LaunchedEffect(ready, content.measure) {
        val line = if (content.measure.size > 1) listOf(Feature.fromGeometry(LineString.fromLngLats(content.measure.map { it.geo() }))) else emptyList()
        ready.getSourceAs<GeoJsonSource>(MEASURE)?.setGeoJson(FeatureCollection.fromFeatures(line + content.measure.map { Feature.fromGeometry(it.geo()) }))
    }
    LaunchedEffect(ready, content.reach, content.top, content.bottom, content.start) {
        ready.getSourceAs<GeoJsonSource>(REACH)?.setGeoJson(FeatureCollection.fromFeatures(content.reach.map { rings -> Feature.fromGeometry(Polygon.fromLngLats(rings.map { ring -> ring.map { it.geo() } })) }))
        val all = content.reach.flatten().flatten()
        if (all.size > 2) {
            val margin = (24 * res.displayMetrics.density).toInt()
            m.animateCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(all.map { LatLng(it.lat, it.lon) }).build(), content.start + margin, content.top + margin, content.end + margin, content.bottom + margin))
        }
    }
    LaunchedEffect(ready, content.shape, content.top, content.bottom) {
        val rings = content.shape.map { ring -> ring.map { it.geo() } }
        ready.getSourceAs<GeoJsonSource>(SHAPE)?.setGeoJson(FeatureCollection.fromFeatures(rings.map { Feature.fromGeometry(Polygon.fromLngLats(listOf(it))) }))
        val all = content.shape.flatten().map { LatLng(it.lat, it.lon) }
        if (all.size > 2) {
            val margin = (32 * res.displayMetrics.density).toInt()
            val room = intArrayOf(content.start + margin, content.top + margin, content.end + margin, content.bottom + margin)
            // Farther than needed: the neighbours tell where the area is.
            m.getCameraForLatLngBounds(LatLngBounds.Builder().includes(all).build(), room)?.let { near ->
                m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(near).zoom((near.zoom - 1.5).coerceIn(0.0, 6.0)).build()))
            }
        }
    }
    LaunchedEffect(ready, content.lookAt) {
        content.lookAt?.let { m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lon), 17.5)) }
    }
    val finish = content.routes.isNotEmpty() || content.legs.isNotEmpty()
    val still = finish || content.reach.isNotEmpty()
    LaunchedEffect(ready, content.pin, finish, content.top, content.bottom, content.start) {
        ready.getSourceAs<GeoJsonSource>(PIN)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(content.pin?.let { Feature.fromGeometry(it.geo()).apply { addStringProperty("icon", if (finish) FINISH else PIN) } })),
        )
        val pin = content.pin
        if (pin != null && !still) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(pin.lat, pin.lon), maxOf(m.cameraPosition.zoom, 15.0)))
        }
    }
    LaunchedEffect(ready, content.routes, content.selected) {
        val features = content.routes.mapIndexed { i, line ->
            Feature.fromGeometry(LineString.fromLngLats(line.map { it.geo() })).apply {
                addNumberProperty("index", i)
                addBooleanProperty("selected", i == content.selected)
            }
        }
        ready.getSourceAs<GeoJsonSource>(ROUTES)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    LaunchedEffect(ready, content.passed) {
        ready.getSourceAs<GeoJsonSource>(PASSED)?.setGeoJson(FeatureCollection.fromFeatures(content.passed.filter { it.size > 1 }.map { way -> Feature.fromGeometry(LineString.fromLngLats(way.map { it.geo() })) }))
    }
    LaunchedEffect(ready, content.marks) {
        val features = content.marks.mapIndexed { i, mark -> Feature.fromGeometry(mark.at.geo()).apply { addNumberProperty("index", i); addStringProperty("image", mark.image) } }
        ready.getSourceAs<GeoJsonSource>(MARKS)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    LaunchedEffect(ready, content.legs) {
        val features = content.legs.flatMap { leg ->
            val color = leg.color ?: RouteColors.selected(content.dark)
            val line = Feature.fromGeometry(LineString.fromLngLats(leg.points.map { it.geo() })).apply {
                addStringProperty("kind", if (leg.onFoot) "walk" else "ride"); addStringProperty("color", color)
            }
            val ends = if (leg.onFoot) emptyList() else listOf(leg.points.first(), leg.points.last())
            listOf(line) + ends.map { p -> Feature.fromGeometry(p.geo()).apply { addStringProperty("kind", "stop"); addStringProperty("color", color) } }
        }
        ready.getSourceAs<GeoJsonSource>(LEGS)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    var overviewed by remember { mutableIntStateOf(0) }
    val free = content.tracking == Tracking.NONE
    LaunchedEffect(ready, content.routes, content.legs, content.overview, content.top, content.bottom, content.start, content.guiding && free) {
        if (content.guiding && content.overview == overviewed) return@LaunchedEffect
        val all = content.routes.flatten() + content.legs.flatMap { it.points }
        if (all.size > 1 && free) {
            overviewed = content.overview
            val bounds = LatLngBounds.Builder().includes(all.map { LatLng(it.lat, it.lon) }).build()
            val pin = (48 * res.displayMetrics.density).toInt() // the marker of the destination stands above its point
            // This padding replaces the one of the map, so it must include what bars and sheets hide.
            val margin = (40 * res.displayMetrics.density).toInt()
            val room = intArrayOf(content.start + margin, content.top + margin + pin, content.end + margin, content.bottom + margin)
            // From the tilted view of the guidance, the route would look far away: it is shown from above, north up.
            val above = if (content.guiding) m.getCameraForLatLngBounds(bounds, room, 0.0, 0.0) else null
            m.animateCamera(if (above != null) CameraUpdateFactory.newCameraPosition(above) else CameraUpdateFactory.newLatLngBounds(bounds, room[0], room[1], room[2], room[3]))
        }
    }
    ShowLocation(m, ready, content) { listener.onTrackingLost() }
}

private fun frame(map: MapLibreMap, view: MapView, content: MapContent): Region {
    val margin = MapContent.FRAME * view.resources.displayMetrics.density
    val a = map.projection.fromScreenLocation(PointF(content.start + margin, content.top + margin))
    val b = map.projection.fromScreenLocation(PointF(view.width - content.end - margin, view.height - content.bottom - margin))
    return Region(west = a.longitude, south = b.latitude, east = b.longitude, north = a.latitude)
}

@SuppressLint("MissingPermission") // locations only arrive once the permission is granted
@Composable
private fun ShowLocation(map: MapLibreMap, style: Style, content: MapContent, onLost: () -> Unit) {
    val context = LocalContext.current
    val res = LocalResources.current
    val lost by rememberUpdatedState(onLost)
    val hasLocation = content.location != null
    LaunchedEffect(style, hasLocation) {
        if (!hasLocation) return@LaunchedEffect
        map.locationComponent.activateLocationComponent(
            LocationComponentActivationOptions.builder(context, style).useDefaultLocationEngine(false)
                .locationComponentOptions(
                    LocationComponentOptions.builder(context).trackingGesturesManagement(true)
                        .foregroundDrawable(R.drawable.map_position).gpsDrawable(R.drawable.map_driving).bearingDrawable(R.drawable.map_heading)
                        .foregroundTintColor(null).bearingTintColor(null).accuracyColor(res.getColor(R.color.position, null)).accuracyAlpha(0.14f).build(),
                ).build(),
        )
        map.locationComponent.isLocationComponentEnabled = true
    }
    LaunchedEffect(style, content.location) {
        content.location?.let { if (map.locationComponent.isLocationComponentActivated) map.locationComponent.forceLocationUpdate(it) }
    }
    LaunchedEffect(style, hasLocation, content.tracking) {
        if (!hasLocation) return@LaunchedEffect
        val component = map.locationComponent
        component.renderMode = if (content.guiding || content.tracking == Tracking.DRIVING) RenderMode.GPS else RenderMode.COMPASS
        when (content.tracking) {
            Tracking.NONE -> component.cameraMode = CameraMode.NONE
            Tracking.NORTH -> {
                // Seen from above again after a trip, whatever else moves the camera at that moment.
                component.cameraMode = CameraMode.NONE
                map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(map.cameraPosition).tilt(0.0).bearing(0.0).build()))
                component.setCameraMode(CameraMode.TRACKING, 600, maxOf(map.cameraPosition.zoom, 15.0), null, 0.0, null)
            }
            Tracking.DRIVING -> component.setCameraMode(CameraMode.TRACKING_GPS, 600, 17.0, null, 50.0, null)
            Tracking.DRIVING_NORTH -> component.setCameraMode(CameraMode.TRACKING_GPS_NORTH, 600, 16.0, null, 0.0, null)
        }
    }
    DisposableEffect(map, style) {
        val tracking = object : OnCameraTrackingChangedListener {
            override fun onCameraTrackingDismissed() = lost()
            override fun onCameraTrackingChanged(currentMode: Int) = Unit
        }
        map.locationComponent.addOnCameraTrackingChangedListener(tracking)
        onDispose { map.locationComponent.removeOnCameraTrackingChangedListener(tracking) }
    }
}

@Composable
private fun BindLifecycle(view: MapView) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, lifecycle) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) view.onPause()
            if (started) view.onStop()
            view.onDestroy()
        }
    }
}
