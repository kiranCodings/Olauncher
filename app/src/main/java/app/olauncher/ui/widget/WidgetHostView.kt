package app.olauncher.ui.widget

import android.view.View

/**
 * Shared contract implemented by both third-party [LauncherAppWidgetHostView] and
 * built-in Liquid Glass widgets so [WidgetGridLayout] can move, resize, and cancel
 * gestures uniformly.
 */
interface WidgetHostView {
    val widgetId: Int
    var isEditMode: Boolean
    var onWidgetLongPress: ((View) -> Unit)?
    fun cancelLongPress()
}
