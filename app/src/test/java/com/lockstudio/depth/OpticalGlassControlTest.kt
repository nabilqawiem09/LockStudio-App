package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

// [BARU] Reversible material selection; legacy optical presets have a safe off state.
class OpticalGlassControlTest {
    @Test fun opticalIsIndependentOfPreset() {
        assertTrue(OpticalGlassControl.active("optical",false))
        assertFalse(OpticalGlassControl.active("solid",true))
        assertTrue(OpticalGlassControl.active("preset",true))
        assertFalse(OpticalGlassControl.active("preset",false))
    }
    @Test fun restoresPreviousMaterial() {
        for(material in listOf("solid","glass","outline","gradient","frosted","diffusion","metallic","ribbon")){
            assertEquals(material,OpticalGlassControl.restored(material,false))
        }
        assertEquals("preset",OpticalGlassControl.restored("preset",false))
    }
    @Test fun offNeverRestoresAnOpticalPreset() {
        assertEquals("solid",OpticalGlassControl.restored("preset",true))
        assertEquals("solid",OpticalGlassControl.restored(null,true))
        assertEquals("preset",OpticalGlassControl.restored(null,false))
        assertEquals("solid",OpticalGlassControl.restored("optical",true))
    }
}
