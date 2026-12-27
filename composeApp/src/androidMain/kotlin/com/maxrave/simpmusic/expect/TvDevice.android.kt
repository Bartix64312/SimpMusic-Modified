package com.maxrave.simpmusic.expect

import android.content.Context
import com.maxrave.common.isTvDevice as isContextTvDevice
import org.koin.mp.KoinPlatform.getKoin

actual fun isTvDevice(): Boolean {
    val context: Context = getKoin().get()
    return context.isContextTvDevice()
}
