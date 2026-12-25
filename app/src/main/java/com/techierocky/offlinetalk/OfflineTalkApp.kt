package com.techierocky.offlinetalk

import android.app.Application
import com.techierocky.offlinetalk.data.repository.WalkieTalkieRepository

class OfflineTalkApp : Application() {
    lateinit var repository: WalkieTalkieRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = WalkieTalkieRepository(applicationContext)
    }
}
