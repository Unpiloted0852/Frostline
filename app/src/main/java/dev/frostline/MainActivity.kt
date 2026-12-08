package dev.frostline

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.frostline.ui.FrostlineRoot
import dev.frostline.ui.FrostlineTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as FrostlineApp
        setContent { FrostlineTheme { FrostlineRoot(app) } }
        Updater.checkInBackground(this)
    }
}
