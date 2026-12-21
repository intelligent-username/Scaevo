package com.scaevo.blocking

import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.scaevo.data.settings.UserSettingsRepository
import com.scaevo.ui.theme.AppTheme
import java.util.Date

class BlockedActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = getSharedPreferences(UserSettingsRepository.PREFS_NAME, MODE_PRIVATE)
            .getBoolean(UserSettingsRepository.KEY_DARK_MODE, true)
        setContent {
            AppTheme(dark) {
                BackHandler { home() }
                BlockNotice(intent, dark, ::home)
            }
        }
    }

    private fun home() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        finish()
    }
}

@Composable
private fun BlockNotice(intent: Intent, dark: Boolean, home: () -> Unit) {
    val context = LocalContext.current
    val until = intent.getLongExtra("until", 0L)
    val accent = if (dark) Color(0xFF8DBAFF) else Color(0xFF245DB7)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically)
        ) {
            Text(intent.getStringExtra("label").orEmpty(), style = MaterialTheme.typography.displaySmall)
            Text(intent.getStringExtra("reason").orEmpty(), style = MaterialTheme.typography.titleLarge)
            if (until > 0) {
                val date = Date(until)
                val day = DateFormat.getMediumDateFormat(context).format(date)
                val time = DateFormat.getTimeFormat(context).format(date)
                Text("Rule ends $day · $time", color = accent, fontFamily = FontFamily.Monospace)
            }
            Button(onClick = home, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent,
                    contentColor = if (dark) Color(0xFF12161C) else Color.White)) {
                Text("Go home")
            }
        }
    }
}
