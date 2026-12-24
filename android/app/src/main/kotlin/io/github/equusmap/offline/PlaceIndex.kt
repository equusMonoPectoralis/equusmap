package io.github.equusmap.offline

import android.database.sqlite.SQLiteDatabase
import io.github.equusmap.data.Place
import io.github.equusmap.net.Point
import io.github.equusmap.net.point
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.text.Normalizer
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln

/** One line of the server's place list, described in server/internal/offline/places.go. */
data class PlaceLine(
    val kind: String, val name: String, val detail: String, val also: String, val rank: Int,
    val lat: Int, val lon: Int, val numbers: String,
) {
    val point get() = Point(lat / SCALE, lon / SCALE)

    /** House numbers with their position. */
    fun houses(): Sequence<Pair<String, Point>> = numbers.splitToSequence(';').mapNotNull { text ->
        val (number, at) = text.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        val (dLat, dLon) = at.split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
        number to Point((lat + dLat) / SCALE, (lon + dLon) / SCALE)
    }

    fun place() = Place(name, detail, point.lat, point.lon)

    fun house(number: String, at: Point) = Place("$number $name", detail, at.lat, at.lon)

    companion object {
        const val SCALE = 1e5

        fun parse(line: String): PlaceLine {
            val f = line.split('\t')
            if (f.size != 8) throw IOException("Unreadable place list")
            return try {
                PlaceLine(f[0], f[1], f[2], f[3], f[4].toInt(), f[5].toInt(), f[6].toInt(), f[7])
            } catch (e: NumberFormatException) { throw IOException("Unreadable place list", e) }
        }
    }
}

/** Lower case, no accents, words separated by one space. */
fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).lowercase()
    .replace(MARKS, "").replace("œ", "oe").replace("æ", "ae").replace("ß", "ss").replace(NOT_WORDS, " ").trim()

private val MARKS = Regex("\\p{M}+")
private val NOT_WORDS = Regex("[^\\p{L}\\p{N}]+")

/** What was typed: words, and a house number when there is one. */
data class Query(val words: List<String>, val number: String?, val street: List<String>) {
    companion object {
        private val NUMBER = Regex("\\d{1,4}[a-z]?")
        private val SUFFIX = setOf("bis", "ter", "quater")

        fun of(text: String): Query {
            val words = plain(text).split(' ').filter { it.isNotEmpty() }.take(12)
            val at = words.indexOfFirst { NUMBER.matches(it) }
            if (at < 0 || words.size < 2) return Query(words, null, words)
            val suffix = words.getOrNull(at + 1)?.takeIf { it in SUFFIX }
            val rest = words.filterIndexed { i, _ -> i != at && !(suffix != null && i == at + 1) }
            return Query(words, listOfNotNull(words[at], suffix).joinToString(" "), rest)
        }
    }
}

/** The better the name and the closer the place, the higher the score. */
fun score(line: PlaceLine, words: List<String>, near: Point?): Double {
    val typed = words.joinToString(" ")
    val names = (listOf(line.name) + line.also.split(';')).map(::plain).filter { it.isNotEmpty() }
    val match = when {
        names.any { it == typed } -> 40.0
        names.any { it.startsWith(typed) } -> 20.0
        // "rue de rivoli paris": the name first, then the town.
        names.any { typed.startsWith("$it ") } -> 25.0
        else -> 0.0
    }
    val kind = when (line.kind) { "t" -> 10.0; "s" -> 5.0; else -> 0.0 }
    val far = near?.let { 8 * ln(1 + kilometers(it, line.point)) } ?: 0.0
    return match + kind + line.rank - far
}

private fun kilometers(a: Point, b: Point) =
    hypot((a.lat - b.lat) * 111.32, (a.lon - b.lon) * 111.32 * cos(Math.toRadians(a.lat)))

/** Address search without network, on a file built once on this phone. */
class PlaceIndex(file: File) : Closeable {
    private val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)

    override fun close() = db.close()

    fun search(text: String, near: Point?, limit: Int = 10): List<Place> {
        val query = Query.of(text)
        val houses = if (query.number == null || query.street.isEmpty()) emptyList() else
            ranked(query.street, near, streets = true).mapNotNull { street ->
                street.houses().find { plain(it.first).replace(" ", "") == query.number.replace(" ", "") }?.let { (n, at) -> street.house(n, at) }
            }
        // Without that house on the list, the street is still a good answer.
        val others = ranked(query.words, near) + if (houses.isEmpty() && query.number != null) ranked(query.street, near, streets = true) else emptyList()
        return (houses + others.map { it.place() }).distinctBy { it.name to it.detail }.take(limit)
    }

    private fun ranked(words: List<String>, near: Point?, streets: Boolean = false): List<PlaceLine> {
        if (words.isEmpty()) return emptyList()
        val lat = ((near?.lat ?: 0.0) * PlaceLine.SCALE).toInt()
        val lon = ((near?.lon ?: 0.0) * PlaceLine.SCALE).toInt()
        val distance = if (near == null) "0" else "min(60, (abs(p.lat - $lat) + abs(p.lon - $lon)) / 1000)"
        return read(
            "SELECT p.* FROM names JOIN places p ON p.id = names.docid WHERE names MATCH ? ${if (streets) "AND p.kind = 's'" else ""} " +
                "ORDER BY p.rank - $distance DESC LIMIT 300",
            words.joinToString(" ") { "$it*" },
        ).sortedByDescending { score(it, words, near) }.take(20)
    }

    /** The nearest known address, or null when there is none within [MAX_METERS]. */
    fun nearest(at: Point): Place? {
        val lat = (at.lat * PlaceLine.SCALE).toInt()
        val lon = (at.lon * PlaceLine.SCALE).toInt()
        return read("SELECT * FROM places WHERE lat BETWEEN ${lat - NEARBY} AND ${lat + NEARBY} AND lon BETWEEN ${lon - NEARBY * 2} AND ${lon + NEARBY * 2} AND kind = 's'")
            .flatMap { street -> street.houses().map { (n, p) -> street.house(n, p) }.toList() + street.place() }
            .map { it to kilometers(at, it.point) * 1000 }
            .filter { it.second <= MAX_METERS }.minByOrNull { it.second }?.first
    }

    /** The nearest places of one kind, or null when the list was made before it told the kinds. */
    fun nearby(kind: String, at: Point, limit: Int = 20): List<Place>? {
        if (read("SELECT * FROM places WHERE kind NOT IN ('t', 's', 'p') LIMIT 1").isEmpty()) return null
        val lat = (at.lat * PlaceLine.SCALE).toInt()
        val lon = (at.lon * PlaceLine.SCALE).toInt()
        var found = emptyList<PlaceLine>()
        for (reach in WIDER) {
            found = read("SELECT * FROM places WHERE lat BETWEEN ${lat - reach} AND ${lat + reach} AND lon BETWEEN ${lon - reach * 2} AND ${lon + reach * 2} AND kind = ?", kind)
            if (found.size >= limit) break
        }
        return found.sortedBy { kilometers(at, it.point) }.take(limit).map { it.place() }
    }

    private fun read(sql: String, vararg arguments: String): List<PlaceLine> = db.rawQuery(sql, arguments).use { c ->
        List(c.count) {
            c.moveToPosition(it)
            PlaceLine(c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5), c.getInt(6), c.getInt(7), c.getString(8))
        }
    }

    companion object {
        private const val NEARBY = 1_000 // about 1 km
        private val WIDER = listOf(2_000, 10_000, 50_000) // about 2, 11 and 55 km
        private const val MAX_METERS = 150.0

        /** Reads the place list and builds the index. [onLine] is called for each place. */
        fun build(lines: BufferedReader, dest: File, onLine: () -> Unit) {
            SQLiteDatabase.deleteDatabase(dest)
            SQLiteDatabase.openOrCreateDatabase(dest, null).use { db ->
                db.rawQuery("PRAGMA journal_mode = OFF", null).use { it.moveToFirst() }
                db.execSQL("CREATE TABLE places (id INTEGER PRIMARY KEY, kind TEXT, name TEXT, detail TEXT, also TEXT, rank INTEGER, lat INTEGER, lon INTEGER, numbers TEXT)")
                db.beginTransaction()
                try {
                    db.compileStatement("INSERT INTO places VALUES (NULL, ?, ?, ?, ?, ?, ?, ?, ?)").use { insert ->
                        lines.forEachLine {
                            val p = PlaceLine.parse(it)
                            insert.bindString(1, p.kind); insert.bindString(2, p.name); insert.bindString(3, p.detail); insert.bindString(4, p.also)
                            insert.bindLong(5, p.rank.toLong()); insert.bindLong(6, p.lat.toLong()); insert.bindLong(7, p.lon.toLong()); insert.bindString(8, p.numbers)
                            insert.executeInsert()
                            onLine()
                        }
                    }
                    db.execSQL("CREATE INDEX places_lat ON places (lat)")
                    db.execSQL("CREATE VIRTUAL TABLE names USING fts4 (content=\"places\", name, detail, also, tokenize=unicode61 \"remove_diacritics=1\", prefix=\"2,3\")")
                    db.execSQL("INSERT INTO names (names) VALUES ('rebuild')")
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
        }
    }
}
