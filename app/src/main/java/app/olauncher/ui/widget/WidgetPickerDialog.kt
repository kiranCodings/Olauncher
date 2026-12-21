package app.olauncher.ui.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.olauncher.R
import app.olauncher.data.Constants
import app.olauncher.databinding.DialogWidgetPickerBinding
import app.olauncher.databinding.ItemWidgetPickerBinding
import app.olauncher.helper.WidgetGridMath
import app.olauncher.helper.createDialog
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.createGlassCardDrawable
import app.olauncher.ui.glass.isLiquidGlassEnabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object WidgetPickerDialog {

    private val previewCache = java.util.concurrent.ConcurrentHashMap<String, Drawable>()

    private sealed class Row {
        data class Header(val appName: String) : Row()
        data class Entry(
            val appName: String,
            val label: String,
            val colSpan: Int,
            val rowSpan: Int,
            var preview: Drawable?,
            val info: AppWidgetProviderInfo,
        ) : Row()
    }

    fun show(
        context: Context,
        appWidgetManager: AppWidgetManager,
        cellWidthDp: Float,
        cellHeightDp: Float,
        cols: Int = Constants.WIDGET_GRID_COLUMNS,
        rows: Int = Constants.WIDGET_GRID_ROWS,
        onWidgetSelected: (AppWidgetProviderInfo, colSpan: Int, rowSpan: Int) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var pickerBinding: DialogWidgetPickerBinding? = null
        val allEntries = mutableListOf<Row.Entry>()
        val displayedRows = mutableListOf<Row>()

        val dialog = context.createDialog(
            title = R.string.add_widget,
            action = R.string.close,
            content = { container ->
                val binding = DialogWidgetPickerBinding.inflate(LayoutInflater.from(container.context), container, false)
                pickerBinding = binding
                binding.root
            }
        )

        val adapter = PickerAdapter(displayedRows, scope) { entry ->
            dialog.dismiss()
            onWidgetSelected(entry.info, entry.colSpan, entry.rowSpan)
        }

        val binding = pickerBinding ?: return
        binding.rvWidgets.layoutManager = LinearLayoutManager(dialog.context)
        binding.rvWidgets.adapter = adapter

        fun applyFilter(query: String) {
            val q = query.trim().lowercase()
            val filtered = if (q.isEmpty()) {
                allEntries
            } else {
                allEntries.filter {
                    it.appName.lowercase().contains(q) || it.label.lowercase().contains(q)
                }
            }
            displayedRows.clear()
            var lastApp: String? = null
            for (entry in filtered) {
                if (entry.appName != lastApp) {
                    displayedRows.add(Row.Header(entry.appName))
                    lastApp = entry.appName
                }
                displayedRows.add(entry)
            }
            adapter.notifyDataSetChanged()
            binding.tvNoWidgets.isVisible = filtered.isEmpty()
        }

        binding.etSearchWidgets.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        dialog.setOnDismissListener { scope.cancel() }
        dialog.showRespectingStatusBar()

        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val density = context.resources.displayMetrics.density
                appWidgetManager.installedProviders.mapNotNull { info ->
                    try {
                        val pkg = info.provider.packageName
                        val appInfo = pm.getApplicationInfo(pkg, 0)
                        val appLabel = pm.getApplicationLabel(appInfo).toString()
                        val widgetLabel = info.loadLabel(pm).ifBlank { appLabel }
                        val (colSpan, rowSpan) = computeDefaultSpan(
                            info,
                            density,
                            cellWidthDp,
                            cellHeightDp,
                            cols,
                            rows
                        )
                        val cached = previewCache[info.provider.flattenToShortString()]
                        Row.Entry(
                            appName = appLabel,
                            label = widgetLabel,
                            colSpan = colSpan,
                            rowSpan = rowSpan,
                            preview = cached,
                            info = info,
                        )
                    } catch (_: Exception) {
                        null
                    }
                }.sortedWith(compareBy({ it.appName.lowercase() }, { it.label.lowercase() }))
            }
            allEntries.clear()
            allEntries.addAll(loaded)
            applyFilter(binding.etSearchWidgets.text?.toString().orEmpty())
        }
    }

    private fun computeDefaultSpan(
        info: AppWidgetProviderInfo,
        density: Float,
        cellWidthDp: Float,
        cellHeightDp: Float,
        cols: Int,
        rows: Int,
    ): Pair<Int, Int> {
        val safeDensity = density.coerceAtLeast(1f)
        val minWidthDp = (info.minWidth / safeDensity).toInt()
        val minHeightDp = (info.minHeight / safeDensity).toInt()
        val (minCols, minRows) = WidgetGridMath.cellSpanForDp(
            minWidthDp, minHeightDp, cellWidthDp, cellHeightDp, cols, rows
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.targetCellWidth > 0 && info.targetCellHeight > 0) {
            // Android's targetCellWidth/Height assume a standard 4x6 launcher grid; scale proportionally
            // when the user chooses a denser grid (e.g. 6x10) and never shrink below minWidth/minHeight.
            val scaledCols = kotlin.math.ceil(info.targetCellWidth * (cols / 4f)).toInt()
            val scaledRows = kotlin.math.ceil(info.targetCellHeight * (rows / 6f)).toInt()
            // Keep square 2x2-style widgets balanced at 3x3 on dense grids so height is never cramped
            val balancedRows = if (info.targetCellWidth == info.targetCellHeight && info.targetCellWidth <= 2) {
                maxOf(scaledCols, minRows)
            } else {
                scaledRows
            }
            return maxOf(scaledCols, minCols).coerceIn(1, cols) to
                maxOf(balancedRows, minRows).coerceIn(1, rows)
        }
        return minCols to minRows
    }

    private class PickerAdapter(
        private val rows: List<Row>,
        private val scope: CoroutineScope,
        private val onClick: (Row.Entry) -> Unit,
    ) : RecyclerView.Adapter<PickerAdapter.ViewHolder>() {

        class ViewHolder(val binding: ItemWidgetPickerBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemWidgetPickerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val row = rows[position]
            val b = holder.binding
            when (row) {
                is Row.Header -> {
                    b.tvAppHeader.isVisible = true
                    b.tvAppHeader.text = row.appName
                    b.widgetRow.isVisible = false
                    b.widgetRow.setOnClickListener(null)
                }

                is Row.Entry -> {
                    b.tvAppHeader.isVisible = false
                    b.widgetRow.isVisible = true
                    b.tvWidgetLabel.text = row.label
                    b.tvWidgetSize.text = b.root.context.getString(R.string.widget_size_format, row.colSpan, row.rowSpan)
                    val key = row.info.provider.flattenToShortString()
                    b.ivPreview.tag = key
                    val cached = row.preview ?: previewCache[key]
                    b.ivPreview.setImageDrawable(cached)
                    if (cached == null) {
                        val ctx = b.root.context.applicationContext
                        val dpi = ctx.resources.displayMetrics.densityDpi
                        scope.launch {
                            val drawable = withContext(Dispatchers.IO) {
                                try {
                                    row.info.loadPreviewImage(ctx, dpi) ?: row.info.loadIcon(ctx, dpi)
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            if (drawable != null) {
                                row.preview = drawable
                                previewCache[key] = drawable
                                if (b.ivPreview.tag == key) {
                                    b.ivPreview.setImageDrawable(drawable)
                                }
                            }
                        }
                    }
                    if (b.root.context.isLiquidGlassEnabled()) {
                        val isDark = b.root.context.isDarkThemeOn()
                        b.widgetRow.background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                            cornerRadius = LiquidGlassTokens.CARD_RADIUS_DP * b.root.resources.displayMetrics.density
                            setColor(
                                if (isDark) android.graphics.Color.argb(38, 255, 255, 255)
                                else android.graphics.Color.argb(120, 255, 255, 255)
                            )
                            setStroke(
                                1.coerceAtLeast((0.75f * b.root.resources.displayMetrics.density).toInt()),
                                if (isDark) android.graphics.Color.argb(36, 255, 255, 255)
                                else android.graphics.Color.argb(40, 0, 0, 0)
                            )
                        }
                    } else {
                        b.widgetRow.setBackgroundResource(R.drawable.rounded_rect_shade_color)
                    }
                    b.widgetRow.setOnClickListener { onClick(row) }
                }
            }
        }

        override fun getItemCount(): Int = rows.size
    }
}
