package app.veil

import android.app.Application
import android.content.res.Configuration
import app.veil.core.AppLanguage

class VeilApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLanguage.initialize(this)
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.refresh(this,newConfig)
    }
    /** Created on first use from the main process only (Gecko child processes never touch it). */
    val state: AppState by lazy { AppState(this) }
}
