package com.smmehrab.murmur.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.smmehrab.murmur.ui.entries.EntriesScreen
import com.smmehrab.murmur.ui.entry.EntryScreen
import com.smmehrab.murmur.ui.home.HomeScreen

private object Routes {
    const val HOME = "home"
    const val ENTRIES = "entries"
    const val ENTRY = "entry/{id}"
    fun entry(id: Long) = "entry/$id"
}

private const val FADE_MS = 150

@Composable
fun MurmurNavHost() {
    val nav = rememberNavController()
    // Plain cross-fade between pages: no scaling or sliding.
    NavHost(
        navController = nav,
        startDestination = Routes.HOME,
        enterTransition = { fadeIn(tween(FADE_MS)) },
        exitTransition = { fadeOut(tween(FADE_MS)) },
        popEnterTransition = { fadeIn(tween(FADE_MS)) },
        popExitTransition = { fadeOut(tween(FADE_MS)) },
    ) {
        composable(Routes.HOME) {
            HomeScreen(onOpenEntries = { nav.navigate(Routes.ENTRIES) })
        }
        composable(Routes.ENTRIES) {
            EntriesScreen(onOpenEntry = { nav.navigate(Routes.entry(it)) })
        }
        composable(Routes.ENTRY, arguments = listOf(navArgument("id") { type = NavType.LongType })) {
            EntryScreen(
                entryId = it.arguments!!.getLong("id"),
                onDeleted = { nav.popBackStack() },
            )
        }
    }
}
