package com.nikashlabs.kothika

import android.app.Application
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.data.KothikaDatabase
import com.nikashlabs.kothika.recording.Finalizer
import com.nikashlabs.kothika.recording.Recovery
import com.nikashlabs.kothika.storage.KothikaStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class KothikaApp : Application() {
    val database: KothikaDatabase by lazy { KothikaDatabase.create(this) }

    /** For work that must finish even if the screen that started it goes away (e.g. deletes). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Startup clean-up; the recording service waits for it before looking for a draft. */
    lateinit var recovery: Job
        private set

    override fun onCreate() {
        super.onCreate()
        // A fresh process means no recording is running, so anything unfinished was cut off.
        recovery = appScope.launch { Recovery.run(this@KothikaApp, database.entryDao()) }
    }

    /** Held while renaming or writing files in Documents/Kothika, so names stay paired. */
    val fileNames = Mutex()

    /** Changes an entry's title and renames its file in Documents/Kothika to match. */
    fun renameEntry(entry: Entry, title: String) {
        appScope.launch {
            fileNames.withLock {
                val dao = database.entryDao()
                dao.rename(entry.id, title, System.currentTimeMillis())
                val current = dao.get(entry.id) ?: return@withLock
                Finalizer.syncFileName(this@KothikaApp, dao, current)
            }
        }
    }

    /** Removes the recording's audio file and its database row. */
    fun deleteEntry(entry: Entry) {
        appScope.launch {
            KothikaStorage.delete(this@KothikaApp, entry.audioPath)
            entry.transcriptPath?.let { KothikaStorage.delete(this@KothikaApp, it) }
            database.entryDao().deleteSections(entry.id)
            database.entryDao().delete(entry.id)
        }
    }
}
