package app.olauncher.ui.widget

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.AttributeSet
import android.util.SizeF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import app.olauncher.R
import app.olauncher.data.Constants
import app.olauncher.data.WidgetItem
import app.olauncher.helper.WidgetGridMath
import app.olauncher.helper.dpToPx
import app.olauncher.helper.getColorFromAttr
import app.olauncher.ui.glass.isLiquidGlassEnabled
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class WidgetGridLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class EditMode {
        NONE,
        MOVE,
        RESIZE,
    }

    private enum class ResizeEdge {
        NONE,
        LEFT,
        RIGHT,
        TOP,
        BOTTOM,
    }

    var onEmptyLongPress: ((x: Float, y: Float) -> Unit)? = null
    var onEmptySwipeUp: (() -> Unit)? = null
    var onEmptySwipeDown: (() -> Unit)? = null
    var onEmptyDoubleTap: (() -> Unit)? = null
    var onWidgetLongPress: ((WidgetItem, View) -> Unit)? = null
    var onWidgetChanged: ((WidgetItem) -> Unit)? = null
    var onEditModeChanged: ((EditMode) -> Unit)? = null

    var cols: Int = Constants.WIDGET_GRID_COLUMNS
        private set
    var rows: Int = Constants.WIDGET_GRID_ROWS
        private set
    var blockedCells: Set<Pair<Int, Int>> = emptySet()
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var handleEmptyGestures: Boolean = true
    // AppWidgetHostView supplies Android's standard widget padding; keep grid margin at 0 to avoid double-padding.
    // Built-in Liquid Glass widgets have no system padding wrapper, so inset them by 5dp (10dp gap between neighbors).
    private val widgetPaddingPx = 0
    private val builtInWidgetGapPx = 5.dpToPx()
    private val handleRadiusPx = 9.dpToPx().toFloat()
    private val handleHitRadiusPx = 24.dpToPx().toFloat()
    private val cellCornerRadiusPx = 8.dpToPx().toFloat()
    private val density = resources.displayMetrics.density

    private val items = mutableListOf<WidgetItem>()
    private val hostViews = mutableMapOf<Int, View>()
    private val providerInfos = mutableMapOf<Int, AppWidgetProviderInfo>()

    private var cellWidthPx = 0f
    private var cellHeightPx = 0f

    var editMode: EditMode = EditMode.NONE
        private set
    private var activeWidgetId: Int = -1
    private var activeEdge: ResizeEdge = ResizeEdge.NONE

    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var previewItem: WidgetItem? = null
    private var previewValid = true
    private var emptyGestureActive = false

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.dpToPx().toFloat()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.dpToPx().toFloat()
    }
    private val previewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tempRect = RectF()

    private var lastEmptyTouchX = 0f
    private var lastEmptyTouchY = 0f
    private var emptyVerticalLocked = false
    private val emptyTouchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    private val emptyGestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        private val swipeThreshold = 100
        private val swipeVelocityThreshold = 100

        override fun onDown(e: MotionEvent): Boolean = true

        override fun onDoubleTap(e: MotionEvent): Boolean {
            onEmptyDoubleTap?.invoke()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            onEmptyLongPress?.invoke(lastEmptyTouchX, lastEmptyTouchY)
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float,
        ): Boolean {
            val diffY = e2.y - (e1?.y ?: 0f)
            val diffX = e2.x - (e1?.x ?: 0f)
            if (abs(diffY) > abs(diffX) && abs(diffY) > swipeThreshold && abs(velocityY) > swipeVelocityThreshold) {
                if (diffY < 0) onEmptySwipeUp?.invoke() else onEmptySwipeDown?.invoke()
                return true
            }
            return false
        }
    })

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        refreshThemeColors()
    }

    private fun refreshThemeColors() {
        val glassOn = context.isLiquidGlassEnabled()
        if (glassOn) {
            gridPaint.color = android.graphics.Color.argb(64, 255, 255, 255)
            borderPaint.color = app.olauncher.ui.glass.LiquidGlassTokens.ACCENT
            previewFillPaint.color = android.graphics.Color.argb(38, 255, 79, 123)
            handleFillPaint.color = android.graphics.Color.WHITE
        } else {
            gridPaint.color = context.getColorFromAttr(R.attr.primaryShadeDarkColor)
            borderPaint.color = context.getColorFromAttr(R.attr.primaryColor)
            previewFillPaint.color = context.getColorFromAttr(R.attr.primaryShadeColor)
            handleFillPaint.color = context.getColorFromAttr(R.attr.primaryColor)
        }
    }

    fun setGridSize(newCols: Int, newRows: Int) {
        val c = newCols.coerceIn(Constants.MIN_WIDGET_GRID_COLUMNS, Constants.MAX_WIDGET_GRID_COLUMNS)
        val r = newRows.coerceIn(Constants.MIN_WIDGET_GRID_ROWS, Constants.MAX_WIDGET_GRID_ROWS)
        if (cols == c && rows == r) return
        cols = c
        rows = r
        recomputeCellSize()
        relayoutAllChildren()
        invalidate()
    }

    fun getCellSizeDp(): Pair<Float, Float> {
        val availW = (width - paddingLeft - paddingRight).coerceAtLeast(1)
        val availH = (height - paddingTop - paddingBottom).coerceAtLeast(1)
        return (availW / cols.toFloat() / density) to (availH / rows.toFloat() / density)
    }

    fun getCurrentItems(): List<WidgetItem> = items.toList()

    fun setWidgets(
        newItems: List<WidgetItem>,
        createHostView: (WidgetItem, AppWidgetProviderInfo) -> LauncherAppWidgetHostView,
        infoLookup: (Int) -> AppWidgetProviderInfo?,
        createBuiltInView: ((WidgetItem) -> View)? = null,
    ) {
        exitEditMode()
        val incomingIds = newItems.mapTo(hashSetOf()) { it.appWidgetId }
        val prevById = items.associateBy { it.appWidgetId }

        // 1. Remove only widgets that are no longer on this page
        val removedIds = hostViews.keys.filter { it !in incomingIds }
        for (id in removedIds) {
            hostViews.remove(id)?.let { view ->
                when (view) {
                    is GlassCalendarWidgetView -> view.release()
                    is GlassTimerWidgetView -> view.release()
                    is GlassMusicWidgetView -> view.release()
                }
                removeView(view)
            }
            providerInfos.remove(id)
        }

        // 2. Reuse existing host views in-place; inflate only genuinely new widgets (instant add!)
        items.clear()
        var layoutChanged = removedIds.isNotEmpty()
        for (item in newItems) {
            val existingView = hostViews[item.appWidgetId]
            if (item.isBuiltIn) {
                if (existingView != null) {
                    items.add(item)
                    if (prevById[item.appWidgetId] != item) {
                        existingView.layoutParams = buildLayoutParams(item)
                        layoutChanged = true
                    }
                    when (existingView) {
                        is GlassCalendarWidgetView -> existingView.applyGlassState()
                        is GlassTimerWidgetView -> existingView.applyGlassState()
                        is GlassMusicWidgetView -> existingView.applyGlassState()
                    }
                } else {
                    val builtInView = createBuiltInView?.invoke(item) ?: continue
                    (builtInView as? WidgetHostView)?.onWidgetLongPress = { view ->
                        val wId = (view as? WidgetHostView)?.widgetId ?: item.appWidgetId
                        val current = items.find { it.appWidgetId == wId }
                        if (current != null && editMode == EditMode.NONE) {
                            onWidgetLongPress?.invoke(current, view)
                        }
                    }
                    items.add(item)
                    hostViews[item.appWidgetId] = builtInView
                    addView(builtInView, buildLayoutParams(item))
                    layoutChanged = true
                }
                continue
            }

            val info = infoLookup(item.appWidgetId) ?: continue
            if (existingView != null) {
                items.add(item)
                providerInfos[item.appWidgetId] = info
                val prev = prevById[item.appWidgetId]
                if (prev != item) {
                    existingView.layoutParams = buildLayoutParams(item)
                    updateWidgetSizeOptions(existingView, item)
                    layoutChanged = true
                }
            } else {
                val hostView = createHostView(item, info)
                hostView.onWidgetLongPress = { view ->
                    val current = items.find { it.appWidgetId == hostView.widgetId }
                    if (current != null && editMode == EditMode.NONE) {
                        onWidgetLongPress?.invoke(current, view)
                    }
                }
                items.add(item)
                hostViews[item.appWidgetId] = hostView
                providerInfos[item.appWidgetId] = info
                addView(hostView, buildLayoutParams(item))
                layoutChanged = true
            }
        }
        if (layoutChanged) {
            requestLayout()
            invalidate()
        }
    }

    fun refreshBuiltInWidgets() {
        hostViews.values.forEach { view ->
            when (view) {
                is GlassCalendarWidgetView -> {
                    view.applyGlassState()
                    view.refreshData()
                }
                is GlassTimerWidgetView -> view.applyGlassState()
                is GlassMusicWidgetView -> {
                    view.applyGlassState()
                    view.refreshMediaSession()
                }
            }
        }
    }

    fun enterMoveMode(appWidgetId: Int) {
        if (!hostViews.containsKey(appWidgetId)) return
        refreshThemeColors()
        editMode = EditMode.MOVE
        activeWidgetId = appWidgetId
        activeEdge = ResizeEdge.NONE
        previewItem = items.find { it.appWidgetId == appWidgetId }
        previewValid = true
        hostViews.values.forEach { (it as? WidgetHostView)?.isEditMode = true }
        onEditModeChanged?.invoke(editMode)
        invalidate()
    }

    fun enterResizeMode(appWidgetId: Int) {
        if (!hostViews.containsKey(appWidgetId)) return
        refreshThemeColors()
        editMode = EditMode.RESIZE
        activeWidgetId = appWidgetId
        activeEdge = ResizeEdge.NONE
        previewItem = items.find { it.appWidgetId == appWidgetId }
        previewValid = true
        hostViews.values.forEach { (it as? WidgetHostView)?.isEditMode = true }
        onEditModeChanged?.invoke(editMode)
        invalidate()
    }

    fun cancelPendingGestures() {
        hostViews.values.forEach { (it as? WidgetHostView)?.cancelLongPress() }
    }

    fun exitEditMode() {
        if (editMode == EditMode.NONE) return
        editMode = EditMode.NONE
        activeWidgetId = -1
        activeEdge = ResizeEdge.NONE
        dragOffsetX = 0f
        dragOffsetY = 0f
        previewItem = null
        previewValid = true
        hostViews.values.forEach {
            (it as? WidgetHostView)?.isEditMode = false
            it.translationX = 0f
            it.translationY = 0f
        }
        onEditModeChanged?.invoke(editMode)
        invalidate()
    }

    fun removeWidgetView(appWidgetId: Int) {
        if (activeWidgetId == appWidgetId) exitEditMode()
        hostViews.remove(appWidgetId)?.let { view ->
            when (view) {
                is GlassCalendarWidgetView -> view.release()
                is GlassTimerWidgetView -> view.release()
                is GlassMusicWidgetView -> view.release()
            }
            removeView(view)
        }
        providerInfos.remove(appWidgetId)
        items.removeAll { it.appWidgetId == appWidgetId }
        invalidate()
    }

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        val changed = left != paddingLeft || top != paddingTop || right != paddingRight || bottom != paddingBottom
        super.setPadding(left, top, right, bottom)
        if (changed && width > 0 && height > 0) {
            recomputeCellSize()
            relayoutAllChildren()
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeCellSize()
        relayoutAllChildren()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        recomputeCellSize()
        super.onLayout(changed, left, top, right, bottom)
        if (changed) {
            relayoutAllChildren()
        }
    }

    private fun recomputeCellSize() {
        val availW = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val availH = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        cellWidthPx = availW / cols.toFloat()
        cellHeightPx = availH / rows.toFloat()
    }

    private fun relayoutAllChildren() {
        if (cellWidthPx <= 0f || cellHeightPx <= 0f) return
        for (item in items) {
            val view = hostViews[item.appWidgetId] ?: continue
            val params = buildLayoutParams(item)
            view.layoutParams = params
            updateWidgetSizeOptions(view, item)
            if (view is app.olauncher.ui.glass.LiquidGlassView) view.post { view.invalidate() }
        }
    }

    private fun buildLayoutParams(item: WidgetItem): LayoutParams {
        val cw = cellWidthPx
        val ch = cellHeightPx
        if (cw <= 0f || ch <= 0f) {
            return LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val pad = if (item.isBuiltIn) builtInWidgetGapPx else widgetPaddingPx
        val left = (item.col * cw).roundToInt() + pad
        val top = (item.row * ch).roundToInt() + pad
        val w = (item.colSpan * cw).roundToInt() - pad * 2
        val h = (item.rowSpan * ch).roundToInt() - pad * 2
        return LayoutParams(w.coerceAtLeast(1), h.coerceAtLeast(1)).apply {
            leftMargin = left
            topMargin = top
        }
    }

    private fun updateWidgetSizeOptions(view: View, item: WidgetItem) {
        if (view !is LauncherAppWidgetHostView) return
        val cellWDp = cellWidthPx / density
        val cellHDp = cellHeightPx / density
        val padDp = widgetPaddingPx / density
        val size = WidgetGridMath.computeSizeRangeDp(item.colSpan, item.rowSpan, cellWDp, cellHDp, padDp)
        if (size.minWidthDp <= 0 || size.minHeightDp <= 0) return
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, size.minWidthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, size.maxWidthDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, size.minHeightDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, size.maxHeightDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val sizes = listOf(SizeF(size.minWidthDp.toFloat(), size.minHeightDp.toFloat()))
                view.updateAppWidgetSize(options, sizes)
            } else {
                @Suppress("DEPRECATION")
                view.updateAppWidgetSize(options, size.minWidthDp, size.minHeightDp, size.maxWidthDp, size.maxHeightDp)
            }
        } catch (_: Exception) {
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (editMode != EditMode.NONE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            emptyGestureActive = handleEmptyGestures && findWidgetAt(ev.x, ev.y) == null
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        return when (editMode) {
            EditMode.MOVE -> handleMoveTouch(event)
            EditMode.RESIZE -> handleResizeTouch(event)
            EditMode.NONE -> {
                if (!handleEmptyGestures) return false
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    emptyGestureActive = findWidgetAt(event.x, event.y) == null
                }
                if (emptyGestureActive) {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            lastEmptyTouchX = event.x
                            lastEmptyTouchY = event.y
                            emptyVerticalLocked = false
                        }

                        MotionEvent.ACTION_MOVE -> {
                            if (!emptyVerticalLocked) {
                                val dx = abs(event.x - lastEmptyTouchX)
                                val dy = abs(event.y - lastEmptyTouchY)
                                // Lock vertical swipes early so ViewPager2 doesn't glide sideways during swipe-up/down
                                if (dy > emptyTouchSlop && dy > dx * 0.9f) {
                                    emptyVerticalLocked = true
                                    parent?.requestDisallowInterceptTouchEvent(true)
                                }
                            }
                        }
                    }
                    val handled = emptyGestureDetector.onTouchEvent(event)
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        emptyGestureActive = false
                        if (emptyVerticalLocked) {
                            emptyVerticalLocked = false
                            parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    handled
                } else {
                    false
                }
            }
        }
    }

    private fun handleMoveTouch(event: MotionEvent): Boolean {
        val item = items.find { it.appWidgetId == activeWidgetId } ?: run {
            exitEditMode()
            return false
        }
        val view = hostViews[activeWidgetId] ?: return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val rect = rectForItem(item)
                if (!rect.contains(event.x, event.y)) {
                    exitEditMode()
                    return true
                }
                dragStartX = event.x
                dragStartY = event.y
                dragOffsetX = 0f
                dragOffsetY = 0f
                previewItem = item
                previewValid = true
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                dragOffsetX = event.x - dragStartX
                dragOffsetY = event.y - dragStartY
                view.translationX = dragOffsetX
                view.translationY = dragOffsetY
                if (view is app.olauncher.ui.glass.LiquidGlassView) view.invalidate()

                val targetCol = (item.col + dragOffsetX / cellWidthPx).roundToInt()
                val targetRow = (item.row + dragOffsetY / cellHeightPx).roundToInt()
                val (clampedCol, clampedRow) = WidgetGridMath.clampPosition(
                    targetCol, targetRow, item.colSpan, item.rowSpan, cols, rows
                )
                val candidate = item.copy(col = clampedCol, row = clampedRow)
                previewItem = candidate
                previewValid = WidgetGridMath.canPlace(
                    items, candidate.col, candidate.row, candidate.colSpan, candidate.rowSpan,
                    excludeWidgetId = item.appWidgetId, cols = cols, rows = rows,
                    blockedCells = blockedCells
                )
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val candidate = previewItem
                view.translationX = 0f
                view.translationY = 0f
                if (event.actionMasked == MotionEvent.ACTION_UP && candidate != null && previewValid) {
                    commitWidgetItem(candidate)
                }
                exitEditMode()
                if (view is app.olauncher.ui.glass.LiquidGlassView) view.post { view.invalidate() }
                return true
            }
        }
        return true
    }

    private fun handleResizeTouch(event: MotionEvent): Boolean {
        val item = items.find { it.appWidgetId == activeWidgetId } ?: run {
            exitEditMode()
            return false
        }
        val info = providerInfos[activeWidgetId]
        val resizeMode = if (item.isBuiltIn) {
            AppWidgetProviderInfo.RESIZE_BOTH
        } else {
            info?.resizeMode ?: return false
        }
        val rect = rectForItem(item)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeEdge = detectResizeEdge(event.x, event.y, rect, resizeMode)
                if (activeEdge == ResizeEdge.NONE) {
                    if (!rect.contains(event.x, event.y)) {
                        exitEditMode()
                    }
                    return true
                }
                dragStartX = event.x
                dragStartY = event.y
                previewItem = item
                previewValid = true
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeEdge == ResizeEdge.NONE) return true
                val (cellWDp, cellHDp) = getCellSizeDp()
                val (minCols, minRows) = if (item.isBuiltIn) {
                    2 to 2
                } else {
                    WidgetGridMath.minResizeSpanForDp(
                        ((info?.minResizeWidth ?: 0) / density).roundToInt(),
                        ((info?.minResizeHeight ?: 0) / density).roundToInt(),
                        cellWDp, cellHDp,
                        resizeMode, item.colSpan, item.rowSpan, cols, rows
                    )
                }

                val dxCells = ((event.x - dragStartX) / cellWidthPx).roundToInt()
                val dyCells = ((event.y - dragStartY) / cellHeightPx).roundToInt()

                val right = item.col + item.colSpan
                val bottom = item.row + item.rowSpan

                var newCol = item.col
                var newRow = item.row
                var newColSpan = item.colSpan
                var newRowSpan = item.rowSpan

                when (activeEdge) {
                    ResizeEdge.LEFT -> {
                        newCol = (item.col + dxCells).coerceIn(0, right - minCols)
                        newColSpan = right - newCol
                    }

                    ResizeEdge.RIGHT -> {
                        newColSpan = (item.colSpan + dxCells).coerceIn(minCols, cols - item.col)
                    }

                    ResizeEdge.TOP -> {
                        newRow = (item.row + dyCells).coerceIn(0, bottom - minRows)
                        newRowSpan = bottom - newRow
                    }

                    ResizeEdge.BOTTOM -> {
                        newRowSpan = (item.rowSpan + dyCells).coerceIn(minRows, rows - item.row)
                    }

                    ResizeEdge.NONE -> {}
                }

                val candidate = item.copy(col = newCol, row = newRow, colSpan = newColSpan, rowSpan = newRowSpan)
                previewItem = candidate
                previewValid = WidgetGridMath.canPlace(
                    items, candidate.col, candidate.row, candidate.colSpan, candidate.rowSpan,
                    excludeWidgetId = item.appWidgetId, cols = cols, rows = rows,
                    blockedCells = blockedCells
                )
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val candidate = previewItem
                if (event.actionMasked == MotionEvent.ACTION_UP &&
                    activeEdge != ResizeEdge.NONE &&
                    candidate != null &&
                    previewValid &&
                    candidate != item
                ) {
                    commitWidgetItem(candidate)
                    previewItem = candidate
                }
                activeEdge = ResizeEdge.NONE
                invalidate()
                return true
            }
        }
        return true
    }

    private fun commitWidgetItem(updated: WidgetItem) {
        val index = items.indexOfFirst { it.appWidgetId == updated.appWidgetId }
        if (index >= 0) {
            items[index] = updated
        }
        val view = hostViews[updated.appWidgetId]
        if (view != null) {
            view.layoutParams = buildLayoutParams(updated)
            updateWidgetSizeOptions(view, updated)
            if (view is app.olauncher.ui.glass.LiquidGlassView) view.post { view.invalidate() }
        }
        onWidgetChanged?.invoke(updated)
    }

    private fun detectResizeEdge(x: Float, y: Float, rect: RectF, resizeMode: Int): ResizeEdge {
        val canH = (resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0
        val canV = (resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0
        val candidates = mutableListOf<Pair<ResizeEdge, Float>>()
        if (canH) {
            candidates.add(ResizeEdge.LEFT to hypot(x - rect.left, y - rect.centerY()))
            candidates.add(ResizeEdge.RIGHT to hypot(x - rect.right, y - rect.centerY()))
        }
        if (canV) {
            candidates.add(ResizeEdge.TOP to hypot(x - rect.centerX(), y - rect.top))
            candidates.add(ResizeEdge.BOTTOM to hypot(x - rect.centerX(), y - rect.bottom))
        }
        val best = candidates.minByOrNull { it.second } ?: return ResizeEdge.NONE
        return if (best.second <= handleHitRadiusPx) best.first else ResizeEdge.NONE
    }

    private fun findWidgetAt(x: Float, y: Float): WidgetItem? {
        for (item in items) {
            if (rectForItem(item).contains(x, y)) return item
        }
        return null
    }

    private fun rectForItem(item: WidgetItem): RectF {
        val pad = if (item.isBuiltIn) builtInWidgetGapPx else widgetPaddingPx
        val left = paddingLeft + item.col * cellWidthPx + pad
        val top = paddingTop + item.row * cellHeightPx + pad
        val right = paddingLeft + (item.col + item.colSpan) * cellWidthPx - pad
        val bottom = paddingTop + (item.row + item.rowSpan) * cellHeightPx - pad
        return RectF(left, top, right, bottom)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (editMode == EditMode.NONE || cellWidthPx <= 0f || cellHeightPx <= 0f) return

        // Draw subtle grid cell outlines behind widgets during edit mode (skip blocked cells)
        val pad = widgetPaddingPx.toFloat()
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if ((c to r) in blockedCells) continue
                tempRect.set(
                    paddingLeft + c * cellWidthPx + pad,
                    paddingTop + r * cellHeightPx + pad,
                    paddingLeft + (c + 1) * cellWidthPx - pad,
                    paddingTop + (r + 1) * cellHeightPx - pad
                )
                canvas.drawRoundRect(tempRect, cellCornerRadiusPx, cellCornerRadiusPx, gridPaint)
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (editMode == EditMode.NONE || cellWidthPx <= 0f || cellHeightPx <= 0f) return

        val target = previewItem ?: items.find { it.appWidgetId == activeWidgetId } ?: return
        val rect = rectForItem(target)
        borderPaint.alpha = if (previewValid) 255 else 90
        canvas.drawRoundRect(rect, cellCornerRadiusPx, cellCornerRadiusPx, previewFillPaint)
        canvas.drawRoundRect(rect, cellCornerRadiusPx, cellCornerRadiusPx, borderPaint)
        borderPaint.alpha = 255

        if (editMode == EditMode.RESIZE) {
            val info = providerInfos[activeWidgetId]
            val resizeMode = if (target.isBuiltIn) {
                AppWidgetProviderInfo.RESIZE_BOTH
            } else {
                info?.resizeMode ?: AppWidgetProviderInfo.RESIZE_NONE
            }
            val canH = (resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0
            val canV = (resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL) != 0
            if (canH) {
                canvas.drawCircle(rect.left, rect.centerY(), handleRadiusPx, handleFillPaint)
                canvas.drawCircle(rect.right, rect.centerY(), handleRadiusPx, handleFillPaint)
            }
            if (canV) {
                canvas.drawCircle(rect.centerX(), rect.top, handleRadiusPx, handleFillPaint)
                canvas.drawCircle(rect.centerX(), rect.bottom, handleRadiusPx, handleFillPaint)
            }
        }
    }
}
