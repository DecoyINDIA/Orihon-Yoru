package com.orihon.yoru

import android.app.Application
import com.orihon.yoru.data.YoruRepository

class YoruApplication : Application() {
    lateinit var repository: YoruRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = YoruRepository(this)
    }
}
