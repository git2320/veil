package app.veil.browser

import android.content.Context
import org.mozilla.geckoview.GeckoView

/** Promote once per view: replacing an attached texture with a SurfaceView loses its paint. */
class VeilGeckoView(context: Context) : GeckoView(context) {
    private var usingTexture = false
    fun setTwoColors(enabled: Boolean) {
        if (!enabled || usingTexture) return
        usingTexture = true
        setViewBackend(BACKEND_TEXTURE_VIEW)
    }
}
