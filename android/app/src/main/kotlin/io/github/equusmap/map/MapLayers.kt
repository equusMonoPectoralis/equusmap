package io.github.equusmap.map

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.annotation.DrawableRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import io.github.equusmap.R
import io.github.equusmap.data.PlaceKind
import io.github.equusmap.net.Point
import io.github.equusmap.ui.theme.RouteColors
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory as P
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString

internal const val ROUTES = "app-routes"
internal const val PASSED = "app-passed"
internal const val LEGS = "app-legs"
internal const val PIN = "app-pin"
internal const val MARKS = "app-marks"
const val STOP = "app-stop"
internal const val SHAPE = "app-shape"
internal const val FINISH = "app-finish"
internal const val MEASURE = "app-measure"
internal const val REACH = "app-reach"
internal const val CYCLING = "app-cycling"

internal fun Point.geo() = org.maplibre.geojson.Point.fromLngLat(lon, lat)

/** Countries from a file of the app: no server, no names. */
fun worldStyle(dark: Boolean): String {
    val (sea, land, border) = if (dark) Triple("#12303F", "#26302B", "#4A5750") else Triple("#A6D5EE", "#F3F1EA", "#B9C2BB")
    return """{"version":8,"sources":{"world":{"type":"geojson","data":"asset://world.json"}},"layers":[
        {"id":"sea","type":"background","paint":{"background-color":"$sea"}},
        {"id":"land","type":"fill","source":"world","paint":{"fill-color":"$land"}},
        {"id":"border","type":"line","source":"world","paint":{"line-color":"$border","line-width":0.8}}]}"""
}

/** Adds the app's own layers: routes below the names, the pin above everything. */
internal fun prepare(res: Resources, style: Style, dark: Boolean) {
    style.addSource(GeoJsonSource(SHAPE))
    style.addLayer(FillLayer(SHAPE, SHAPE).withProperties(P.fillColor(RouteColors.selected(dark)), P.fillOpacity(0.25f)))
    style.addLayer(LineLayer("$SHAPE-line", SHAPE).withProperties(P.lineColor(RouteColors.selected(dark)), P.lineWidth(2.5f)))
    style.addSource(GeoJsonSource(ROUTES))
    style.addSource(GeoJsonSource(PASSED))
    style.addSource(GeoJsonSource(LEGS))
    style.addSource(GeoJsonSource(PIN))
    style.addSource(GeoJsonSource(MARKS))
    for (kind in PlaceKind.entries) style.addImage(kind.image, badge(res, kind.icon, kind.color.toInt()))
    style.addImage(STOP, badge(res, R.drawable.ic_place, STOP_COLOR))
    val selected = Expression.get("selected")
    fun pick(on: String, off: String) = Expression.switchCase(selected, Expression.literal(on), Expression.literal(off))
    fun width(extra: Float) = P.lineWidth(
        Expression.interpolate(Expression.exponential(1.5f), Expression.zoom(), Expression.stop(8, 4f + extra), Expression.stop(18, 14f + extra)),
    )
    val order = P.lineSortKey(Expression.switchCase(selected, Expression.literal(1f), Expression.literal(0f)))
    val round = arrayOf(P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND))
    val outline = LineLayer("$ROUTES-outline", ROUTES)
        .withProperties(order, P.lineColor(pick(RouteColors.outline(dark), RouteColors.alternative(dark))), width(3f), *round)
    val line = LineLayer(ROUTES, ROUTES)
        .withProperties(order, P.lineColor(pick(RouteColors.selected(dark), RouteColors.alternative(dark))), width(0f), *round)
    val passed = LineLayer(PASSED, PASSED).withProperties(P.lineColor(RouteColors.passed(dark)), width(3f), *round)
    val firstLabel = style.layers.firstOrNull { it is SymbolLayer }?.id
    fun kind(name: String) = Expression.eq(Expression.get("kind"), Expression.literal(name))
    val color = Expression.toColor(Expression.get("color"))
    val walk = LineLayer("$LEGS-walk", LEGS).withFilter(kind("walk"))
        .withProperties(P.lineColor(RouteColors.selected(dark)), P.lineWidth(6f), P.lineDasharray(arrayOf(0.01f, 1.6f)), *round)
    val edge = LineLayer("$LEGS-edge", LEGS).withFilter(kind("ride")).withProperties(P.lineColor(if (dark) "#FFFFFF" else "#2F3437"), width(3f), *round)
    val ride = LineLayer(LEGS, LEGS).withFilter(kind("ride")).withProperties(P.lineColor(color), width(0f), *round)
    val stops = CircleLayer("$LEGS-stops", LEGS).withFilter(kind("stop"))
        .withProperties(P.circleColor("#FFFFFF"), P.circleRadius(5f), P.circleStrokeColor(color), P.circleStrokeWidth(3f))
    style.addSource(GeoJsonSource(REACH))
    style.addSource(GeoJsonSource(MEASURE))
    val zone = FillLayer(REACH, REACH).withProperties(P.fillColor(RouteColors.selected(dark)), P.fillOpacity(0.22f))
    val zoneEdge = LineLayer("$REACH-line", REACH).withProperties(P.lineColor(RouteColors.selected(dark)), P.lineWidth(2.5f))
    // Cycleways and ways signed for bicycles, from the map itself.
    val cycling = LineLayer(CYCLING, "map").withSourceLayer("transportation").withFilter(Expression.raw(CYCLEWAYS))
        .withProperties(P.lineColor(if (dark) "#5FD38A" else "#1E8E4A"), P.lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(11, 1f), Expression.stop(15, 2.5f), Expression.stop(18, 6f))), *round, P.visibility(Property.NONE))
    val under = listOfNotNull(cycling.takeIf { style.getSource("map") != null }, zone, zoneEdge)
    for (layer in under + listOf(outline, line, passed, walk, edge, ride, stops)) if (firstLabel != null) style.addLayerBelow(layer, firstLabel) else style.addLayer(layer)
    style.addImage(PIN, checkNotNull(ResourcesCompat.getDrawable(res, R.drawable.map_pin, null)))
    style.addImage(FINISH, checkNotNull(ResourcesCompat.getDrawable(res, R.drawable.map_finish, null)))
    style.addLayer(LineLayer(MEASURE, MEASURE).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString"))).withProperties(P.lineColor(RouteColors.selected(dark)), P.lineWidth(4f), *round))
    style.addLayer(
        CircleLayer("$MEASURE-points", MEASURE).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
            .withProperties(P.circleColor("#FFFFFF"), P.circleRadius(6f), P.circleStrokeColor(RouteColors.selected(dark)), P.circleStrokeWidth(3f)),
    )
    style.addLayer(SymbolLayer(MARKS, MARKS).withProperties(P.iconImage(Expression.get("image")), P.iconAllowOverlap(true), P.iconIgnorePlacement(true)))
    style.addLayer(
        SymbolLayer(PIN, PIN).withProperties(
            P.iconImage(Expression.get("icon")), P.iconAnchor(Property.ICON_ANCHOR_BOTTOM), P.iconAllowOverlap(true), P.iconIgnorePlacement(true),
        ),
    )
}

private const val CYCLEWAYS = """["any",["==",["get","subclass"],"cycleway"],["==",["get","bicycle"],"designated"]]"""

private const val STOP_COLOR = 0xFFB86E00.toInt()

/** White drawing on a coloured disc with a white edge. */
private fun badge(res: Resources, @DrawableRes icon: Int, color: Int): Bitmap {
    val size = (30 * res.displayMetrics.density).toInt()
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE }
    val middle = size / 2f
    canvas.drawCircle(middle, middle, middle, paint)
    canvas.drawCircle(middle, middle, middle * 0.9f, paint.apply { this.color = color })
    val margin = (size * 0.23f).toInt()
    checkNotNull(ResourcesCompat.getDrawable(res, icon, null)).mutate().apply { setTint(Color.WHITE); setBounds(margin, margin, size - margin, size - margin) }.draw(canvas)
    return bitmap
}

/** The places of the map: only the kinds that are wanted, each with its drawing. */
internal fun choosePlaces(layer: SymbolLayer, kinds: Set<PlaceKind>) {
    layer.setFilter(Expression.raw(placeFilter(kinds)))
    layer.minZoom = 15f
    layer.setProperties(
        P.iconImage(Expression.raw("""["concat","kind-",$KIND_OF]""")), P.iconSize(0.72f), P.textOptional(true),
        P.textAnchor(Property.TEXT_ANCHOR_TOP), P.textOffset(arrayOf(0f, 1.1f)),
    )
}

private fun words(list: List<String>) = list.joinToString(",", "[", "]") { "\"$it\"" }

private fun match(property: String, values: (PlaceKind) -> List<String>, otherwise: String) = PlaceKind.entries.filter { values(it).isNotEmpty() }
    .joinToString(",", """["match",["to-string",["get","$property"]],""", ",$otherwise]") { "${words(values(it))},\"${it.name}\"" }

/** The name of the [PlaceKind] of a place of the map. The subclass says more than the class. */
private val KIND_OF = match("subclass", PlaceKind::subclasses, match("class", PlaceKind::classes, "\"${PlaceKind.OTHER.name}\""))

/** Useful even without a name. */
private val NAMELESS = listOf(PlaceKind.FUEL, PlaceKind.CHARGING, PlaceKind.ATM, PlaceKind.TOILETS, PlaceKind.PHARMACY)

fun placeFilter(kinds: Set<PlaceKind>): String {
    val shown = words(kinds.map { it.name })
    // The closer the map, the more places; the most important ones first.
    val rank = """["<=",["coalesce",["get","rank"],0],["step",["zoom"],6,16,20,17,60,18,100000]]"""
    return """["all",$rank,["in",$KIND_OF,["literal",$shown]],["any",["has","name"],["in",$KIND_OF,["literal",${words(NAMELESS.map { it.name })}]]]]"""
}
