package com.huddle.app.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.huddle.app.di.AppContainer
import com.huddle.app.ui.attendance.AttendanceScreen
import com.huddle.app.ui.chat.ChatScreen
import com.huddle.app.ui.chat.ChatViewModel
import com.huddle.app.ui.files.FilesScreen
import com.huddle.app.ui.files.FilesViewModel
import com.huddle.app.ui.home.HomeScreen
import com.huddle.app.ui.home.HomeViewModel
import com.huddle.app.ui.join.JoinScreen
import com.huddle.app.ui.join.JoinViewModel
import com.huddle.app.ui.room.CreateRoomScreen
import com.huddle.app.ui.room.CreateRoomViewModel
import com.huddle.app.ui.room.HostRoomViewModel
import com.huddle.app.ui.room.RoomReadyScreen
import com.huddle.app.ui.room.WaitingRoomScreen
import com.huddle.app.ui.settings.SettingsScreen
import com.huddle.app.ui.settings.SettingsViewModel
import com.huddle.app.ui.setup.GuideScreen
import com.huddle.app.ui.splash.SplashScreen

private object Routes {
    const val SPLASH = "splash"
    const val HOME = "home"
    const val CREATE = "create"
    const val JOIN = "join"
    const val SETTINGS = "settings"
    const val GUIDE = "guide"
    const val READY = "ready"
    const val WAITING = "waiting"
    const val CHAT = "chat"
    const val ATTENDANCE = "attendance"
    const val FILES = "files"
    const val ROOM_ID = "roomId"

    fun pattern(base: String) = "$base/{$ROOM_ID}"
    val arguments = listOf(navArgument(ROOM_ID) { type = NavType.StringType })
}

private val NavBackStackEntry.roomId: String get() = arguments?.getString(Routes.ROOM_ID).orEmpty()

@Composable
fun HuddleNavigation(container: AppContainer, nav: NavHostController = rememberNavController()) {
    val back: () -> Unit = { nav.popBackStack() }

    /** Opens a room screen once, however fast the button is tapped. */
    fun open(base: String, roomId: String) = nav.navigate("$base/$roomId") { launchSingleTop = true }

    /** Opens it straight above Home, so Back never returns to a finished form. */
    fun openFromHome(base: String, roomId: String) = nav.navigate("$base/$roomId") {
        popUpTo(Routes.HOME)
        launchSingleTop = true
    }

    NavHost(nav, startDestination = Routes.SPLASH) {
        composable(Routes.SPLASH) {
            SplashScreen {
                nav.navigate(Routes.HOME) {
                    popUpTo(Routes.SPLASH) { inclusive = true }
                }
            }
        }
        composable(Routes.HOME) {
            HomeScreen(
                viewModel { HomeViewModel(container) },
                onCreate = { nav.navigate(Routes.CREATE) { launchSingleTop = true } },
                onJoin = { nav.navigate(Routes.JOIN) { launchSingleTop = true } },
                onOpenRoom = { open(Routes.CHAT, it) },
                onSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onGuide = { nav.navigate(Routes.GUIDE) { launchSingleTop = true } },
            )
        }
        composable(Routes.CREATE) {
            CreateRoomScreen(viewModel { CreateRoomViewModel(container) }, back) { openFromHome(Routes.READY, it) }
        }
        composable(Routes.JOIN) {
            JoinScreen(viewModel { JoinViewModel(container) }, back) { openFromHome(Routes.CHAT, it) }
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(viewModel { SettingsViewModel(container) }, back)
        }
        composable(Routes.GUIDE) { GuideScreen(back) }
        composable(Routes.pattern(Routes.READY), Routes.arguments) { entry ->
            val roomId = entry.roomId
            RoomReadyScreen(viewModel { HostRoomViewModel(container, roomId) }, back) { open(Routes.WAITING, roomId) }
        }
        composable(Routes.pattern(Routes.WAITING), Routes.arguments) { entry ->
            val roomId = entry.roomId
            WaitingRoomScreen(
                viewModel { HostRoomViewModel(container, roomId) },
                back,
                onShowCode = { open(Routes.READY, roomId) },
                onOpenChat = { openFromHome(Routes.CHAT, roomId) },
            )
        }
        composable(Routes.pattern(Routes.CHAT), Routes.arguments) { entry ->
            val roomId = entry.roomId
            ChatScreen(
                viewModel { ChatViewModel(container, roomId) },
                container.files,
                onBack = back,
                onWaitingRoom = { open(Routes.WAITING, roomId) },
                onAttendance = { open(Routes.ATTENDANCE, roomId) },
                onFiles = { open(Routes.FILES, roomId) },
                onShowCode = { open(Routes.READY, roomId) },
            )
        }
        composable(Routes.pattern(Routes.ATTENDANCE), Routes.arguments) { entry ->
            val roomId = entry.roomId
            AttendanceScreen(viewModel { HostRoomViewModel(container, roomId) }, back)
        }
        composable(Routes.pattern(Routes.FILES), Routes.arguments) { entry ->
            val roomId = entry.roomId
            FilesScreen(viewModel { FilesViewModel(container, roomId) }, container.files, back)
        }
    }
}
