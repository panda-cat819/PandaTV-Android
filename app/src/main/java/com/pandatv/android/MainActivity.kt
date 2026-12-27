package com.pandatv.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.pandatv.android.data.AppRepository
import com.pandatv.android.data.OfflineDownloadManager
import com.pandatv.android.ui.PandaTVApp

class MainActivity : ComponentActivity() {
    private lateinit var repository: AppRepository
    private lateinit var downloadManager: OfflineDownloadManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        repository = AppRepository(applicationContext)
        downloadManager = OfflineDownloadManager(applicationContext, repository)

        val pandaAccent = Color(0xFF6366F1)
        val darkColors = darkColorScheme(primary = pandaAccent)
        val lightColors = lightColorScheme(primary = pandaAccent)

        setContent {
            MaterialTheme(
                colorScheme = if (isSystemInDarkTheme()) darkColors else lightColors
            ) {
                PandaTVApp(
                    repository = repository,
                    downloadManager = downloadManager
                )
            }
        }
    }
}
