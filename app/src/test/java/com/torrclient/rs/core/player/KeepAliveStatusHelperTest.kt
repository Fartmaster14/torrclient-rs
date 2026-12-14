package com.torrclient.rs.core.player

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveStatusHelperTest {

    private val pkg = ServerIpcContract.PACKAGE_NAME
    private val cls = ServerIpcContract.ACCESSIBILITY_SERVICE_CLASS

    @Test
    fun `isAccessibilityEnabled matches full class name short class name and colon-separated lists`() {
        assertTrue(
            KeepAliveStatusHelper.isAccessibilityEnabled(
                "$pkg/$cls",
                pkg,
                cls,
            ),
        )
        assertTrue(
            KeepAliveStatusHelper.isAccessibilityEnabled(
                "$pkg/.KeepAliveAccessibilityService",
                pkg,
                cls,
            ),
        )
        assertTrue(
            KeepAliveStatusHelper.isAccessibilityEnabled(
                "com.other.app/.SomeService:$pkg/.KeepAliveAccessibilityService:com.third/com.third.Svc",
                pkg,
                cls,
            ),
        )
        assertTrue(
            KeepAliveStatusHelper.isAccessibilityEnabled(
                "com.other.app/.SomeService : $pkg/$cls",
                pkg,
                cls,
            ),
        )
    }

    @Test
    fun `isAccessibilityEnabled rejects partial unrelated packages and null or blank input`() {
        assertFalse(KeepAliveStatusHelper.isAccessibilityEnabled(null, pkg, cls))
        assertFalse(KeepAliveStatusHelper.isAccessibilityEnabled("", pkg, cls))
        assertFalse(KeepAliveStatusHelper.isAccessibilityEnabled("   ", pkg, cls))
        assertFalse(
            KeepAliveStatusHelper.isAccessibilityEnabled(
                "$pkg.evil/$cls",
                pkg,
                cls,
            ),
        )
        assertFalse(
            KeepAliveStatusHelper.isAccessibilityEnabled(
                "$pkg/com.torrclient.rs.server.OtherService",
                pkg,
                cls,
            ),
        )
        assertFalse(
            KeepAliveStatusHelper.isAccessibilityEnabled(
                "$pkg/.KeepAliveAccessibilityServiceExtra",
                pkg,
                cls,
            ),
        )
    }

    @Test
    fun `batteryExemptionActionOrder includes trampoline only when not exempt and keeps fallback chain`() {
        val notExempt = batteryExemptionActionOrder(alreadyExempt = false)
        assertEquals(
            listOf(
                ServerIpcContract.ACTION_REQUEST_BATTERY_EXEMPTION,
                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Settings.ACTION_SETTINGS,
            ),
            notExempt,
        )

        val exempt = batteryExemptionActionOrder(alreadyExempt = true)
        assertEquals(
            listOf(
                Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Settings.ACTION_SETTINGS,
            ),
            exempt,
        )
    }

    @Test
    fun `isStubActivityName detects Android TV EmptyStubActivity and StubActivity while passing real settings`() {
        assertTrue(isStubActivityName("com.android.tv.settings.EmptyStubActivity"))
        assertTrue(isStubActivityName("com.vendor.tv.SomeStubActivity"))
        assertTrue(isStubActivityName("com.android.tv.settings.stubactivity"))
        assertFalse(isStubActivityName("com.android.tv.settings.device.apps.AppManagementActivity"))
        assertFalse(isStubActivityName("com.android.settings.Settings\$AppDrawOverlaySettingsActivity"))
        assertFalse(isStubActivityName(null))
        assertFalse(isStubActivityName("   "))
    }
}
