package app.olauncher

import app.olauncher.data.Constants
import app.olauncher.data.WidgetItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetItemTest {

    @Test
    fun `third-party widget defaults to non-built-in`() {
        val item = WidgetItem(
            appWidgetId = 42,
            pageIndex = 1,
            col = 0,
            row = 0,
            colSpan = 2,
            rowSpan = 2,
        )
        assertFalse(item.isBuiltIn)
    }

    @Test
    fun `glass calendar widgets are marked built-in`() {
        val month = WidgetItem(
            appWidgetId = -100,
            pageIndex = 1,
            col = 0,
            row = 0,
            colSpan = 4,
            rowSpan = 4,
            builtInType = Constants.WIDGET_TYPE_GLASS_CALENDAR_MONTH,
        )
        val agenda = month.copy(
            appWidgetId = -101,
            builtInType = Constants.WIDGET_TYPE_GLASS_CALENDAR_AGENDA,
        )
        assertTrue(month.isBuiltIn)
        assertTrue(agenda.isBuiltIn)
    }
}
