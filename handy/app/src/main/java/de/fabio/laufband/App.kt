package de.fabio.laufband

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Hg6.init(this)
    }
}
