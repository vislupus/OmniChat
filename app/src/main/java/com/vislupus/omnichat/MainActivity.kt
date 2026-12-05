package com.vislupus.omnichat

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.ui.navigation.OmniNavHost
import com.vislupus.omnichat.ui.theme.OmniChatTheme
import com.vislupus.omnichat.ui.theme.isDarkTheme
import com.vislupus.omnichat.util.LocaleHelper

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settingsRepo = container.settings
        setContent {
            val settings by settingsRepo.settings.collectAsStateWithLifecycle()
            val dark = isDarkTheme(settings)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
            }
            OmniChatTheme(settings) {
                OmniNavHost()
            }
        }
    }

    private companion object {
        val LIGHT_SCRIM = Color.argb(0x00, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = Color.argb(0x00, 0x1B, 0x1B, 0x1B)
    }
}
