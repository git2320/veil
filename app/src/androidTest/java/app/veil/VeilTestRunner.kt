package app.veil

import android.content.SharedPreferences
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner

/** Keep normal UI regressions offline; update tests supply their own local transport. */
class VeilTestRunner : AndroidJUnitRunner() {
    private lateinit var preferences: SharedPreferences
    private var previous: Boolean? = null
    override fun onStart() {
        preferences = targetContext.getSharedPreferences("veil",0)
        previous = if (preferences.contains("auto_update_check")) preferences.getBoolean("auto_update_check",true) else null
        preferences.edit().putBoolean("auto_update_check",false).commit()
        super.onStart()
    }
    override fun finish(resultCode: Int,results: Bundle?) {
        if (::preferences.isInitialized) preferences.edit().apply {
            previous?.let { putBoolean("auto_update_check",it) } ?: remove("auto_update_check")
        }.commit()
        super.finish(resultCode,results)
    }
}
