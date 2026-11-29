package app.veil.browser

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.os.Build
import android.view.View
import org.mozilla.geckoview.GeckoView

/** Promote once per view: replacing an attached texture with a SurfaceView loses its paint. */
class VeilGeckoView(context: Context) : GeckoView(context) {
    private var usingTexture = false
    private var highContrast = false
    fun setInkDisplay(contrast: Boolean,twoColors: Boolean) {
        if ((contrast || twoColors) && !usingTexture) {
            usingTexture = true
            setViewBackend(BACKEND_TEXTURE_VIEW)
        }
        if (contrast == highContrast) return
        highContrast = contrast
        val filter = if (contrast) ColorMatrixColorFilter(ColorMatrix().apply {
            setSaturation(0f)
            postConcat(ColorMatrix(floatArrayOf(
                1.2f,0f,0f,0f,-25.5f,
                0f,1.2f,0f,0f,-25.5f,
                0f,0f,1.2f,0f,-25.5f,
                0f,0f,0f,1f,0f,
            )))
        }) else null
        if (Build.VERSION.SDK_INT >= 31) setRenderEffect(filter?.let(RenderEffect::createColorFilterEffect))
        else setLayerType(if (contrast) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE,filter?.let { Paint().apply { colorFilter = it } })
    }
}
