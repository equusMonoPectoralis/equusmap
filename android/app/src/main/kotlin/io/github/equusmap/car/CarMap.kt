package io.github.equusmap.car

import android.app.Presentation
import android.content.Context
import android.graphics.PointF
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.view.Display
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.equusmap.map.MapCanvas
import io.github.equusmap.map.MapContent
import io.github.equusmap.map.MapEvents
import io.github.equusmap.map.Tracking
import io.github.equusmap.net.Point
import io.github.equusmap.ui.Attribution
import io.github.equusmap.ui.theme.AppTheme
import kotlin.math.ln
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap

/**
 * The car only gives a surface to draw on. A virtual display on this surface
 * holds a window with the same map as the phone.
 */
class CarMap(private val car: CarContext, private val model: CarModel) : SurfaceCallback {
    private var display: VirtualDisplay? = null
    private var window: CarWindow? = null
    private var width = 0
    private var height = 0

    /** Part of the surface that the car does not cover. */
    private var free by mutableStateOf<Rect?>(null)

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        release()
        val surface = surfaceContainer.surface ?: return
        width = surfaceContainer.width
        height = surfaceContainer.height
        val screen = car.getSystemService(DisplayManager::class.java)
            .createVirtualDisplay("equusMap", width, height, surfaceContainer.dpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
        display = screen
        window = CarWindow(car, screen.display) { Content() }.also { w -> w.show(); model.zoom = { steps -> w.zoom(steps) } }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) = release()

    override fun onVisibleAreaChanged(visibleArea: Rect) { free = visibleArea }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        model.follow(false)
        window?.map?.scrollBy(-distanceX, -distanceY)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (scaleFactor > 0) window?.zoom(ln(scaleFactor.toDouble()) / ln(2.0), PointF(focusX, focusY).takeIf { focusX >= 0 && focusY >= 0 })
    }

    private fun release() {
        model.zoom = {}
        window?.dismiss()
        window = null
        display?.release()
        display = null
    }

    @Composable
    private fun Content() {
        val dark by model.dark.collectAsState()
        val view by model.view.collectAsState()
        val guidance by model.navigator.state.collectAsState()
        val position by model.position.collectAsState()
        val region by model.region.collectAsState()
        val offline by model.backend.offline.collectAsState()
        val data by model.store.data.collectAsState()
        val here = (guidance?.location ?: position)?.let { Point(it.latitude, it.longitude) }
        val area = if (offline) here?.let(model.backend.areas::covering) else null
        val mapVersion by model.backend.mapVersion.collectAsState()
        val style = remember(dark, offline, area, mapVersion) { model.backend.mapStyle(dark, offline, here) }
        val g = guidance
        val lines = remember(g?.line, view.routes) { g?.let { listOf(it.line) } ?: view.routes.map { r -> r.geometry.map { Point(it.lat, it.lng) } } }
        val pin = g?.destination ?: view.pin
        val room = free ?: Rect(0, 0, width, height)
        AppTheme(dark) {
            Box(Modifier.fillMaxSize()) {
                MapCanvas(
                    MapContent(
                        style = style, dark = dark, options = data.mapOptions, kinds = data.kinds(true), marks = g?.marks.orEmpty(), region = region,
                        pin = pin?.let { Point(it.lat, it.lon) }, routes = lines, selected = if (g == null) view.selected else 0, location = g?.location ?: position,
                        tracking = when { !view.following || (g == null && pin != null) -> Tracking.NONE; g != null -> Tracking.DRIVING; else -> Tracking.NORTH },
                        top = room.top, bottom = height - room.bottom, start = room.left, end = width - room.right,
                    ),
                    remember {
                        object : MapEvents {
                            override fun onLongPress(at: Point) = Unit
                            override fun onRouteTap(index: Int) = Unit
                            override fun onMoved(centre: Point, zoom: Double) = Unit
                            override fun onTrackingLost() = Unit
                        }
                    },
                    "", Modifier.fillMaxSize(), onMap = { window?.map = it },
                )
                Attribution(Modifier.align(Alignment.BottomStart).offset { IntOffset(room.left, room.bottom - height) })
            }
        }
    }
}

/** A window outside any activity: it brings its own lifecycle for the views inside. */
private class CarWindow(context: Context, display: Display, private val content: @Composable () -> Unit) : Presentation(context, display), SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = saved.savedStateRegistry
    var map: MapLibreMap? = null

    fun zoom(steps: Double, at: PointF? = null) {
        val m = map ?: return
        if (at == null) m.animateCamera(CameraUpdateFactory.zoomBy(steps)) else m.moveCamera(CameraUpdateFactory.zoomBy(steps, android.graphics.Point(at.x.toInt(), at.y.toInt())))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        saved.performRestore(null)
        window?.decorView?.let { it.setViewTreeLifecycleOwner(this); it.setViewTreeSavedStateRegistryOwner(this) }
        setContentView(ComposeView(context).apply { setContent(content) })
        registry.currentState = Lifecycle.State.RESUMED
    }

    override fun onStop() {
        super.onStop()
        map = null
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
