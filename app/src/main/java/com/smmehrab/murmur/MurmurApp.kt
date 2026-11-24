package com.smmehrab.murmur

import android.app.Application
import com.smmehrab.murmur.data.MurmurDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MurmurApp : Application() {
    val database: MurmurDatabase by lazy { MurmurDatabase.create(this) }

    /** For work that must finish even if the screen that started it goes away (e.g. deletes). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
