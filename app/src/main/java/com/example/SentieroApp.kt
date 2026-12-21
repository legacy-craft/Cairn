package com.example

import android.app.Application
import com.example.data.PreferencesStore
import com.example.data.SentieroDatabase
import com.example.maps.LocalTileEngine

class SentieroApp : Application() {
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
