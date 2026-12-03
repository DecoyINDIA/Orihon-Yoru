package com.orihon.yoru

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.orihon.yoru.data.YoruRepository
import com.orihon.yoru.ui.ArtworkCache

class YoruApplication : Application() {
    lateinit var repository: YoruRepository
        private set

    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = ArtworkCache.setUiVisible(true)
            override fun onStop(owner: LifecycleOwner) = ArtworkCache.setUiVisible(false)
        })
        repository = YoruRepository(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ArtworkCache.trimMemory(level)
    }
}
