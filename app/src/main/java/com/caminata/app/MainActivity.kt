package com.caminata.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.caminata.data.local.preferences.AppPreferences
import com.caminata.data.local.preferences.CaminataPreferences
import com.caminata.domain.model.ThemeMode
import com.caminata.ui.ar.ArCameraScreen
import com.caminata.ui.audio.AudioCoachScreen
import com.caminata.ui.explore.ExploreScreen
import com.caminata.ui.history.HistoryScreen
import com.caminata.ui.profile.ProfileScreen
import com.caminata.ui.session.SessionScreen
import com.caminata.ui.theme.CaminataTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

private enum class AppTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    SESSION("session", "Caminar", Icons.AutoMirrored.Filled.DirectionsWalk),
    EXPLORE("explore", "Explorar", Icons.Default.Explore),
    AUDIO("audio", "Audio", Icons.Default.GraphicEq),
    HISTORY("history", "Historial", Icons.Default.History),
    PROFILE("profile", "Perfil", Icons.Default.Person)
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var preferences: CaminataPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by preferences.preferencesFlow.collectAsStateWithLifecycle(
                initialValue = AppPreferences()
            )
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (prefs.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(darkTheme) {
                val barStyle = if (darkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                onDispose {}
            }
            CaminataTheme(darkTheme = darkTheme) {
                CaminataAppScaffold()
            }
        }
    }
}

@Composable
private fun CaminataAppScaffold() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val isFullScreenAr = currentDestination?.route == "ar"

    Scaffold(
        bottomBar = {
            if (!isFullScreenAr) {
                NavigationBar {
                    AppTab.entries.forEach { tab ->
                        val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AppTab.SESSION.route,
            modifier = if (isFullScreenAr) Modifier else Modifier.padding(innerPadding)
        ) {
            composable(AppTab.SESSION.route) {
                SessionScreen(onOpenAr = { navController.navigate("ar") })
            }
            composable(AppTab.EXPLORE.route) {
                ExploreScreen(
                    onOpenAr = { navController.navigate("ar") },
                    onFollowRoute = {
                        navController.navigate(AppTab.SESSION.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
            composable(AppTab.AUDIO.route) { AudioCoachScreen() }
            composable(AppTab.HISTORY.route) { HistoryScreen() }
            composable(AppTab.PROFILE.route) { ProfileScreen() }
            composable("ar") {
                ArCameraScreen(onClose = { navController.popBackStack() })
            }
        }
    }
}
