package io.github.wahdanz.loypixel

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.ui.ClocksScreen
import io.github.wahdanz.loypixel.ui.DiagnosticsScreen
import io.github.wahdanz.loypixel.ui.HomeScreen
import io.github.wahdanz.loypixel.ui.LibraryScreen
import io.github.wahdanz.loypixel.ui.LoyTheme
import io.github.wahdanz.loypixel.ui.OnboardingScreen
import io.github.wahdanz.loypixel.ui.SettingsScreen
import io.github.wahdanz.loypixel.ui.StudioScreen
import io.github.wahdanz.loypixel.update.Updater

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val theme by DisplayController.prefs.theme.collectAsStateWithLifecycle()
            LoyTheme(theme) { Root() }
        }
    }

    override fun onDestroy() {
        // Leaving the app for good: always disconnect gracefully (safety rule 5). A rotation is not "finishing".
        if (isFinishing) DisplayController.disconnectBlocking()
        super.onDestroy()
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("library", "Library", Icons.AutoMirrored.Filled.List),
    Tab("studio", "Studio", Icons.Filled.Create),
    Tab("clocks", "Clocks", Icons.Filled.DateRange),
    Tab("settings", "Settings", Icons.Filled.Settings),
)

@Composable
private fun Root() {
    var onboarded by remember { mutableStateOf(DisplayController.prefs.onboarded) }
    if (!onboarded) {
        OnboardingScreen(onDone = {
            DisplayController.prefs.onboarded = true
            onboarded = true
        })
        return
    }
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        DisplayController.autoConnectLastIfPermitted()
        Updater.maybeAutoCheck() // no-op unless the user turned update checks on
        DisplayController.events.collect { snackbar.showSnackbar(it) }
    }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                for (tab in TABS) {
                    NavigationBarItem(
                        selected = route == tab.route || (tab.route == "settings" && route == "diagnostics"),
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(pad)) {
            composable("home") { HomeScreen(openLibrary = { nav.navigate("library") }) }
            composable("library") { LibraryScreen() }
            composable("studio") { StudioScreen() }
            composable("clocks") { ClocksScreen() }
            composable("settings") { SettingsScreen(openDiagnostics = { nav.navigate("diagnostics") }) }
            composable("diagnostics") { DiagnosticsScreen(onBack = { nav.popBackStack() }) }
        }
    }
}
