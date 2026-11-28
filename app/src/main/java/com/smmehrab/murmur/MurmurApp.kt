package com.smmehrab.murmur

import android.app.Application
import com.smmehrab.murmur.data.Entry
import com.smmehrab.murmur.data.MurmurDatabase
import com.smmehrab.murmur.recording.Finalizer
import com.smmehrab.murmur.recording.Recovery
import com.smmehrab.murmur.storage.MurmurStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MurmurApp : Application() {
    val database: MurmurDatabase by lazy { MurmurDatabase.create(this) }

    /** For work that must finish even if the screen that started it goes away (e.g. deletes). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Startup clean-up; the recording service waits for it before looking for a draft. */
    lateinit var recovery: Job
        private set

    override fun onCreate() {
        super.onCreate()
        // A fresh process means no recording is running, so anything unfinished was cut off.
        recovery = appScope.launch { Recovery.run(this@MurmurApp, database.entryDao()) }
    }

    /** Held while renaming or writing files in Documents/Murmur, so names stay paired. */
    val fileNames = Mutex()

    /** Changes a murmur's title and renames its file in Documents/Murmur to match. */
    fun renameEntry(entry: Entry, title: String) {
        appScope.launch {
            fileNames.withLock {
                val dao = database.entryDao()
                dao.rename(entry.id, title, System.currentTimeMillis())
                val current = dao.get(entry.id) ?: return@withLock
                Finalizer.syncFileName(this@MurmurApp, dao, current)
            }
        }
    }

    /** Removes the recording's audio file and its database row. */
    fun deleteEntry(entry: Entry) {
        appScope.launch {
            MurmurStorage.delete(this@MurmurApp, entry.audioPath)
            entry.transcriptPath?.let { MurmurStorage.delete(this@MurmurApp, it) }
            database.entryDao().deleteSections(entry.id)
            database.entryDao().delete(entry.id)
        }
    }
}
