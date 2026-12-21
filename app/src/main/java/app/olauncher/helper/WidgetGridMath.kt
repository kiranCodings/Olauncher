package app.olauncher.helper

import android.appwidget.AppWidgetProviderInfo
import app.olauncher.data.Constants
import app.olauncher.data.WidgetItem
import kotlin.math.ceil
import kotlin.math.roundToInt

data class WidgetSizeDp(
    val minWidthDp: Int,
    val maxWidthDp: Int,
    val minHeightDp: Int,
    val maxHeightDp: Int,
)

object WidgetGridMath {

    fun cellSpanForDp(
        minWidthDp: Int,
        minHeightDp: Int,
        cellWidthDp: Float,
        cellHeightDp: Float,
        cols: Int = Constants.WIDGET_GRID_COLUMNS,
        rows: Int = Constants.WIDGET_GRID_ROWS,
    ): Pair<Int, Int> {
        val safeCellW = cellWidthDp.coerceAtLeast(1f)
        val safeCellH = cellHeightDp.coerceAtLeast(1f)
        val colSpan = ceil(minWidthDp.coerceAtLeast(0) / safeCellW).toInt().coerceIn(1, cols)
        val rowSpan = ceil(minHeightDp.coerceAtLeast(0) / safeCellH).toInt().coerceIn(1, rows)
        return colSpan to rowSpan
    }

    fun minResizeSpanForDp(
        minResizeWidthDp: Int,
        minResizeHeightDp: Int,
        cellWidthDp: Float,
        cellHeightDp: Float,
        resizeMode: Int,
        currentColSpan: Int,
        currentRowSpan: Int,
        cols: Int = Constants.WIDGET_GRID_COLUMNS,
        rows: Int = Constants.WIDGET_GRID_ROWS,
    ): Pair<Int, Int> {
        val canResizeHorizontal = (resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0
        val canResizeVertical = (resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0
        val safeCellW = cellWidthDp.coerceAtLeast(1f)
        val safeCellH = cellHeightDp.coerceAtLeast(1f)

        val minCols = if (canResizeHorizontal) {
            if (minResizeWidthDp > 0) {
                ceil(minResizeWidthDp / safeCellW).toInt().coerceIn(1, cols)
            } else {
                1
            }
        } else {
            currentColSpan.coerceIn(1, cols)
        }

        val minRows = if (canResizeVertical) {
            if (minResizeHeightDp > 0) {
                ceil(minResizeHeightDp / safeCellH).toInt().coerceIn(1, rows)
            } else {
                1
            }
        } else {
            currentRowSpan.coerceIn(1, rows)
        }

        return minCols to minRows
    }

    fun canPlace(
        items: List<WidgetItem>,
        col: Int,
        row: Int,
        colSpan: Int,
        rowSpan: Int,
        excludeWidgetId: Int = -1,
        cols: Int = Constants.WIDGET_GRID_COLUMNS,
        rows: Int = Constants.WIDGET_GRID_ROWS,
    ): Boolean {
        if (colSpan < 1 || rowSpan < 1) return false
        if (col < 0 || row < 0) return false
        if (col + colSpan > cols || row + rowSpan > rows) return false

        val right = col + colSpan
        val bottom = row + rowSpan

        for (item in items) {
            if (item.appWidgetId == excludeWidgetId) continue
            val itemRight = item.col + item.colSpan
            val itemBottom = item.row + item.rowSpan
            val overlaps = col < itemRight && right > item.col && row < itemBottom && bottom > item.row
            if (overlaps) return false
        }
        return true
    }

    fun findFirstAvailableSlot(
        items: List<WidgetItem>,
        colSpan: Int,
        rowSpan: Int,
        cols: Int = Constants.WIDGET_GRID_COLUMNS,
        rows: Int = Constants.WIDGET_GRID_ROWS,
    ): Pair<Int, Int>? {
        val clampedColSpan = colSpan.coerceIn(1, cols)
        val clampedRowSpan = rowSpan.coerceIn(1, rows)
        for (row in 0..rows - clampedRowSpan) {
            for (col in 0..cols - clampedColSpan) {
                if (canPlace(items, col, row, clampedColSpan, clampedRowSpan, cols = cols, rows = rows)) {
                    return col to row
                }
            }
        }
        return null
    }

    fun clampPosition(
        col: Int,
        row: Int,
        colSpan: Int,
        rowSpan: Int,
        cols: Int = Constants.WIDGET_GRID_COLUMNS,
        rows: Int = Constants.WIDGET_GRID_ROWS,
    ): Pair<Int, Int> {
        val maxCol = (cols - colSpan).coerceAtLeast(0)
        val maxRow = (rows - rowSpan).coerceAtLeast(0)
        return col.coerceIn(0, maxCol) to row.coerceIn(0, maxRow)
    }

    fun computeSizeRangeDp(
        colSpan: Int,
        rowSpan: Int,
        cellWidthDp: Float,
        cellHeightDp: Float,
        paddingDp: Float,
    ): WidgetSizeDp {
        val totalPadding = paddingDp * 2f
        val widthDp = (colSpan * cellWidthDp - totalPadding).roundToInt().coerceAtLeast(1)
        val heightDp = (rowSpan * cellHeightDp - totalPadding).roundToInt().coerceAtLeast(1)
        return WidgetSizeDp(
            minWidthDp = widthDp,
            maxWidthDp = widthDp,
            minHeightDp = heightDp,
            maxHeightDp = heightDp,
        )
    }
}
