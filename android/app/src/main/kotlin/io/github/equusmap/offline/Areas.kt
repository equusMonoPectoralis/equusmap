package io.github.equusmap.offline

import android.content.Context
import io.github.equusmap.net.AppJson
import io.github.equusmap.net.Point
import io.github.equusmap.net.Region
import java.io.File
import java.io.IOException
import kotlin.math.cos
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** A part of the map kept on this phone. [data] is the version of the server's data it was made from. */
@Serializable
data class Area(val id: String, val name: String, val bounds: Region, val data: String, val bytes: Long, val savedAt: Long)

operator fun Region.contains(p: Point) = p.lat in south..north && p.lon in west..east

/** Approximate size in kilometres, west to east then south to north. */
fun Region.kilometers(): Pair<Double, Double> =
    (east - west) * 111.32 * cos(Math.toRadians((south + north) / 2)) to (north - south) * 111.32

/** The areas stored on this phone. Android never copies this folder to a cloud backup. */
class Areas(context: Context) {
    private val root = File(context.noBackupFilesDir, "areas")
    val pending = File(context.noBackupFilesDir, "area-download")
    val look = File(context.noBackupFilesDir, "map-look")
    private val state = MutableStateFlow(read())
    val list: StateFlow<List<Area>> = state.asStateFlow()

    private val engines = mutableMapOf<String, PhoneRouter>()
    private val indexes = mutableMapOf<String, PlaceIndex>()

    private fun read(): List<Area> = root.listFiles().orEmpty().mapNotNull { dir ->
        try {
            AppJson.decodeFromString<Area>(File(dir, INFO).readText())
        } catch (_: IOException) { null } catch (_: SerializationException) { null }
    }.sortedBy { it.savedAt }

    fun folder(area: Area) = File(root, area.id)

    /** Moves a finished download in place. [replaces] is the older version of the same area. */
    @Synchronized
    fun add(area: Area, from: File, replaces: String?) {
        File(from, INFO).writeText(AppJson.encodeToString(Area.serializer(), area))
        root.mkdirs()
        if (!from.renameTo(folder(area))) throw IOException("The area could not be stored")
        state.update { it.filter { a -> a.id != replaces } + area }
        replaces?.let(::drop)
    }

    @Synchronized
    fun remove(area: Area) {
        state.update { it - area }
        drop(area.id)
    }

    @Synchronized
    fun removeAll() {
        state.value.forEach { remove(it) }
        pending.deleteRecursively()
        look.deleteRecursively()
    }

    private fun drop(id: String) {
        engines.remove(id)?.close()
        indexes.remove(id)?.close()
        File(root, id).deleteRecursively()
    }

    /** The most recent area that holds every point. */
    fun covering(vararg points: Point): Area? = state.value.lastOrNull { a -> points.all { it in a.bounds } }

    @Synchronized
    fun router(area: Area): PhoneRouter = engines.getOrPut(area.id) { PhoneRouter(folder(area)) }

    @Synchronized
    fun places(area: Area): PlaceIndex = indexes.getOrPut(area.id) { PlaceIndex(File(folder(area), PLACES)) }

    /** Null until the drawing files are complete. */
    fun style(area: Area, dark: Boolean): String? = try {
        localStyle(File(look, if (dark) "dark.json" else "light.json").readText(), File(folder(area), MAP).path, File(look, "fonts").path)
    } catch (_: IOException) { null }

    companion object {
        const val INFO = "area.json"
        const val MAP = "map.pmtiles"
        const val ROADS = "roads.tar"
        const val PLACES = "places.db"

        /** Address put in the styles by the server, replaced by files when the map is shown. */
        const val STYLE_BASE = "http://offline.invalid"
    }
}

fun localStyle(style: String, map: String, fonts: String): String = style
    .replace(Regex("pmtiles://${Regex.escape(Areas.STYLE_BASE)}/map/[^\"]*region\\.pmtiles"), Regex.escapeReplacement("pmtiles://file://$map"))
    .replace("${Areas.STYLE_BASE}/map/fonts", "file://$fonts")
