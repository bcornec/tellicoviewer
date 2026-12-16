package org.hyper_linux.tellicoviewer

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import dagger.hilt.android.AndroidEntryPoint
import org.hyper_linux.tellicoviewer.ui.TellicoViewerNavHost
import org.hyper_linux.tellicoviewer.ui.theme.TellicoViewerTheme
import org.hyper_linux.tellicoviewer.ui.screens.list.CollectionListViewModel

/**
 * MainActivity: the application's single Activity (Single Activity Architecture).
 *
 * Modern Android architecture favours a single Activity with multiple
 * Compose "screens" (navigated destinations), similar to a web
 * SPA (Single Page App) where the router swaps views without page reloads.
 *
 * @AndroidEntryPoint: marks this class for Hilt injection.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    // Shared ViewModel at the activity level to handle file-open intents.
    private val collectionViewModel: CollectionListViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Edge-to-edge display (full screen, insets handled).
        enableEdgeToEdge()

        // Handle a .tc file open intent at startup.
        handleIntent(intent)

        setContent {
            TellicoViewerTheme {
                // NavHost: navigation router between Compose screens.
                TellicoViewerNavHost()
            }
        }
    }

    /**
     * Handles incoming intents when the app is already running.
     * Example: the user opens a .tc file from the file manager
     * while TellicoViewer is already open.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /**
     * Extracts the file URI from the intent and forwards it to the ViewModel.
     * The ViewModel will trigger parsing and database import.
     */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                collectionViewModel.importFromUri(uri)
            }
        }
    }
}
