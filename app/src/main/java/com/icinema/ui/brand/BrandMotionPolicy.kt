package com.icinema.ui.brand

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

internal fun shouldAnimateBrandLaunch(animatorsEnabled: Boolean, isColdLaunch: Boolean): Boolean =
    animatorsEnabled && isColdLaunch

internal class BrandLaunchGate {
    private var consumed = false

    @Synchronized
    fun consume(restored: Boolean): Boolean {
        val shouldShow = !consumed && !restored
        consumed = true
        return shouldShow
    }
}

@SuppressLint("AnimatorDurationScale")
internal fun areSystemAnimationsEnabled(context: Context): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        // Android 7 can suppress animations in Battery Saver without changing the stored scale.
        val powerSaveMode = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        !powerSaveMode &&
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}.getOrDefault(true)
