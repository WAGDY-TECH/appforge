package com.appforge.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.appforge.domain.SettingsRepository
import com.appforge.ui.builds.BuildsScreen
import com.appforge.ui.chat.ChatScreen
import com.appforge.ui.projects.ProjectsScreen
import com.appforge.ui.projects.TemplatesScreen
import com.appforge.ui.settings.SettingsScreen
import com.appforge.ui.theme.AppForgeTheme
import com.appforge.ui.workspace.WorkspaceScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class MainViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val themeMode: StateFlow<String> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "system")
    val language: StateFlow<String> = settings.language
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "ar")
}

private data class TopTab(val route: String, val label: String)

private val TABS = listOf(
    TopTab("projects", "مشاريعي"),
    TopTab("templates", "القوالب"),
    TopTab("builds", "بناءاتي"),
    TopTab("settings", "الإعدادات"),
)

@Composable
fun AppRoot(vm: MainViewModel = hiltViewModel()) {
    val themeMode by vm.themeMode.collectAsState()
    val language by vm.language.collectAsState()
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val showTabs = TABS.any { it.route == route }

    AppForgeTheme(themeMode) {
        CompositionLocalProvider(
            LocalLayoutDirection provides
                if (language == "en") LayoutDirection.Ltr else LayoutDirection.Rtl
        ) {
            Scaffold(
                bottomBar = {
                    if (showTabs) {
                        NavigationBar {
                            TABS.forEach { tab ->
                                NavigationBarItem(
                                    selected = route == tab.route,
                                    onClick = {
                                        nav.navigate(tab.route) {
                                            popUpTo("projects") { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = { Text(tab.label.take(1)) },
                                    label = { Text(tab.label) },
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                NavHost(
                    navController = nav,
                    startDestination = "projects",
                    modifier = Modifier.padding(padding),
                ) {
                    composable("projects") {
                        ProjectsScreen(
                            onOpenProject = { nav.navigate("workspace/$it") },
                            onNewFromChat = { nav.navigate("chat") },
                            onOpenTemplates = { nav.navigate("templates") },
                        )
                    }
                    composable("templates") {
                        TemplatesScreen(onCreated = { nav.navigate("workspace/$it") })
                    }
                    composable("chat") {
                        ChatScreen(
                            onCreated = { nav.navigate("workspace/$it") },
                            onOpenTemplates = { nav.navigate("templates") },
                        )
                    }
                    composable("builds") { BuildsScreen() }
                    composable("settings") { SettingsScreen() }
                    composable(
                        "workspace/{projectId}",
                        arguments = listOf(navArgument("projectId") {
                            type = NavType.LongType
                        }),
                    ) {
                        WorkspaceScreen(onBack = { nav.popBackStack() })
                    }
                }
            }
        }
    }
}
