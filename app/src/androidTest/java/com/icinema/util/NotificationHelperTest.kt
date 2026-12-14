package com.icinema.util

import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationHelperTest {
    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    fun deniedPermissionDoesNotCreateOrPostNotification() {
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                PackageManager.PERMISSION_DENIED

            override fun checkSelfPermission(permission: String): Int = PackageManager.PERMISSION_DENIED

            override fun getSystemService(name: String): Any? =
                throw AssertionError("Denied notification must not access a system service")
        }
        NotificationHelper.notifyUpdate(context, "测试", "不应发送通知")
    }
}
