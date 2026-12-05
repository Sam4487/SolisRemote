package com.solis.remote

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.solis.remote.ui.DevicesViewModel
import com.solis.remote.ui.MainViewModel
import com.solis.remote.ui.components.SolisIcons
import com.solis.remote.ui.screens.AppsScreen
import com.solis.remote.ui.screens.DevicesScreen
import com.solis.remote.ui.screens.KeyboardScreen
import com.solis.remote.ui.screens.RemoteScreen
import com.solis.remote.ui.screens.SettingsScreen
import com.solis.remote.ui.screens.TouchpadScreen
import com.solis.remote.ui.theme.SolisColors
import com.solis.remote.ui.theme.SolisTheme

enum class Tab(val label: String, val icon: ImageVector) {
    Remote("Remote", SolisIcons.Tv),
    Keyboard("Keyboard", SolisIcons.Keyboard),
    Touchpad("Touchpad", SolisIcons.Touchpad),
    Apps("Apps", SolisIcons.Apps),
    Devices("Devices", SolisIcons.Wifi),
    Settings("Settings", SolisIcons.Tune),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        super.onCreate(savedInstanceState)
        val container = (application as SolisApp).container
        setContent {
            SolisTheme {
                val main: MainViewModel = viewModel(factory = viewModelFactory { initializer { MainViewModel(container) } })
                val devices: DevicesViewModel = viewModel(factory = viewModelFactory { initializer { DevicesViewModel(container) } })
                val settings by main.settings.collectAsStateWithLifecycle()
                LaunchedEffect(settings.keepScreenOn) {
                    if (settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                SolisRoot(main, devices, container)
            }
        }
    }
}

@Composable
private fun SolisRoot(main: MainViewModel, devices: DevicesViewModel, container: AppContainer) {
    val firstSettings by container.settings.settings.collectAsStateWithLifecycle()
    var tab by rememberSaveable {
        // Open on Devices until a box has been paired.
        mutableStateOf(if (firstSettings.selectedDeviceId == null) Tab.Devices else Tab.Remote)
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        main.messages.collect {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(it)
        }
    }
    Scaffold(
        containerColor = SolisColors.Black,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = SolisColors.Surface, tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label, maxLines = 1) },
                        alwaysShowLabel = false,
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = SolisColors.Teal,
                            selectedTextColor = SolisColors.Teal,
                            indicatorColor = SolisColors.TealDeep,
                            unselectedIconColor = SolisColors.TextDim,
                            unselectedTextColor = SolisColors.TextDim,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Crossfade(targetState = tab, animationSpec = tween(160), label = "tab") { current ->
                when (current) {
                    Tab.Remote -> RemoteScreen(main, onNavigate = { tab = it })
                    Tab.Keyboard -> KeyboardScreen(main)
                    Tab.Touchpad -> TouchpadScreen(main)
                    Tab.Apps -> AppsScreen(main)
                    Tab.Devices -> DevicesScreen(devices, main)
                    Tab.Settings -> SettingsScreen(main, container)
                }
            }
        }
    }
}
