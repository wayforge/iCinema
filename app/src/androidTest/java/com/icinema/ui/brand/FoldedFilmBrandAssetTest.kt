package com.icinema.ui.brand

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.ContextThemeWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icinema.R
import com.icinema.pages.home.HomeActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FoldedFilmBrandAssetTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun launcherAndSplashBrandDrawablesInflateWithValidBounds() {
        val ids = listOf(
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_launcher_background,
            R.drawable.ic_launcher_monochrome,
            R.drawable.icinema_splash_logo
        )

        ids.forEach { id ->
            val drawable = context.getDrawable(id)!!
            assertTrue("drawable $id should have positive intrinsic width", drawable.intrinsicWidth > 0)
            assertTrue("drawable $id should have positive intrinsic height", drawable.intrinsicHeight > 0)
        }

        val launcher = context.getDrawable(R.mipmap.ic_launcher)!!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertTrue("launcher should use Android adaptive icon", launcher is AdaptiveIconDrawable)
            val adaptive = launcher as AdaptiveIconDrawable
            assertTrue(adaptive.foreground.intrinsicWidth > 0)
            assertTrue(adaptive.background.intrinsicHeight > 0)
        }
        assertTrue("launcher round icon should also resolve", context.getDrawable(R.mipmap.ic_launcher_round) != null)
        assertEquals(
            "application manifest should use the adaptive brand icon",
            R.mipmap.ic_launcher,
            context.packageManager.getApplicationInfo(context.packageName, 0).icon
        )
    }

    @Test
    fun lightBrandMatchesHomePalette() {
        assertBrandPalette(
            nightMode = Configuration.UI_MODE_NIGHT_NO,
            primary = 0xFF006B57.toInt(),
            fold = 0xFF0D4F3E.toInt(),
            background = 0xFFF7F8F5.toInt()
        )
    }

    @Test
    fun darkBrandMatchesHomePalette() {
        assertBrandPalette(
            nightMode = Configuration.UI_MODE_NIGHT_YES,
            primary = 0xFF82D5C3.toInt(),
            fold = 0xFF359582.toInt(),
            background = 0xFF101715.toInt()
        )
    }

    @Test
    fun followingSystemThemeDoesNotRequireLocationPermission() {
        val requested = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        ).requestedPermissions.orEmpty()
        assertFalse(Manifest.permission.ACCESS_COARSE_LOCATION in requested)
        assertFalse(Manifest.permission.ACCESS_FINE_LOCATION in requested)
        assertFalse(Manifest.permission.ACCESS_BACKGROUND_LOCATION in requested)
    }

    private fun assertBrandPalette(nightMode: Int, primary: Int, fold: Int, background: Int) {
        val configuration = Configuration().apply { uiMode = nightMode }
        val home = context.packageManager.getActivityInfo(ComponentName(context, HomeActivity::class.java), 0)
        val themed = ContextThemeWrapper(context.createConfigurationContext(configuration), home.themeResource)

        val launcher = themed.getDrawable(R.mipmap.ic_launcher)!!
        assertColors(launcher, primary, fold, background)
        val monochrome = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkNotNull((launcher as AdaptiveIconDrawable).monochrome)
        } else {
            themed.getDrawable(R.drawable.ic_launcher_monochrome)!!
        }
        assertColors(monochrome, Color.WHITE)

        val legacyWindow = themed.getDrawable(R.drawable.window_background)!!
        assertColors(legacyWindow, primary, fold, background)

        val lightBars = nightMode == Configuration.UI_MODE_NIGHT_NO
        val barStyle = themed.obtainStyledAttributes(intArrayOf(android.R.attr.windowLightStatusBar))
        try {
            assertEquals(lightBars, barStyle.getBoolean(0, !lightBars))
        } finally {
            barStyle.recycle()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            assertPlatformSplash(themed, primary, fold, background)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun assertPlatformSplash(themed: Context, primary: Int, fold: Int, background: Int) {
        val splash = themed.obtainStyledAttributes(
            intArrayOf(android.R.attr.windowSplashScreenBackground, android.R.attr.windowSplashScreenAnimatedIcon)
        )
        try {
            assertEquals(background, splash.getColor(0, Color.TRANSPARENT))
            assertColors(splash.getDrawable(1)!!, primary, fold)
        } finally {
            splash.recycle()
        }
    }

    private fun assertColors(drawable: Drawable, vararg expected: Int) {
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, bitmap.width, bitmap.height)
        drawable.draw(Canvas(bitmap))
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        bitmap.recycle()
        expected.forEach { color ->
            assertTrue("Expected ${Integer.toHexString(color)} in ${drawable.javaClass.simpleName}", color in pixels)
        }
    }
}
