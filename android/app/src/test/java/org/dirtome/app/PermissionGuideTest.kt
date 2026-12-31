package org.dirtome.app

import android.provider.Settings as SystemSettings
import androidx.activity.compose.setContent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", shadows = [AccessShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PermissionGuideTest {
    @Test
    fun systemIntentsTargetAppPackage() {
        val pkg = "org.dirtome.app"
        val allFiles = allFilesAccessIntent(pkg)
        assertEquals(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, allFiles.action)
        assertEquals("package:$pkg", allFiles.data.toString())

        val details = appDetailsIntent(pkg)
        assertEquals(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
        assertEquals("package:$pkg", details.data.toString())
    }

    @Test
    fun welcomePageShowsPermissionGuideWhenNotGranted() {
        AccessShadow.allowed = false
        try {
            withApp(setup = {}) {
                assertNotNull(find(text(R.string.perm_guide_welcome_title)))
                assertNotNull(find(text(R.string.perm_guide_needed_badge)))
                click(text(R.string.perm_guide_open_guide))
                val dialog = ShadowDialog.getLatestDialog()
                assertNotNull(dialog)
                assertTrue(dialog.isShowing)
            }
        } finally {
            AccessShadow.allowed = false
        }
    }

    @Test
    fun welcomePageShowsGrantedBadgeWhenAllowed() {
        AccessShadow.allowed = true
        try {
            withApp(setup = {}) {
                assertNotNull(find(text(R.string.perm_guide_welcome_title)))
                assertNotNull(find(text(R.string.perm_guide_granted_badge)))
                assertNull(find(text(R.string.perm_guide_open_guide)))
            }
        } finally {
            AccessShadow.allowed = false
        }
    }

    @Test
    fun guideStepsTriggerActionsAndShowRetryAcrossLocales() {
        for (lang in listOf("zh-TW", "zh-CN", "en")) {
            withApp(lang) {
                var allClicked = false
                var infoClicked = false
                activity.setContent {
                    DirTomeTheme(false) {
                        PermissionGuideSteps(
                            retryAfterReturn = true,
                            onOpenAllFiles = { allClicked = true },
                            onOpenAppInfo = { infoClicked = true },
                        )
                    }
                }
                idle()
                assertNotNull(find(text(R.string.perm_guide_not_yet)))
                click(text(R.string.perm_guide_open_all))
                click(text(R.string.perm_guide_open_app_info))
                assertTrue(allClicked)
                assertTrue(infoClicked)
            }
        }
    }

    @Test
    fun refreshAccessClearsRetryWhenGranted() {
        val nav = UiNav()
        AccessShadow.allowed = false
        try {
            nav.permissionRetry = true
            nav.refreshAccess()
            assertFalse(nav.allFiles)
            assertTrue(nav.permissionRetry)

            AccessShadow.allowed = true
            nav.refreshAccess()
            assertTrue(nav.allFiles)
            assertFalse(nav.permissionRetry)
        } finally {
            AccessShadow.allowed = false
        }
    }
}
