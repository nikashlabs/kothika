package com.smmehrab.murmur

import android.app.Application
import com.smmehrab.murmur.data.Entry
import com.smmehrab.murmur.data.MurmurDatabase
import com.smmehrab.murmur.recording.Recovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class MurmurApp : Application() {
    val database: MurmurDatabase by lazy { MurmurDatabase.create(this) }

    /** For work that must finish even if the screen that started it goes away (e.g. deletes). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // A fresh process means no recording is running, so anything unfinished was cut off.
        appScope.launch { Recovery.run(filesDir, database.entryDao()) }
    }

    /** Removes the recording's audio file and its database row. */
    fun deleteEntry(entry: Entry) {
        appScope.launch {
            File(filesDir, entry.audioPath).delete()
            database.entryDao().delete(entry.id)
        }
    }
}
