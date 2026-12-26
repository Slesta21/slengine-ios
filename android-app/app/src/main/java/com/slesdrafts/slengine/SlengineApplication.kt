package com.slesdrafts.slengine

import android.app.Application
import com.slesdrafts.slengine.engine.SlengineSessionStore

class SlengineApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SlengineSessionStore.init(this)
        com.slesdrafts.slengine.update.AppUpdater.init(this)
        com.slesdrafts.slengine.relay.MirrorRelay.restore(this)
    }
}
