package app.veil

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import app.veil.core.AppLanguage

/** Existing UI regressions use an explicit locale rather than the emulator's system language. */
object TestLanguage {
    fun startActivity(instrument: Instrumentation, intent: Intent): Activity {
        instrument.runOnMainSync { AppLanguage.select(instrument.targetContext,"zh-Hans") }
        return instrument.startActivitySync(intent)
    }
}
