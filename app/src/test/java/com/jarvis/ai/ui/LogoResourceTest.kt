package com.jarvis.ai.ui

import com.jarvis.ai.R
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Brand-resource sanity: both persona logos and the icon/splash assets
 * exist as distinct resources (referencing them here also compile-checks
 * every integration point that uses R.drawable.ic_*_logo).
 */
class LogoResourceTest {

    @Test
    fun `persona logos are distinct non-zero resources`() {
        assertTrue(R.drawable.ic_jarvis_logo != 0)
        assertTrue(R.drawable.ic_maya_logo != 0)
        assertNotEquals(R.drawable.ic_jarvis_logo, R.drawable.ic_maya_logo)
    }

    @Test
    fun `holographic avatar art exists for both personas`() {
        assertTrue(R.drawable.avatar_jarvis_hologram != 0)
        assertTrue(R.drawable.avatar_maya_hologram != 0)
        assertNotEquals(R.drawable.avatar_jarvis_hologram, R.drawable.avatar_maya_hologram)
    }

    @Test
    fun `icon and splash assets exist`() {
        assertTrue(R.drawable.ic_jarvis_logo_foreground != 0)
        assertTrue(R.drawable.ic_jarvis_logo_mono != 0)
        assertTrue(R.drawable.ic_launcher_background != 0)
        assertTrue(R.drawable.splash_background != 0)
        assertTrue(R.mipmap.ic_launcher != 0)
    }
}
