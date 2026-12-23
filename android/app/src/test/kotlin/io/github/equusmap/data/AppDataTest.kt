package io.github.equusmap.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDataTest {
    private fun place(n: Int) = Place("p$n", "", n.toDouble(), 0.0)

    @Test fun `recents are unique, limited and optional`() {
        var data = AppData()
        repeat(30) { data = data.withRecent(place(it)) }
        assertEquals(AppData.MAX_RECENTS, data.recents.size)
        data = data.withRecent(place(15))
        assertEquals("p15", data.recents.first().name)
        assertEquals(1, data.recents.count { it.name == "p15" })
        assertTrue(AppData(keepRecents = false).withRecent(place(1)).recents.isEmpty())
    }

    @Test fun `a new home replaces the old one and keeps its identity`() {
        val data = AppData(favorites = listOf(Favorite("a", FavoriteKind.HOME, place(1), rev = 4, dirty = false)))
            .withFavorite(Favorite("b", FavoriteKind.HOME, place(2)))
        assertEquals(listOf(Favorite("a", FavoriteKind.HOME, place(2), rev = 4, dirty = true)), data.favorites)
    }

    @Test fun `deleting keeps a marker only when the server knows the favorite`() {
        val data = AppData(favorites = listOf(Favorite("a", FavoriteKind.OTHER, place(1), rev = 2), Favorite("b", FavoriteKind.OTHER, place(2))))
            .withoutFavorite("a").withoutFavorite("b")
        assertEquals(listOf("a"), data.favorites.map { it.id })
        assertTrue(data.visibleFavorites.isEmpty())
    }

    @Test fun `private features start disabled`() {
        with(AppData()) { assertTrue(!syncFavorites && !keepHistory && !sendHistory) }
    }
}
