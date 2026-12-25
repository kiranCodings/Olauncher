package app.olauncher.helper

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.CalendarContract
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.olauncher.R
import app.olauncher.data.Prefs
import java.util.Calendar
import java.util.TimeZone

data class CalendarAccountInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val color: Int,
    val isVisible: Boolean,
)

data class CalendarEventItem(
    val eventId: Long,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val color: Int,
)

data class AgendaDayGroup(
    val dayStartMillis: Long,
    val events: List<CalendarEventItem>,
)

object CalendarRepository {

    private val DEFAULT_EVENT_COLOR = Color.rgb(66, 133, 244)

    fun hasPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** Returns all device calendars sorted by account name then display name. */
    fun loadAvailableCalendars(context: Context): List<CalendarAccountInfo> {
        if (!hasPermission(context)) return emptyList()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.VISIBLE,
        )
        val result = mutableListOf<CalendarAccountInfo>()
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val nameIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val acctIdx = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
                val visIdx = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)
                while (cursor.moveToNext()) {
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val displayName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().ifBlank { "Calendar" } else "Calendar"
                    val accountName = if (acctIdx >= 0) cursor.getString(acctIdx).orEmpty() else ""
                    val rawColor = if (colorIdx >= 0) cursor.getInt(colorIdx) else 0
                    val color = if (rawColor != 0) rawColor else DEFAULT_EVENT_COLOR
                    val visible = visIdx < 0 || cursor.getInt(visIdx) == 1
                    result.add(CalendarAccountInfo(id, displayName, accountName, color, visible))
                }
            }
        } catch (_: Exception) {
        }
        return result.sortedWith(compareBy({ it.accountName.lowercase() }, { it.displayName.lowercase() }))
    }

    /** Multi-select Liquid Glass dialog to choose which Gmail/calendars feed the widgets. */
    fun showCalendarFilterDialog(context: Context, onApplied: () -> Unit) {
        val prefs = Prefs(context)
        val calendars = loadAvailableCalendars(context)
        val savedIds = prefs.selectedCalendarIds
        val checkedIds = mutableSetOf<String>()
        if (savedIds.isEmpty()) {
            // Default to calendars currently marked visible in Google Calendar
            calendars.filter { it.isVisible }.forEach { checkedIds.add(it.id.toString()) }
        } else {
            checkedIds.addAll(savedIds)
        }

        context.createDialog(
            title = R.string.calendars,
            action = R.string.apply,
            neutral = android.R.string.cancel,
            onAction = {
                prefs.selectedCalendarIds = checkedIds.toSet()
                onApplied()
            },
            content = { container ->
                if (calendars.isEmpty()) {
                    return@createDialog TextView(container.context).apply {
                        text = container.context.getString(R.string.no_calendars_found)
                        setTextColor(Color.argb(200, 255, 255, 255))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setPadding(0, 12.dpToPx(), 0, 12.dpToPx())
                    }
                }
                val scroll = ScrollView(container.context).apply {
                    isVerticalScrollBarEnabled = false
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                val list = LinearLayout(container.context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                for (cal in calendars) {
                    val row = LinearLayout(container.context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(4.dpToPx(), 8.dpToPx(), 4.dpToPx(), 8.dpToPx())
                    }
                    val dot = View(container.context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(cal.color)
                        }
                    }
                    row.addView(
                        dot,
                        LinearLayout.LayoutParams(10.dpToPx(), 10.dpToPx()).apply {
                            marginEnd = 10.dpToPx()
                        }
                    )
                    val textCol = LinearLayout(container.context).apply { orientation = LinearLayout.VERTICAL }
                    textCol.addView(
                        TextView(container.context).apply {
                            text = cal.displayName
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            setTypeface(typeface, Typeface.BOLD)
                            setTextColor(Color.WHITE)
                        }
                    )
                    if (cal.accountName.isNotBlank()) {
                        textCol.addView(
                            TextView(container.context).apply {
                                text = cal.accountName
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                                setTextColor(Color.argb(175, 255, 255, 255))
                            }
                        )
                    }
                    row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val cb = CheckBox(container.context).apply {
                        isChecked = cal.id.toString() in checkedIds
                        setOnCheckedChangeListener { _, isChecked ->
                            if (isChecked) checkedIds.add(cal.id.toString())
                            else checkedIds.remove(cal.id.toString())
                        }
                    }
                    row.setOnClickListener { cb.isChecked = !cb.isChecked }
                    row.addView(cb)
                    list.addView(
                        row,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    )
                }
                scroll.addView(list)
                scroll
            }
        ).showRespectingStatusBar()
    }

    /**
     * Queries events overlapping the specified local calendar month and groups them by
     * day-of-month (1..31). Safe to call from Dispatchers.IO.
     */
    fun loadMonthEvents(context: Context, year: Int, month: Int): Map<Int, List<CalendarEventItem>> {
        if (!hasPermission(context)) return emptyMap()
        val cal = Calendar.getInstance().apply {
            clear()
            set(year, month, 1, 0, 0, 0)
        }
        val monthStart = cal.timeInMillis
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val monthEndCal = Calendar.getInstance().apply {
            clear()
            set(year, month, daysInMonth, 23, 59, 59)
            set(Calendar.MILLISECOND, 999)
        }
        val monthEnd = monthEndCal.timeInMillis

        val events = queryInstances(context, monthStart, monthEnd)
        val result = mutableMapOf<Int, MutableList<CalendarEventItem>>()

        val dayStartCal = Calendar.getInstance()
        val dayEndCal = Calendar.getInstance()
        for (day in 1..daysInMonth) {
            dayStartCal.clear()
            dayStartCal.set(year, month, day, 0, 0, 0)
            val dStart = dayStartCal.timeInMillis
            dayEndCal.clear()
            dayEndCal.set(year, month, day, 23, 59, 59)
            dayEndCal.set(Calendar.MILLISECOND, 999)
            val dEnd = dayEndCal.timeInMillis

            for (ev in events) {
                val (adjStart, adjEnd) = adjustedBounds(ev)
                if (adjStart <= dEnd && adjEnd >= dStart) {
                    result.getOrPut(day) { mutableListOf() }.add(ev)
                }
            }
        }
        return result
    }

    /**
     * Queries upcoming events for the next [daysAhead] days grouped by local day.
     * Always includes today as the first entry so the widget can show "Nothing scheduled".
     */
    fun loadUpcomingAgenda(context: Context, daysAhead: Int = 30): List<AgendaDayGroup> {
        if (!hasPermission(context)) return emptyList()
        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val rangeStart = startCal.timeInMillis
        val endCal = (startCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, daysAhead)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        val events = queryInstances(context, rangeStart, endCal.timeInMillis)
        val groups = mutableListOf<AgendaDayGroup>()

        for (offset in 0..daysAhead) {
            val dCal = (startCal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, offset)
            }
            val dStart = dCal.timeInMillis
            val dEnd = dStart + 86_400_000L - 1L
            val dayEvents = events.filter { ev ->
                val (adjStart, adjEnd) = adjustedBounds(ev)
                adjStart <= dEnd && adjEnd >= dStart
            }
            if (offset == 0 || dayEvents.isNotEmpty()) {
                groups.add(AgendaDayGroup(dStart, dayEvents))
            }
        }
        return groups
    }

    private fun queryInstances(context: Context, beginMillis: Long, endMillis: Long): List<CalendarEventItem> {
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, beginMillis - 86_400_000L)
        ContentUris.appendId(builder, endMillis + 86_400_000L)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.CALENDAR_ID,
        )
        val selectedIds = Prefs(context).selectedCalendarIds
        val selection = if (selectedIds.isNotEmpty()) {
            val placeholders = selectedIds.joinToString(",") { "?" }
            "${CalendarContract.Instances.CALENDAR_ID} IN ($placeholders)"
        } else {
            "${CalendarContract.Instances.VISIBLE} = 1"
        }
        val selectionArgs = if (selectedIds.isNotEmpty()) selectedIds.toTypedArray() else null
        val sortOrder = "${CalendarContract.Instances.ALL_DAY} DESC, ${CalendarContract.Instances.BEGIN} ASC"
        val items = mutableListOf<CalendarEventItem>()
        val seenKeys = HashSet<Triple<String, Long, Boolean>>()
        try {
            context.contentResolver.query(builder.build(), projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endIdx = cursor.getColumnIndex(CalendarContract.Instances.END)
                val allDayIdx = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)

                while (cursor.moveToNext()) {
                    val eventId = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val title = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty().ifBlank { "(No title)" } else "(No title)"
                    val start = if (beginIdx >= 0) cursor.getLong(beginIdx) else continue
                    val end = if (endIdx >= 0) cursor.getLong(endIdx).coerceAtLeast(start) else start
                    val allDay = allDayIdx >= 0 && cursor.getInt(allDayIdx) == 1
                    // Deduplicate identical events (e.g., same holiday across multiple Gmail accounts)
                    val dedupKey = Triple(title.trim().lowercase(), start, allDay)
                    if (!seenKeys.add(dedupKey)) continue
                    val rawColor = if (colorIdx >= 0) cursor.getInt(colorIdx) else 0
                    val color = if (rawColor != 0) rawColor else DEFAULT_EVENT_COLOR
                    items.add(CalendarEventItem(eventId, title, start, end, allDay, color))
                }
            }
        } catch (_: Exception) {
        }
        return items
    }

    /**
     * All-day events are stored in UTC midnight-to-midnight; shift into local timezone so
     * they never bleed into the previous or next day.
     */
    private fun adjustedBounds(ev: CalendarEventItem): Pair<Long, Long> {
        if (!ev.allDay) return ev.startMillis to ev.endMillis
        val tz = TimeZone.getDefault()
        val offset = tz.getOffset(ev.startMillis)
        val localStart = ev.startMillis - offset
        val localEnd = (ev.endMillis - offset - 1L).coerceAtLeast(localStart)
        return localStart to localEnd
    }

    fun openEvent(context: Context, eventId: Long, startMillis: Long) {
        try {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = uri
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun openDay(context: Context, dayMillis: Long) {
        try {
            val builder = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
            ContentUris.appendId(builder, dayMillis)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = builder.build()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun openNewEvent(context: Context, beginMillis: Long? = null) {
        try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                if (beginMillis != null) {
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }
}
