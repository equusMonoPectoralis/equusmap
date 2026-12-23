package io.github.equusmap.data

import io.github.equusmap.net.AppJson
import io.github.equusmap.net.Problem
import io.github.equusmap.net.ServerClient
import io.github.equusmap.net.ServerException
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** A favorite as the server stores it. The server never reads [data]. */
@Serializable
data class RemoteFavorite(val id: String, val rev: Long, val deleted: Boolean = false, val data: JsonObject = JsonObject(emptyMap()))

@Serializable
data class SyncRequest(val since: Long, val changes: List<RemoteFavorite>)

@Serializable
data class SyncAnswer(val rev: Long, val changes: List<RemoteFavorite> = emptyList(), val conflicts: List<RemoteFavorite> = emptyList())

@Serializable
private data class FavoriteData(val kind: FavoriteKind, val place: Place, val category: String = "")

fun Favorite.toRemote() = RemoteFavorite(
    id, rev, deleted,
    if (deleted) JsonObject(emptyMap()) else AppJson.encodeToJsonElement(FavoriteData(kind, place, category)).jsonObject,
)

/** Null when a newer app wrote something this one cannot read. */
private fun RemoteFavorite.toLocal(): Favorite? = try {
    val d = AppJson.decodeFromJsonElement<FavoriteData>(data)
    Favorite(id, d.kind, d.place, d.category, rev, dirty = false)
} catch (_: SerializationException) {
    null
}

private fun Favorite.sameContent(other: Favorite) = kind == other.kind && place == other.place && category == other.category && deleted == other.deleted

/**
 * Applies the server's answer to what the phone holds now. [sent] is what the
 * phone held when it asked: anything edited since then stays, to be sent next.
 * When two phones changed the same favorite, both versions are kept.
 */
fun AppData.merged(sent: List<Favorite>, answer: SyncAnswer, newId: () -> String = { UUID.randomUUID().toString() }): AppData {
    val sentById = sent.associateBy { it.id }
    val conflicts = answer.conflicts.map { it.id }.toSet()
    val byId = LinkedHashMap(favorites.associateBy { it.id })
    for (remote in (answer.changes + answer.conflicts).distinctBy { it.id }) {
        val mine = byId[remote.id]
        val editedSince = mine != null && mine.dirty && sentById[remote.id]?.sameContent(mine) != true
        if (mine != null && editedSince && remote.id !in conflicts) {
            byId[remote.id] = mine.copy(rev = remote.rev)
            continue
        }
        if (mine != null && remote.id in conflicts && !mine.deleted) {
            val kind = if (mine.kind == FavoriteKind.FRIEND) mine.kind else FavoriteKind.OTHER
            newId().let { byId[it] = mine.copy(id = it, kind = kind, rev = 0, dirty = true) }
        }
        if (remote.deleted) byId.remove(remote.id) else remote.toLocal()?.let { byId[remote.id] = it }
    }
    return copy(favorites = byId.values.toList().withSingle(FavoriteKind.HOME).withSingle(FavoriteKind.WORK), syncRev = answer.rev)
}

/** Two phones may each have set a home before meeting: the latest known by the server wins, the other stays as a place. */
private fun List<Favorite>.withSingle(kind: FavoriteKind): List<Favorite> {
    val all = filter { it.kind == kind && !it.deleted }
    if (all.size < 2) return this
    val winner = all.maxWith(compareBy<Favorite> { it.rev }.thenBy { it.id })
    return map { if (it.kind == kind && !it.deleted && it.id != winner.id) it.copy(kind = FavoriteKind.OTHER, dirty = true) else it }
}

/** Another server, or the same one after an erase: everything has to be sent again. */
fun AppData.forNewServer() = copy(
    favorites = favorites.filterNot { it.deleted }.map { it.copy(rev = 0, dirty = true) }, syncRev = 0,
    trips = trips.map { it.copy(sent = false) },
)

/** Sends and receives only what the user turned on. */
class Sync(private val store: AppStore) {
    private val one = Mutex()

    suspend fun run(client: ServerClient) = one.withLock {
        if (store.data.value.syncFavorites) favorites(client)
        if (store.data.value.sendHistory) trips(client)
    }

    private suspend fun favorites(client: ServerClient) {
        val before = store.data.value
        val sent = before.favorites.filter { it.dirty }
        val request = SyncRequest(before.syncRev, sent.map { it.toRemote() })
        val answer = try {
            AppJson.decodeFromString<SyncAnswer>(client.post("api/v1/favorites/sync", AppJson.encodeToString(SyncRequest.serializer(), request)))
        } catch (e: SerializationException) {
            throw ServerException(Problem.SERVER, e)
        }
        store.update { it.merged(sent, answer) }
    }

    private suspend fun trips(client: ServerClient) {
        for (trip in store.data.value.trips.filter { !it.sent }) {
            client.sendTrip(trip)
            store.update { d -> d.copy(trips = d.trips.map { if (it.id == trip.id) it.copy(sent = true) else it }) }
        }
    }
}
