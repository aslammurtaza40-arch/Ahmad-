package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.ChatScreen
import com.example.ui.MainViewModel
import com.example.ui.ModelSetupScreen
import com.example.ui.SettingsScreen
import com.example.ui.theme.SAiAssistantTheme

private const val ROUTE_SETUP = "setup"
private const val ROUTE_CHAT = "chat"
private const val ROUTE_SETTINGS = "settings"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = viewModel()
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            SAiAssistantTheme(darkTheme = settings.darkTheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SAiAssistantApp(viewModel = viewModel)
                }
            }
        }
    }
}

@Composable
private fun SAiAssistantApp(viewModel: MainViewModel) {
    val setupRequired by viewModel.isInitialSetupRequired.collectAsStateWithLifecycle()
    val navController = rememberNavController()

    when (val required = setupRequired) {
        null -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        else -> {
            val startDestination = if (required) ROUTE_SETUP else ROUTE_CHAT

            LaunchedEffect(required) {
                if (required && navController.currentDestination?.route != ROUTE_SETUP) {
                    navController.navigate(ROUTE_SETUP) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            }

            NavHost(
                navController = navController,
                startDestination = startDestination
            ) {
                composable(ROUTE_SETUP) {
                    ModelSetupScreen(
                        viewModel = viewModel,
                        onContinueToChat = {
                            navController.navigate(ROUTE_CHAT) {
                                popUpTo(ROUTE_SETUP) { inclusive = true }
                            }
                        }
                    )
                }
                composable(ROUTE_CHAT) {
                    ChatScreen(
                        viewModel = viewModel,
                        onOpenSettings = {
                            navController.navigate(ROUTE_SETTINGS)
                        },
                        onOpenModelSetup = {
                            navController.navigate(ROUTE_SETUP)
                        }
                    )
                }
                composable(ROUTE_SETTINGS) {
                    SettingsScreen(
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() },
                        onOpenModelSetup = {
                            navController.navigate(ROUTE_SETUP)
                        }
                    )
                }
            }
        }
    }
}
