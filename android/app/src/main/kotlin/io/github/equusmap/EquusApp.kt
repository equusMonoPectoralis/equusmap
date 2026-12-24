package io.github.equusmap

import android.app.Application
import io.github.equusmap.data.AppStore
import io.github.equusmap.navigation.Navigator
import io.github.equusmap.offline.AreaDownload
import io.github.equusmap.offline.Areas
import io.github.equusmap.offline.Backend
import io.github.equusmap.data.SecretBox
import io.github.equusmap.net.ServerClient
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

class EquusApp : Application() {
    lateinit var store: AppStore
        private set
    lateinit var backend: Backend
        private set
    lateinit var download: AreaDownload
        private set
    lateinit var navigator: Navigator
        private set

    override fun onCreate() {
        super.onCreate()
        store = AppStore(this)
        backend = Backend(this, Areas(this))
        backend.onKinds = { kinds -> if (store.data.value.serverKinds != kinds) store.update { it.copy(serverKinds = kinds) } }
        download = AreaDownload(this, backend)
        navigator = Navigator(this, store, backend)
        MapLibre.getInstance(this)
        // Tile addresses would reveal the area being viewed.
        HttpRequestUtil.setLogEnabled(false)
        HttpRequestUtil.setPrintRequestUrlOnFailure(false)
        useSavedServer()
    }

    /** Also without a screen: the car may start the app while the phone stays in a pocket. */
    fun useSavedServer(): ServerClient? {
        val saved = store.data.value
        val base = saved.server?.toHttpUrlOrNull()
        val token = saved.sealedToken?.let(SecretBox::open)
        val client = if (base != null && token != null) ServerClient(base, token) else null
        backend.client = client
        // Nothing may be loaded before a server is configured.
        HttpRequestUtil.setOkHttpClient(client?.http ?: Call.Factory { throw IllegalStateException("No server configured") })
        return client
    }
}
