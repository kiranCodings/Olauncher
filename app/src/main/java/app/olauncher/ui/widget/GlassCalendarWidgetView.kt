package app.olauncher.ui.widget

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.olauncher.R
import app.olauncher.data.Constants
import app.olauncher.helper.AgendaDayGroup
import app.olauncher.helper.CalendarEventItem
import app.olauncher.helper.CalendarRepository
import app.olauncher.helper.dpToPx
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.LiquidGlassView
import app.olauncher.ui.glass.isLiquidGlassEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Built-in Liquid Glass Calendar widget (Month Grid & Schedule/Agenda) rendered directly
 * inside [LiquidGlassView] with our exact Search Bar refraction/blur profile and live
 * Google Calendar events via [CalendarRepository].
 */
class GlassCalendarWidgetView(
    context: Context,
    override val widgetId: Int,
    private val widgetType: String,
    private val onRequestCalendarPermission: () -> Unit,
) : LiquidGlassView(context), WidgetHostView {

    override var isEditMode: Boolean = false
    override var onWidgetLongPress: ((View) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private val handler = Handler(Looper.getMainLooper())
    private var downX = 0f
    private var downY = 0f
    private var hasPerformedLongPress = false
    private var longPressRunnable: Runnable? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null

    private val contentContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val padH = 12.dpToPx()
        val padV = 10.dpToPx()
        setPadding(padH, padV, padH, padV)
    }

    private var displayedCal: Calendar = Calendar.getInstance()
    private var monthEvents: Map<Int, List<CalendarEventItem>> = emptyMap()
    private var agendaGroups: List<AgendaDayGroup> = emptyList()

    private val monthFormat = SimpleDateFormat("MMMM", Locale.getDefault())
    private val todayHeaderFormat = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
    private val agendaDayFormat = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())

    init {
        cornerRadiusDp = 26f
        continuousCorners = true
        enablePressBulge = false
        sampleForegroundViews = false
        addView(
            contentContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        applyGlassState()
        refreshData()
    }

    fun applyGlassState() {
        val glassOn = context.isLiquidGlassEnabled()
        glassEnabled = glassOn
        if (!glassOn) {
            val isDark = context.isDarkThemeOn()
            contentContainer.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26f * resources.displayMetrics.density
                setColor(if (isDark) Color.rgb(30, 31, 38) else Color.rgb(245, 246, 250))
            }
        } else {
            contentContainer.background = null
        }
        render()
        invalidate()
    }

    fun refreshData() {
        if (!CalendarRepository.hasPermission(context)) {
            render()
            return
        }
        loadJob?.cancel()
        val appCtx = context.applicationContext
        if (widgetType == Constants.WIDGET_TYPE_GLASS_CALENDAR_MONTH) {
            val y = displayedCal.get(Calendar.YEAR)
            val m = displayedCal.get(Calendar.MONTH)
            loadJob = scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    CalendarRepository.loadMonthEvents(appCtx, y, m)
                }
                monthEvents = loaded
                render()
            }
        } else {
            loadJob = scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    CalendarRepository.loadUpcomingAgenda(appCtx, daysAhead = 30)
                }
                agendaGroups = loaded
                render()
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) {
            post { render() }
        }
    }

    override fun onDetachedFromWindow() {
        cancelLongPressCheck()
        loadJob?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        if (!hasWindowFocus) cancelLongPressCheck()
        super.onWindowFocusChanged(hasWindowFocus)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isEditMode) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    hasPerformedLongPress = false
                    downX = ev.rawX
                    downY = ev.rawY
                    cancelLongPressCheck()
                    val runnable = Runnable {
                        if (!isAttachedToWindow || !isShown || !hasWindowFocus()) return@Runnable
                        hasPerformedLongPress = true
                        val now = SystemClock.uptimeMillis()
                        val cancelEvent = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                        super.dispatchTouchEvent(cancelEvent)
                        cancelEvent.recycle()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        onWidgetLongPress?.invoke(this)
                    }
                    longPressRunnable = runnable
                    handler.postDelayed(runnable, longPressTimeout)
                }

                MotionEvent.ACTION_MOVE -> {
                    if (abs(ev.rawX - downX) > touchSlop || abs(ev.rawY - downY) > touchSlop) {
                        cancelLongPressCheck()
                    }
                }

                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    cancelLongPressCheck()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (isEditMode) return true
        if (hasPerformedLongPress) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                hasPerformedLongPress = false
            }
            return true
        }
        return false
    }

    override fun cancelLongPress() {
        cancelLongPressCheck()
        super.cancelLongPress()
    }

    private fun cancelLongPressCheck() {
        longPressRunnable?.let { handler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun primaryTextColor(): Int =
        if (context.isDarkThemeOn() || context.isLiquidGlassEnabled()) Color.WHITE else LiquidGlassTokens.TEXT_LIGHT

    private fun secondaryTextColor(): Int =
        if (context.isDarkThemeOn() || context.isLiquidGlassEnabled()) Color.argb(185, 255, 255, 255)
        else LiquidGlassTokens.TEXT_SECONDARY_LIGHT

    private fun dividerColor(): Int =
        if (context.isDarkThemeOn() || context.isLiquidGlassEnabled()) Color.argb(46, 255, 255, 255)
        else Color.argb(32, 0, 0, 0)

    private fun pillAccentBg(): Int = Color.argb(225, 168, 199, 250) // Google Calendar soft blue pill

    private fun render() {
        contentContainer.removeAllViews()
        if (!CalendarRepository.hasPermission(context)) {
            renderPermissionPrompt()
            return
        }
        if (widgetType == Constants.WIDGET_TYPE_GLASS_CALENDAR_MONTH) {
            renderMonthView()
        } else {
            renderAgendaView()
        }
    }

    private fun renderPermissionPrompt() {
        contentContainer.gravity = Gravity.CENTER
        val title = TextView(context).apply {
            text = context.getString(R.string.calendar_access_needed)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryTextColor())
            gravity = Gravity.CENTER
        }
        val btn = TextView(context).apply {
            text = context.getString(R.string.allow_calendar)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(16, 24, 48))
            setPadding(16.dpToPx(), 8.dpToPx(), 16.dpToPx(), 8.dpToPx())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 100f * resources.displayMetrics.density
                setColor(pillAccentBg())
            }
            setOnClickListener { onRequestCalendarPermission() }
        }
        contentContainer.addView(
            title,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10.dpToPx() }
        )
        contentContainer.addView(
            btn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun renderMonthView() {
        contentContainer.gravity = Gravity.TOP

        // 1. Header row: Month name + < > + (+)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dpToPx(), 0, 0, 6.dpToPx())
        }
        val monthTitle = TextView(context).apply {
            text = monthFormat.format(displayedCal.time)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryTextColor())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setOnClickListener {
                CalendarRepository.openDay(context, displayedCal.timeInMillis)
            }
        }
        header.addView(
            monthTitle,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(createChevronButton(isLeft = true) {
            displayedCal = (displayedCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
            refreshData()
        })
        header.addView(createChevronButton(isLeft = false) {
            displayedCal = (displayedCal.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
            refreshData()
        })
        header.addView(createPlusPillButton {
            CalendarRepository.openNewEvent(context, System.currentTimeMillis())
        })
        contentContainer.addView(
            header,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // 2. Weekday labels row
        val dayLabels = arrayOf("S", "M", "T", "W", "T", "F", "S")
        val weekHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 4.dpToPx())
        }
        for (lbl in dayLabels) {
            weekHeader.addView(
                TextView(context).apply {
                    text = lbl
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(secondaryTextColor())
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        contentContainer.addView(
            weekHeader,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // 3. Month grid (5 or 6 week rows)
        val year = displayedCal.get(Calendar.YEAR)
        val month = displayedCal.get(Calendar.MONTH)
        val firstOfMonth = Calendar.getInstance().apply {
            clear()
            set(year, month, 1)
        }
        val firstWeekday = firstOfMonth.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sun..6=Sat
        val daysInMonth = firstOfMonth.getActualMaximum(Calendar.DAY_OF_MONTH)
        val totalCells = firstWeekday + daysInMonth
        val weekCount = if (totalCells > 35) 6 else 5

        val prevMonthCal = (firstOfMonth.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
        val prevDays = prevMonthCal.getActualMaximum(Calendar.DAY_OF_MONTH)

        val today = Calendar.getInstance()
        val isCurrentMonth = today.get(Calendar.YEAR) == year && today.get(Calendar.MONTH) == month
        val todayDay = today.get(Calendar.DAY_OF_MONTH)

        val availH = (height - paddingTop - paddingBottom - 68.dpToPx()).coerceAtLeast(100)
        val estRowH = availH / weekCount
        val maxPillsPerCell = when {
            estRowH >= 74.dpToPx() -> 2
            estRowH >= 48.dpToPx() -> 1
            else -> 0
        }

        val gridContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for (row in 0 until weekCount) {
            val rowView = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            // Subtle top divider matching Google Calendar
            val rowLine = View(context).apply { setBackgroundColor(dividerColor()) }
            gridContainer.addView(
                rowLine,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
            )
            for (col in 0 until 7) {
                val cellIndex = row * 7 + col
                val dayOffset = cellIndex - firstWeekday + 1
                val inMonth = dayOffset in 1..daysInMonth
                val displayNum = when {
                    dayOffset < 1 -> prevDays + dayOffset
                    dayOffset > daysInMonth -> dayOffset - daysInMonth
                    else -> dayOffset
                }
                val isToday = inMonth && isCurrentMonth && displayNum == todayDay

                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(1.dpToPx(), 3.dpToPx(), 1.dpToPx(), 2.dpToPx())
                    if (inMonth) {
                        setOnClickListener {
                            val tapCal = Calendar.getInstance().apply {
                                clear()
                                set(year, month, displayNum, 9, 0, 0)
                            }
                            CalendarRepository.openDay(context, tapCal.timeInMillis)
                        }
                    }
                }
                val numView = TextView(context).apply {
                    text = displayNum.toString()
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    if (isToday) {
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(Color.rgb(16, 24, 48))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(pillAccentBg())
                        }
                    } else {
                        setTextColor(
                            if (inMonth) primaryTextColor()
                            else Color.argb(105, Color.red(primaryTextColor()), Color.green(primaryTextColor()), Color.blue(primaryTextColor()))
                        )
                    }
                }
                val badgeSize = 18.dpToPx()
                cell.addView(
                    numView,
                    LinearLayout.LayoutParams(badgeSize, badgeSize)
                )

                if (inMonth) {
                    val events = monthEvents[displayNum].orEmpty()
                    if (events.isNotEmpty() && maxPillsPerCell > 0) {
                        for (ev in events.take(maxPillsPerCell)) {
                            val pill = TextView(context).apply {
                                text = ev.title
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
                                setTextColor(Color.WHITE)
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(4.dpToPx(), 1.dpToPx(), 3.dpToPx(), 1.dpToPx())
                                background = createGlassEventPillDrawable(ev.color, radiusDp = 4f)
                                setOnClickListener {
                                    CalendarRepository.openEvent(context, ev.eventId, ev.startMillis)
                                }
                            }
                            cell.addView(
                                pill,
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT
                                ).apply { topMargin = 2.dpToPx() }
                            )
                        }
                        if (events.size > maxPillsPerCell) {
                            cell.addView(
                                TextView(context).apply {
                                    text = "•••"
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 7f)
                                    setTextColor(secondaryTextColor())
                                    gravity = Gravity.CENTER_HORIZONTAL
                                },
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT
                                )
                            )
                        }
                    } else if (events.isNotEmpty()) {
                        // Tiny dots when widget is resized compact
                        val dotsRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER
                        }
                        for (ev in events.take(3)) {
                            dotsRow.addView(
                                View(context).apply {
                                    background = GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(ev.color)
                                    }
                                },
                                LinearLayout.LayoutParams(4.dpToPx(), 4.dpToPx()).apply {
                                    marginStart = 1.dpToPx()
                                    marginEnd = 1.dpToPx()
                                }
                            )
                        }
                        cell.addView(
                            dotsRow,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = 2.dpToPx() }
                        )
                    }
                }
                rowView.addView(
                    cell,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                )
            }
            gridContainer.addView(
                rowView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            )
        }
        contentContainer.addView(
            gridContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
    }

    private fun renderAgendaView() {
        contentContainer.gravity = Gravity.TOP

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(2.dpToPx(), 0, 0, 8.dpToPx())
        }
        header.addView(
            TextView(context).apply {
                text = todayHeaderFormat.format(Date())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(primaryTextColor())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener {
                    CalendarRepository.openDay(context, System.currentTimeMillis())
                }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(createPlusPillButton {
            CalendarRepository.openNewEvent(context, System.currentTimeMillis())
        })
        contentContainer.addView(
            header,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        for ((index, group) in agendaGroups.withIndex()) {
            if (index > 0) {
                list.addView(
                    TextView(context).apply {
                        text = agendaDayFormat.format(Date(group.dayStartMillis))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(primaryTextColor())
                        setPadding(2.dpToPx(), 10.dpToPx(), 0, 4.dpToPx())
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            if (group.events.isEmpty()) {
                list.addView(
                    TextView(context).apply {
                        text = context.getString(R.string.nothing_scheduled)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTextColor(secondaryTextColor())
                        setPadding(10.dpToPx(), 8.dpToPx(), 10.dpToPx(), 8.dpToPx())
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 10f * resources.displayMetrics.density
                            setColor(Color.argb(46, 255, 255, 255))
                        }
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 4.dpToPx() }
                )
            } else {
                for (ev in group.events) {
                    val pill = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(8.dpToPx(), 6.dpToPx(), 10.dpToPx(), 6.dpToPx())
                        background = createGlassEventPillDrawable(ev.color, radiusDp = 10f)
                        setOnClickListener {
                            CalendarRepository.openEvent(context, ev.eventId, ev.startMillis)
                        }
                    }
                    // Subtle colored left accent bar keeps calendar color distinct without heavy solid fill
                    pill.addView(
                        View(context).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = 2f * resources.displayMetrics.density
                                setColor(ev.color)
                            }
                        },
                        LinearLayout.LayoutParams(3.dpToPx(), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                            marginEnd = 8.dpToPx()
                            topMargin = 1.dpToPx()
                            bottomMargin = 1.dpToPx()
                        }
                    )
                    val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    textCol.addView(
                        TextView(context).apply {
                            text = ev.title
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(Color.WHITE)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    )
                    if (!ev.allDay) {
                        textCol.addView(
                            TextView(context).apply {
                                text = timeFormat.format(Date(ev.startMillis))
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                                setTextColor(Color.argb(200, 255, 255, 255))
                                maxLines = 1
                            }
                        )
                    }
                    pill.addView(
                        textCol,
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    list.addView(
                        pill,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = 5.dpToPx() }
                    )
                }
            }
        }
        scroll.addView(
            list,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        contentContainer.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
    }

    private fun createGlassEventPillDrawable(eventColor: Int, radiusDp: Float): GradientDrawable {
        val density = resources.displayMetrics.density
        val r = Color.red(eventColor)
        val g = Color.green(eventColor)
        val b = Color.blue(eventColor)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(Color.argb(58, r, g, b))
            setStroke((0.8f * density).toInt().coerceAtLeast(1), Color.argb(128, r, g, b))
        }
    }

    private fun createControlGlassBackground(radiusDp: Float): GradientDrawable {
        val density = resources.displayMetrics.density
        val darkOrGlass = context.isDarkThemeOn() || context.isLiquidGlassEnabled()
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * density
            setColor(if (darkOrGlass) Color.argb(46, 255, 255, 255) else Color.argb(30, 0, 0, 0))
            setStroke(
                (0.75f * density).toInt().coerceAtLeast(1),
                if (darkOrGlass) Color.argb(80, 255, 255, 255) else Color.argb(45, 0, 0, 0)
            )
        }
    }

    private fun createChevronButton(isLeft: Boolean, onClick: () -> Unit): View {
        val iconColor = primaryTextColor()
        val strokeW = 1.8f * resources.displayMetrics.density
        val chevron = object : View(context) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = iconColor
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
            private val path = android.graphics.Path()
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                val dx = 3.6f * resources.displayMetrics.density
                val dy = 5.5f * resources.displayMetrics.density
                path.reset()
                if (isLeft) {
                    path.moveTo(cx + dx * 0.5f, cy - dy)
                    path.lineTo(cx - dx * 0.8f, cy)
                    path.lineTo(cx + dx * 0.5f, cy + dy)
                } else {
                    path.moveTo(cx - dx * 0.5f, cy - dy)
                    path.lineTo(cx + dx * 0.8f, cy)
                    path.lineTo(cx - dx * 0.5f, cy + dy)
                }
                canvas.drawPath(path, paint)
            }
        }
        chevron.background = createControlGlassBackground(radiusDp = 15f)
        chevron.layoutParams = LinearLayout.LayoutParams(32.dpToPx(), 30.dpToPx()).apply {
            marginEnd = 6.dpToPx()
        }
        chevron.setOnClickListener { onClick() }
        return chevron
    }

    private fun createPlusPillButton(onClick: () -> Unit): View {
        val iconColor = primaryTextColor()
        val strokeW = 2.0f * resources.displayMetrics.density
        val plus = object : View(context) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = iconColor
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = android.graphics.Paint.Cap.ROUND
            }
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                val arm = 6f * resources.displayMetrics.density
                canvas.drawLine(cx - arm, cy, cx + arm, cy, paint)
                canvas.drawLine(cx, cy - arm, cx, cy + arm, paint)
            }
        }
        plus.background = createControlGlassBackground(radiusDp = 15f)
        plus.layoutParams = LinearLayout.LayoutParams(36.dpToPx(), 30.dpToPx()).apply {
            marginStart = 2.dpToPx()
        }
        plus.setOnClickListener { onClick() }
        return plus
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun release() {
        cancelLongPressCheck()
        loadJob?.cancel()
        scope.cancel()
    }
}
