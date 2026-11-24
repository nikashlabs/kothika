package com.smmehrab.murmur.ui

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.smmehrab.murmur.ui.entries.EntriesScreen
import com.smmehrab.murmur.ui.home.HomeScreen

private object Routes {
    const val HOME = "home"
    const val ENTRIES = "entries"
}

@Composable
fun MurmurNavHost() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(onOpenEntries = { nav.navigate(Routes.ENTRIES) })
        }
        composable(Routes.ENTRIES) {
            EntriesScreen(onBack = { nav.popBackStack() })
        }
    }
}
