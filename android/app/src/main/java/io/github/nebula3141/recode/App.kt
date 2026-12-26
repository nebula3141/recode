package io.github.nebula3141.recode

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.channels(this)
        Repo.init(this)
        UpdateJob.sync(this)
    }
}
