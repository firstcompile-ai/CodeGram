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
    fun configuresNativeSplashScreenAndRemovesComposeDotIndicator() {
        val gradle = readProjectFile("build.gradle.kts")
        assertTrue(gradle.contains("androidx.core:core-splashscreen:"))

        val manifest = readProjectFile("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:theme=\"@style/Theme.CodeGram.Splash\""))

        val themes = readProjectFile("src/main/res/values/themes.xml")
        assertTrue(themes.contains("parent=\"Theme.SplashScreen\""))
        assertTrue(themes.contains("windowSplashScreenBackground"))
        assertTrue(themes.contains("windowSplashScreenAnimatedIcon"))
        assertTrue(themes.contains("postSplashScreenTheme"))
        assertTrue(themes.contains("@drawable/bg_splash_screen"))

        val themesV31 = readProjectFile("src/main/res/values-v31/themes.xml")
        assertTrue(themesV31.contains("android:windowSplashScreenBackground"))
        assertTrue(themesV31.contains("android:windowSplashScreenAnimatedIcon"))

        val mainActivity = readProjectFile("src/main/java/com/codegram/android/MainActivity.kt")
        val installIdx = mainActivity.indexOf("installSplashScreen()")
        val superIdx = mainActivity.indexOf("super.onCreate(savedInstanceState)")
        assertTrue("installSplashScreen() must be called before super.onCreate()", installIdx in 1 until superIdx)
        assertTrue(mainActivity.contains("setKeepOnScreenCondition { viewModel.uiState.value.isBootstrapping }"))
        assertTrue(mainActivity.contains("setOnExitAnimationListener"))

        val bootStart = mainActivity.indexOf("if (state.isBootstrapping)")
        val bootBlock = mainActivity.substring(bootStart, bootStart + 350)
        assertFalse("Duplicate Compose splash logo must be removed", bootBlock.contains("ic_codegram_mark"))
        assertFalse("Compose splash must not render CircularProgressIndicator dot", bootBlock.contains("CircularProgressIndicator"))
        assertTrue(bootBlock.contains("AmbientGlowBackground"))
    }
}
