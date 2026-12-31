package org.dirtome.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuidedTourTest {
    private fun ComposeProbe.nav() = ViewModelProvider(activity)[UiNav::class.java]

    private fun ComposeProbe.card(): SemanticsNode? =
        nodes().firstOrNull {
            it.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite &&
                SemanticsActions.OnClick in it.config
        }

    @Test
    fun standardModeNeverStartsTheTour() =
        withApp(setup = {}) {
            click(text(R.string.friendly_guide_start))
            assertNull(nav().tourStep)
            assertNull(card())
        }

    @Test
    fun friendlyModeStartsOnHomeAndAnyTapAdvancesOnce() =
        withApp(setup = {}) {
            click(text(R.string.friendly_mode_friendly))
            assertNull("模式選擇頁本身不導覽", nav().tourStep)
            click(text(R.string.friendly_guide_start))
            val points = listOf(5f to 1200f, 700f to 640f, 360f to 100f, 40f to 700f, 360f to 1270f)
            HomeTourSteps.indices.forEach { step ->
                assertEquals(step, nav().tourStep)
                assertNotNull(card())
                tap(points[step].first, points[step].second)
            }
            assertNull(nav().tourStep)
            assertNull(card())
            assertEquals("點擊不會穿透到首頁", Screen.Home, nav().screen)
            assertFalse(nav().assistant)
            assertFalse(UiPrefs(activity).tourPending)
        }

    @Test
    fun cardStaysOnScreenAndDoesNotCoverTheFramedFeature() =
        withApp(
            setup = {
                it.onboarding = false
                it.friendly = true
            }
        ) {
            fun bounds(id: Int) = requireNotNull(find(text(id))).boundsInRoot
            val categories =
                listOf(R.string.browse_categories, R.string.browse_category_installers)
                    .map(::bounds)
            val targets =
                listOf(
                    bounds(R.string.browse_search_home),
                    bounds(R.string.browse_browse_phone),
                    Rect(categories[0].topLeft, categories[1].bottomRight),
                    bounds(R.string.nav_menu),
                )
            val steps = listOf(0, 1, 2, 4)
            nav().startTour()
            idle()
            HomeTourSteps.indices.forEach { step ->
                val card = requireNotNull(card()).boundsInRoot
                assertTrue("$step $card", card.top >= 0 && card.bottom <= 1280 && card.right <= 720)
                val target = steps.indexOf(step).takeIf { it >= 0 }?.let(targets::get)
                if (target != null) assertFalse("$step $card $target", card.overlaps(target))
                nav().advanceTour()
                idle()
            }
        }

    @Test
    fun screenReaderHearsOnlyTheTourAndCanAdvanceOrSkip() =
        withApp(
            setup = {
                it.onboarding = false
                it.friendly = true
            }
        ) {
            nav().startTour()
            idle()
            assertNull(find(text(R.string.browse_search_home)))
            val action = requireNotNull(card()).config[SemanticsActions.OnClick]
            assertEquals(text(R.string.friendly_tour_next), action.label)
            action.action!!.invoke()
            idle()
            assertEquals(1, nav().tourStep)
            click(text(R.string.friendly_guide_skip))
            assertNull(nav().tourStep)
            assertNotNull(find(text(R.string.browse_search_home)))
        }

    @Test
    fun stepsEndAfterTheLastOne() {
        assertFalse(shouldStartTourAfterWelcome(false))
        assertTrue(shouldStartTourAfterWelcome(true))
        assertEquals(1, nextTourStep(0, 2))
        assertNull(nextTourStep(1, 2))
        assertNull(nextTourStep(null, 2))
    }

    @Test
    fun geometryIsRelativeToTheOverlayAndKeptInside() {
        val size = IntSize(100, 200)
        assertEquals(
            Rect(5f, 15f, 35f, 45f),
            tourHole(Rect(20f, 30f, 40f, 50f), Offset(10f, 10f), size, 5f),
        )
        assertEquals(
            Rect(0f, 0f, 15f, 15f),
            tourHole(Rect(0f, 0f, 10f, 10f), Offset.Zero, size, 5f),
        )
        assertNull(tourHole(null, Offset.Zero, size, 5f))
        assertNull(tourHole(Rect.Zero, Offset.Zero, size, 5f))
        assertNull(tourHole(Rect(0f, 300f, 10f, 310f), Offset.Zero, size, 5f))
        assertEquals(60, tourCardTop(Rect(0f, 20f, 10f, 50f), 40, 0, 200, 10))
        assertEquals(90, tourCardTop(Rect(0f, 140f, 10f, 190f), 40, 0, 200, 10))
        assertEquals(160, tourCardTop(Rect(0f, 10f, 10f, 190f), 40, 0, 200, 10))
        assertEquals(80, tourCardTop(null, 40, 0, 200, 10))
    }
}
