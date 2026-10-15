package com.vsulimov.resonance

import android.app.Application
import com.vsulimov.resonance.core.crash.GlobalCrashHandler
import com.vsulimov.resonance.core.di.AppContainer
import com.vsulimov.resonance.core.di.DefaultAppContainer

/**
 * Base Application class for Resonance.
 * Holds the global [AppContainer] for manual Dependency Injection.
 */
class ResonanceApplication : Application() {

    /**
     * AppContainer instance used by the rest of classes to obtain dependencies.
     */
    lateinit var container: AppContainer
        private set

    /**
     * Called when the application is starting.
     * Initializes the crash handler, dependency container, background preloading, and resumes active downloads.
     */
    override fun onCreate() {
        super.onCreate()
        if (GlobalCrashHandler.isCrashHandlerProcess()) {
            return
        }
        GlobalCrashHandler.init(this)
        val appContainer = DefaultAppContainer(this)
        container = appContainer
        appContainer.preloadAsync()
        appContainer.downloadRepository.resumeActiveDownloadsOnAppStart()
    }
}
