package com.maxrave.common

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * Single source of truth for Android TV detection across all Android modules.
 */
fun Context.isTvDevice(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}
