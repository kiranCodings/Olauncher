package app.olauncher.helper

import android.appwidget.AppWidgetProviderInfo
import app.olauncher.data.WidgetItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetGridMathTest {

    @Test
    fun cellSpanForDp_roundsUpAndClamps() {
        assertEquals(2 to 1, WidgetGridMath.cellSpanForDp(110, 40, cellWidthDp = 90f, cellHeightDp = 100f))
        assertEquals(4 to 6, WidgetGridMath.cellSpanForDp(600, 900, cellWidthDp = 90f, cellHeightDp = 100f))
        assertEquals(1 to 1, WidgetGridMath.cellSpanForDp(0, 0, cellWidthDp = 90f, cellHeightDp = 100f))
    }

    @Test
    fun minResizeSpanForDp_respectsResizeModes() {
        val horizontalOnly = WidgetGridMath.minResizeSpanForDp(
            minResizeWidthDp = 120,
            minResizeHeightDp = 50,
            cellWidthDp = 90f,
            cellHeightDp = 100f,
            resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL,
            currentColSpan = 4,
            currentRowSpan = 2,
        )
        assertEquals(2 to 2, horizontalOnly)

        val verticalOnly = WidgetGridMath.minResizeSpanForDp(
            minResizeWidthDp = 50,
            minResizeHeightDp = 150,
            cellWidthDp = 90f,
            cellHeightDp = 100f,
            resizeMode = AppWidgetProviderInfo.RESIZE_VERTICAL,
            currentColSpan = 3,
            currentRowSpan = 4,
        )
        assertEquals(3 to 2, verticalOnly)

        val both = WidgetGridMath.minResizeSpanForDp(
            minResizeWidthDp = 50,
            minResizeHeightDp = 50,
            cellWidthDp = 90f,
            cellHeightDp = 100f,
            resizeMode = AppWidgetProviderInfo.RESIZE_BOTH,
            currentColSpan = 4,
            currentRowSpan = 3,
        )
        assertEquals(1 to 1, both)

        val none = WidgetGridMath.minResizeSpanForDp(
            minResizeWidthDp = 50,
            minResizeHeightDp = 50,
            cellWidthDp = 90f,
            cellHeightDp = 100f,
            resizeMode = AppWidgetProviderInfo.RESIZE_NONE,
            currentColSpan = 2,
            currentRowSpan = 3,
        )
        assertEquals(2 to 3, none)
    }

    @Test
    fun canPlace_checksBoundsAndOverlapAndExclude() {
        val existing = listOf(
            WidgetItem(appWidgetId = 1, pageIndex = 1, col = 0, row = 0, colSpan = 2, rowSpan = 2),
        )

        assertTrue(WidgetGridMath.canPlace(existing, col = 2, row = 0, colSpan = 2, rowSpan = 2))
        assertFalse(WidgetGridMath.canPlace(existing, col = 1, row = 1, colSpan = 2, rowSpan = 1))
        assertFalse(WidgetGridMath.canPlace(existing, col = 3, row = 0, colSpan = 2, rowSpan = 1))
        assertFalse(WidgetGridMath.canPlace(existing, col = 0, row = 5, colSpan = 1, rowSpan = 2))
        assertTrue(WidgetGridMath.canPlace(existing, col = 0, row = 0, colSpan = 2, rowSpan = 2, excludeWidgetId = 1))
    }

    @Test
    fun findFirstAvailableSlot_findsSpaceOrReturnsNull() {
        val items = listOf(
            WidgetItem(appWidgetId = 1, pageIndex = 1, col = 0, row = 0, colSpan = 4, rowSpan = 2),
            WidgetItem(appWidgetId = 2, pageIndex = 1, col = 0, row = 2, colSpan = 2, rowSpan = 1),
        )
        assertEquals(2 to 2, WidgetGridMath.findFirstAvailableSlot(items, colSpan = 2, rowSpan = 1))
        assertEquals(0 to 3, WidgetGridMath.findFirstAvailableSlot(items, colSpan = 4, rowSpan = 2))

        val full = listOf(
            WidgetItem(appWidgetId = 1, pageIndex = 1, col = 0, row = 0, colSpan = 4, rowSpan = 6),
        )
        assertNull(WidgetGridMath.findFirstAvailableSlot(full, colSpan = 1, rowSpan = 1))
    }

    @Test
    fun computeSizeRangeDp_subtractsPadding() {
        val size = WidgetGridMath.computeSizeRangeDp(
            colSpan = 2,
            rowSpan = 3,
            cellWidthDp = 90f,
            cellHeightDp = 100f,
            paddingDp = 4f,
        )
        assertEquals(172, size.minWidthDp)
        assertEquals(172, size.maxWidthDp)
        assertEquals(292, size.minHeightDp)
        assertEquals(292, size.maxHeightDp)
    }

    @Test
    fun clampPosition_keepsWidgetInsideGrid() {
        assertEquals(0 to 0, WidgetGridMath.clampPosition(-2, -1, colSpan = 2, rowSpan = 2))
        assertEquals(2 to 4, WidgetGridMath.clampPosition(5, 8, colSpan = 2, rowSpan = 2))
    }
}
