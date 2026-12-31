package org.dirtome.app

import android.content.pm.PackageManager
import android.os.Environment
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [AccessShadow::class])
class ContainerRecoveryTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun declaresOemPermission() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue("com.android.permission.GET_INSTALLED_APPS" in info.requestedPermissions.orEmpty())
    }

    @Test
    fun serviceDenialKeepsContainerOpenAndReloadFindsGame() {
        AccessShadow.allowed = false
        val root = Environment.getExternalStorageDirectory()
        val browser = Browser(app) { throw SecurityException() }
        for (name in listOf("obb", "data")) {
            val dir = File(root, "Android/$name")
            dir.mkdirs()
            val entry = Entry("file:$dir", name, true)
            assertEquals(Access.Blocked, browser.read(entry).access)
            File(dir, app.packageName).mkdirs()
            val result = browser.read(entry)
            assertEquals(Access.InstalledOnly, result.access)
            assertTrue(result.items.single { it.name == app.packageName }.directory)
        }
    }

    @Test
    fun onlyEnabledSystemPermissionBlocksPackageLookupUntilGranted() {
        val name = APP_LIST_PERMISSION
        val key = "oem_installed_apps_runtime_permission_enable"
        val pm = org.robolectric.Shadows.shadowOf(app.packageManager)
        val shadow = org.robolectric.Shadows.shadowOf(app)
        shadow.denyPermissions(name)
        assertFalse(needsAppListPermission(app))
        val permission = android.content.pm.PermissionInfo().apply {
            this.name = name
            packageName = "org.example.owner"
        }
        val owner = android.content.pm.PackageInfo().apply {
            packageName = permission.packageName
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = permission.packageName
            }
        }
        pm.installPackage(owner)
        pm.addPermissionInfo(permission)
        android.provider.Settings.Secure.putInt(app.contentResolver, key, 1)
        assertFalse(needsAppListPermission(app))
        owner.applicationInfo!!.flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
        pm.installPackage(owner)
        android.provider.Settings.Secure.putInt(app.contentResolver, key, 0)
        assertFalse(needsAppListPermission(app))
        android.provider.Settings.Secure.putInt(app.contentResolver, key, 1)
        assertTrue(needsAppListPermission(app))
        shadow.grantPermissions(name)
        assertFalse(needsAppListPermission(app))
    }

    @Test
    fun miuiSecurityOwnerNeedsAppListPermissionWithoutTafSecureFlag() {
        val name = APP_LIST_PERMISSION
        val pm = org.robolectric.Shadows.shadowOf(app.packageManager)
        val shadow = org.robolectric.Shadows.shadowOf(app)
        shadow.denyPermissions(name)
        val permission = android.content.pm.PermissionInfo().apply {
            this.name = name
            packageName = "com.lbe.security.miui"
        }
        val owner = android.content.pm.PackageInfo().apply {
            packageName = permission.packageName
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = permission.packageName
                flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
            }
        }
        pm.installPackage(owner)
        pm.addPermissionInfo(permission)
        assertTrue(needsAppListPermission(app))
        shadow.grantPermissions(name)
        assertFalse(needsAppListPermission(app))
    }
}
