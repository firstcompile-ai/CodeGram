package com.codegram.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ColdStartSplashThemeTest {

    private fun readProjectFile(relPath: String): String {
        return listOf(File(relPath), File("app/$relPath"))
            .first { it.exists() }
            .readText()
    }

    @Test
    fun configuresSeamlessBrandedSplashWithoutBlackGapOrDuplicateIcon() {
        val gradle = readProjectFile("build.gradle.kts")
        assertTrue(gradle.contains("androidx.core:core-splashscreen:"))

        val manifest = readProjectFile("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:theme=\"@style/Theme.CodeGram.Splash\""))

        val bgSplash = readProjectFile("src/main/res/drawable/bg_splash_screen.xml")
        assertTrue(bgSplash.contains("codegram_oled_black"))
        assertTrue(bgSplash.contains("codegram_glow_mid"))
        assertTrue(bgSplash.contains("codegram_glow_bottom"))
        assertFalse("bg_splash_screen must not duplicate ic_codegram_mark", bgSplash.contains("ic_codegram_mark"))

        val themes = readProjectFile("src/main/res/values/themes.xml")
        assertTrue(themes.contains("parent=\"Theme.SplashScreen\""))
        assertTrue(themes.contains("windowSplashScreenBackground"))
        assertTrue(themes.contains("windowSplashScreenAnimatedIcon"))
        assertTrue(themes.contains("@drawable/ic_splash_transparent"))
        assertTrue(themes.contains("@android:color/transparent"))
        assertTrue(themes.contains("postSplashScreenTheme"))
        assertTrue(themes.contains("@drawable/bg_splash_screen"))

        val themesV31 = readProjectFile("src/main/res/values-v31/themes.xml")
        assertTrue(themesV31.contains("android:windowSplashScreenBackground"))
        assertTrue(themesV31.contains("android:windowSplashScreenAnimatedIcon"))
        assertTrue(themesV31.contains("@drawable/ic_splash_transparent"))
        assertTrue(themesV31.contains("@android:color/transparent"))

        val mainActivity = readProjectFile("src/main/java/com/codegram/android/MainActivity.kt")
        val installIdx = mainActivity.indexOf("installSplashScreen()")
        val superIdx = mainActivity.indexOf("super.onCreate(savedInstanceState)")
        assertTrue("installSplashScreen() must be called before super.onCreate()", installIdx in 1 until superIdx)
        assertFalse(
            "Must not hold blank OS splash via setKeepOnScreenCondition",
            mainActivity.contains("setKeepOnScreenCondition")
        )
        assertTrue(mainActivity.contains("setOnExitAnimationListener"))

        val overlayStart = mainActivity.indexOf("visible = showSplashOverlay")
        assertTrue("Branded splash overlay must exist", overlayStart > 0)
        val overlayEnd = mainActivity.indexOf("private fun RenderSettingsScreen", overlayStart)
            .takeIf { it > overlayStart } ?: mainActivity.length
        val overlayBlock = mainActivity.substring(overlayStart, overlayEnd)
        assertTrue(overlayBlock.contains("fadeOut"))
        assertTrue(overlayBlock.contains("0xFF000000"))
        assertTrue(overlayBlock.contains("0xFF0A163D"))
        assertTrue(overlayBlock.contains("0xFF0D1D52"))
        assertTrue(overlayBlock.contains("ic_codegram_mark"))
        assertTrue(overlayBlock.contains("\"CodeGram\""))
        assertFalse("Splash must not render CircularProgressIndicator dot", overlayBlock.contains("CircularProgressIndicator"))
    }
}
