package io.github.equusmap

import android.app.Application
import io.github.equusmap.data.AppStore
import io.github.equusmap.navigation.Navigator
import io.github.equusmap.offline.AreaDownload
import io.github.equusmap.offline.Areas
import io.github.equusmap.offline.Backend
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
        download = AreaDownload(this, backend)
        navigator = Navigator(this, store, backend)
        MapLibre.getInstance(this)
        // Tile addresses would reveal the area being viewed.
        HttpRequestUtil.setLogEnabled(false)
        HttpRequestUtil.setPrintRequestUrlOnFailure(false)
        // Nothing may be loaded before a server is configured.
        HttpRequestUtil.setOkHttpClient { throw IllegalStateException("No server configured") }
    }
}
