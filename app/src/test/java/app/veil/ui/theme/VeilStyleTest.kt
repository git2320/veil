package app.veil.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.veil.core.EinkDevices
import org.junit.Assert.*
import org.junit.Test

class VeilStyleTest {
    @Test fun classicRetainsOriginalColorsAndGeometry() {
        for (dark in listOf(false,true)) {
            val style = resolveStyle(dark,0,false,.3f)
            assertEquals(if (dark) Dark else Light,style.colors)
            assertEquals(12.dp,style.shapes.card); assertEquals(20.dp,style.shapes.control)
            assertFalse(style.chrome.floating); assertFalse(style.motion.reduced)
            assertEquals(1f,style.material.tint)
        }
    }
    @Test fun einkOverridesEveryStyleWithoutChangingSpacing() {
        for (dark in listOf(false,true)) for (variant in 0..1) {
            val style = resolveStyle(dark,variant,true,.3f)
            assertEquals(if (dark) Color.Black else Color.White,style.colors.bg)
            assertEquals(if (dark) Color.White else Color.Black,style.colors.text)
            assertEquals(style.colors.text,style.colors.accent)
            assertEquals(style.colors.bg,style.colors.onAccent)
            assertEquals(1.5.dp,style.shapes.stroke); assertEquals(FontWeight.Medium,style.type.body.fontWeight)
            assertEquals(0,style.motion.duration(200)); assertFalse(style.material.glass); assertFalse(style.chrome.floating)
        }
    }
    @Test fun glassSettingsAreBoundedAndDeviceHintsAreConservative() {
        assertEquals(.3f,resolveStyle(false,1,false,-1f).material.tint)
        assertEquals(1f,resolveStyle(true,1,false,2f).material.tint)
        assertTrue(EinkDevices.matches("ONYX","BOOX","Page"))
        assertTrue(EinkDevices.matches("Hisense","Hisense","Hisense A9"))
        assertFalse(EinkDevices.matches("Hisense","Hisense","ordinary LCD phone"))
        assertFalse(EinkDevices.matches("Google","google","sdk_gphone"))
    }
}
