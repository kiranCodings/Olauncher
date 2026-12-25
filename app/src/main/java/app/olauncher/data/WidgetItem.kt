package app.olauncher.data

data class WidgetItem(
    val appWidgetId: Int,
    val pageIndex: Int,
    val col: Int,
    val row: Int,
    val colSpan: Int,
    val rowSpan: Int,
    val builtInType: String? = null,
) {
    val isBuiltIn: Boolean get() = builtInType != null
}
