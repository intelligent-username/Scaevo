package com.scaevo

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.isSystemInDarkTheme
import com.scaevo.data.settings.isDark
import androidx.compose.material3.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scaevo.ui.nav.AppNavGraph
import com.scaevo.ui.theme.AppTheme
import com.scaevo.data.settings.UserSettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var userSettingsRepository: UserSettingsRepository
    override fun onResume() {
        super.onResume()
        com.scaevo.worker.WidgetRefreshWorker.refresh(this)
    }
    override fun onStop() {
        super.onStop()
        com.scaevo.worker.WidgetRefreshWorker.refresh(this)
    }
    private val shortcut = mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shortcut.value = intent.getStringExtra("shortcut")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shortcut.value = intent.getStringExtra("shortcut")
        setContent {
            val appearance = userSettingsRepository.appearance.collectAsStateWithLifecycle().value
            val darkTheme = appearance.mode.isDark(isSystemInDarkTheme())

            AppTheme(darkTheme = darkTheme, appearance = appearance) {
                Surface {
                    AppNavGraph(shortcut.value) {
                        intent.removeExtra("shortcut")
                        shortcut.value = null
                    }
                }
            }
        }
    }
}
