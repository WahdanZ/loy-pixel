package io.github.wahdanz.loypixel

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.wahdanz.loypixel.data.Catalog
import io.github.wahdanz.loypixel.data.LocalLibrary
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.update.Updater

class LoyPixelApp : Application() {
    lateinit var catalog: Catalog
        private set
    lateinit var library: LocalLibrary
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        DisplayController.init(this)
        Updater.init(this, DisplayController.prefs)
        catalog = Catalog(this)
        library = LocalLibrary(this)
        // Leaving the app for a while disconnects gracefully (safety rule 5); coming back reconnects.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = DisplayController.onAppForeground()
            override fun onStop(owner: LifecycleOwner) = DisplayController.onAppBackground()
        })
    }

    companion object {
        lateinit var instance: LoyPixelApp
            private set
    }
}
