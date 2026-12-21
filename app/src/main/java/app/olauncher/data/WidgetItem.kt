package app.olauncher.data

data class WidgetItem(
    val appWidgetId: Int,
    val pageIndex: Int,
    val col: Int,
    val row: Int,
    val colSpan: Int,
    val rowSpan: Int,
)
