package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.example.feature.common.LoopCastViewModel
import com.example.feature.downloader.DownloaderViewModel
import com.example.feature.navigation.LoopCastAppScaffold
import com.example.ui.theme.LoopCastTheme

class MainActivity : ComponentActivity() {

    private val viewModel: LoopCastViewModel by viewModels {
        LoopCastViewModel.factory(application)
    }

    private val downloaderViewModel: DownloaderViewModel by viewModels {
        DownloaderViewModel.factory(application)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        setContent {
            LoopCastTheme {
                LoopCastAppScaffold(
                    viewModel = viewModel,
                    downloaderViewModel = downloaderViewModel
                )
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
