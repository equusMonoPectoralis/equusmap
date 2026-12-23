package io.github.equusmap.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTest {
    private fun place(name: String, lat: Double = 48.0) = Place(name, "", lat, 2.0)
    private fun fav(id: String, name: String, kind: FavoriteKind = FavoriteKind.OTHER, rev: Long = 0, dirty: Boolean = true) =
        Favorite(id, kind, place(name), "", rev, dirty)
    private fun remote(f: Favorite, rev: Long) = f.toRemote().copy(rev = rev)
    private fun AppData.names() = visibleFavorites.map { it.place.name }.toSet()

    @Test fun `sent favorites become clean`() {
        val a = fav("a", "A")
        val d = AppData(favorites = listOf(a)).merged(listOf(a), SyncAnswer(1, listOf(remote(a, 1))))
        assertEquals(1, d.syncRev)
        assertEquals(a.copy(rev = 1, dirty = false), d.favorites.single())
    }

    @Test fun `an edit made during the sync is kept for the next one`() {
        val a = fav("a", "A")
        val edited = fav("a", "A2")
        val d = AppData(favorites = listOf(edited)).merged(listOf(a), SyncAnswer(1, listOf(remote(a, 1))))
        assertEquals(edited.copy(rev = 1, dirty = true), d.favorites.single())
    }

    @Test fun `a conflict keeps both versions`() {
        val mine = fav("a", "Mine", rev = 1)
        val theirs = remote(fav("a", "Theirs"), 2)
        val d = AppData(favorites = listOf(mine)).merged(listOf(mine), SyncAnswer(2, listOf(theirs), listOf(theirs))) { "new" }
        assertEquals(setOf("Mine", "Theirs"), d.names())
        assertTrue(d.favorites.first { it.id == "new" }.let { it.dirty && it.rev == 0L })
    }

    @Test fun `deleted elsewhere, edited here - the edit survives`() {
        val mine = fav("a", "Mine", rev = 1)
        val gone = RemoteFavorite("a", 2, deleted = true)
        val d = AppData(favorites = listOf(mine)).merged(listOf(mine), SyncAnswer(2, listOf(gone), listOf(gone))) { "new" }
        assertEquals("new", d.favorites.single().id)
    }

    @Test fun `deletions travel both ways`() {
        val here = fav("a", "A", rev = 1).copy(deleted = true)
        assertTrue(AppData(favorites = listOf(here)).merged(listOf(here), SyncAnswer(2, listOf(RemoteFavorite("a", 2, true)))).favorites.isEmpty())
        val clean = fav("b", "B", rev = 1, dirty = false)
        assertTrue(AppData(favorites = listOf(clean)).merged(emptyList(), SyncAnswer(2, listOf(RemoteFavorite("b", 2, true)))).favorites.isEmpty())
    }

    @Test fun `only one home remains and the other is not lost`() {
        val mine = fav("a", "Mine", FavoriteKind.HOME)
        val theirs = fav("b", "Theirs", FavoriteKind.HOME)
        val d = AppData(favorites = listOf(mine)).merged(listOf(mine), SyncAnswer(2, listOf(remote(theirs, 1), remote(mine, 2))))
        assertEquals("a", d.favorites.single { it.kind == FavoriteKind.HOME }.id)
        assertTrue(d.favorites.single { it.id == "b" }.dirty)
    }

    @Test fun `unreadable data from a newer app is skipped`() {
        assertTrue(AppData().merged(emptyList(), SyncAnswer(3, listOf(RemoteFavorite("x", 3)))).favorites.isEmpty())
    }

    @Test fun `a new server receives everything again`() {
        val d = AppData(favorites = listOf(fav("a", "A", rev = 4, dirty = false), fav("b", "B", rev = 5).copy(deleted = true)), syncRev = 5).forNewServer()
        assertEquals(listOf(fav("a", "A")), d.favorites)
        assertEquals(0, d.syncRev)
    }

    @Test fun `export then import`() {
        val home = fav("a", "Home", FavoriteKind.HOME)
        val file = AppData(favorites = listOf(home, fav("b", "Gone", rev = 1).copy(deleted = true))).exportFavorites()
        assertFalse("Gone" in file)
        val empty = AppData().importFavorites(file)!!
        assertEquals(listOf(home.place), empty.visibleFavorites.map { it.place })
        assertEquals("twice adds nothing", empty, empty.importFavorites(file))
        val other = AppData(favorites = listOf(fav("z", "My home", FavoriteKind.HOME))).importFavorites(file)!!
        assertEquals("My home", other.visibleFavorites.single { it.kind == FavoriteKind.HOME }.place.name)
        assertEquals(2, other.visibleFavorites.size)
    }

    @Test fun `bad files are refused`() {
        for (bad in listOf("", "{}", "[1]", """{"format":"x","version":1,"favorites":[]}""",
            """{"format":"equusmap-favorites","version":1,"favorites":[{"id":"a","kind":"HOME","place":{"name":"x","detail":"","lat":99,"lon":0}}]}""",
        )) assertNull(bad, AppData().importFavorites(bad))
    }
}
