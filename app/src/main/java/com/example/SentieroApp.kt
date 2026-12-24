package com.example

import android.app.Application
import com.example.data.PreferencesStore
import com.example.data.SentieroDatabase
import com.example.maps.LocalTileEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class SentieroApp : Application() {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: SentieroDatabase
        private set
    lateinit var preferencesStore: PreferencesStore
        private set
    lateinit var tileEngine: LocalTileEngine
        private set

    override fun onCreate() {
        super.onCreate()
        database = SentieroDatabase.getInstance(this)
        preferencesStore = PreferencesStore(this)
        tileEngine = LocalTileEngine(this, database.tileCacheDao())
    }
}
