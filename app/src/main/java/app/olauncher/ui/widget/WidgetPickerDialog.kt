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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object WidgetPickerDialog {

    private sealed class Row {
        data class Header(val appName: String) : Row()
        data class Entry(
            val appName: String,
            val label: String,
            val colSpan: Int,
            val rowSpan: Int,
            val preview: Drawable?,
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

        val adapter = PickerAdapter(displayedRows) { entry ->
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
                val density = context.resources.displayMetrics.densityDpi
                appWidgetManager.installedProviders.mapNotNull { info ->
                    try {
                        val pkg = info.provider.packageName
                        val appInfo = pm.getApplicationInfo(pkg, 0)
                        val appLabel = pm.getApplicationLabel(appInfo).toString()
                        val widgetLabel = info.loadLabel(pm).ifBlank { appLabel }
                        val (colSpan, rowSpan) = computeDefaultSpan(
                            info,
                            context.resources.displayMetrics.density,
                            cellWidthDp,
                            cellHeightDp,
                            cols,
                            rows
                        )
                        val preview = info.loadPreviewImage(context, density) ?: info.loadIcon(context, density)
                        Row.Entry(
                            appName = appLabel,
                            label = widgetLabel,
                            colSpan = colSpan,
                            rowSpan = rowSpan,
                            preview = preview,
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.targetCellWidth > 0 && info.targetCellHeight > 0) {
            return info.targetCellWidth.coerceIn(1, cols) to
                info.targetCellHeight.coerceIn(1, rows)
        }
        val safeDensity = density.coerceAtLeast(1f)
        val minWidthDp = (info.minWidth / safeDensity).toInt()
        val minHeightDp = (info.minHeight / safeDensity).toInt()
        return WidgetGridMath.cellSpanForDp(minWidthDp, minHeightDp, cellWidthDp, cellHeightDp, cols, rows)
    }

    private class PickerAdapter(
        private val rows: List<Row>,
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
                    b.ivPreview.setImageDrawable(row.preview)
                    b.widgetRow.setOnClickListener { onClick(row) }
                }
            }
        }

        override fun getItemCount(): Int = rows.size
    }
}
