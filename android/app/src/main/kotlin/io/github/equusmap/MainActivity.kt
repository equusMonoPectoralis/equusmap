package io.github.equusmap

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.equusmap.ui.AppScreen
import io.github.equusmap.ui.theme.AppTheme
import io.github.equusmap.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openLink(intent)
        setContent {
            val data by model.data.collectAsStateWithLifecycle()
            val dark = isDark(data.theme)
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            AppTheme(dark) { AppScreen(model, dark) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    override fun onStart() { super.onStart(); model.startLocation(); model.backend.use(this, true) }

    override fun onStop() { super.onStop(); model.stopLocation(); model.backend.use(this, false) }

    private fun openLink(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW) intent.data?.let(model::open)
    }
}
