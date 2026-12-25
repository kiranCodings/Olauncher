package app.olauncher.ui

import android.app.admin.DevicePolicyManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.fragment.findNavController
import app.olauncher.MainActivity
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.data.WidgetItem
import app.olauncher.databinding.FragmentWidgetPageBinding
import app.olauncher.helper.TimeoutLockHelper
import app.olauncher.helper.WidgetGridMath
import app.olauncher.helper.createDialog
import app.olauncher.helper.dpToPx
import app.olauncher.helper.expandNotificationDrawer
import app.olauncher.helper.hideStatusBar
import app.olauncher.helper.showStatusBar
import app.olauncher.helper.showToast
import app.olauncher.ui.glass.GlassMenuItem
import app.olauncher.ui.glass.GlassPopupMenu
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.isLiquidGlassEnabled
import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import app.olauncher.ui.widget.GlassCalendarWidgetView
import app.olauncher.ui.widget.GlassMusicWidgetView
import app.olauncher.ui.widget.GlassTimerWidgetView
import app.olauncher.ui.widget.LauncherAppWidgetHostView
import app.olauncher.ui.widget.WidgetGridLayout
import app.olauncher.ui.widget.WidgetPickerDialog

class WidgetPageFragment : BaseFragment() {

    private lateinit var prefs: Prefs
    private lateinit var viewModel: MainViewModel
    private lateinit var deviceManager: DevicePolicyManager

    private var _binding: FragmentWidgetPageBinding? = null
    private val binding get() = _binding!!

    private var pageIndex: Int = 1

    private val requestCalendarPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            binding.widgetGrid.refreshBuiltInWidgets()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pageIndex = arguments?.getInt(ARG_PAGE_INDEX, 1) ?: 1
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentWidgetPageBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        viewModel = ViewModelProvider(requireActivity())[MainViewModel::class.java]
        deviceManager = requireContext().getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

        applyInsets()
        setupGridCallbacks()
        binding.lock.setOnClickListener { }
        binding.btnEditDone.setOnClickListener { binding.widgetGrid.exitEditMode() }

        viewModel.widgetUpdated.observe(viewLifecycleOwner) { (updatedPage, _) ->
            if (updatedPage == pageIndex) {
                loadWidgets()
            }
        }
        viewModel.widgetGridChanged.observe(viewLifecycleOwner) {
            binding.widgetGrid.setGridSize(prefs.widgetGridColumns, prefs.widgetGridRows)
            loadWidgets()
        }
        viewModel.glassConfigChanged.observe(viewLifecycleOwner) {
            applyGlassStyling()
            binding.widgetGrid.refreshBuiltInWidgets()
        }
        viewModel.isHomePagerScrolling.observe(viewLifecycleOwner) { scrolling ->
            if (scrolling) binding.widgetGrid.cancelPendingGestures()
        }

        applyGlassStyling()
        loadWidgets()
    }

    private fun applyGlassStyling() {
        val glassOn = requireContext().isLiquidGlassEnabled()
        val backdrop = activity?.findViewById<View>(android.R.id.content)
        binding.btnEditDoneGlass.apply {
            glassEnabled = glassOn
            cornerRadiusDp = LiquidGlassTokens.PILL_RADIUS_DP
            enablePressBulge = glassOn
            setBackdropSource(if (glassOn) backdrop else null)
        }
        binding.btnEditDone.background = if (glassOn) null else requireContext().getDrawable(R.drawable.rounded_primary_gradient)
        binding.emptyHintGlass.apply {
            glassEnabled = glassOn
            cornerRadiusDp = LiquidGlassTokens.PILL_RADIUS_DP
            setBackdropSource(if (glassOn) backdrop else null)
        }
        binding.tvEmptyHint.alpha = if (glassOn) 0.92f else 0.55f
    }

    override fun onResume() {
        super.onResume()
        binding.widgetGrid.refreshBuiltInWidgets()
        if ((viewModel.currentHomePage.value ?: 0) == pageIndex) {
            if (prefs.showStatusBar) requireActivity().window.showStatusBar()
            else requireActivity().window.hideStatusBar()
        }
    }

    override fun onPause() {
        binding.widgetGrid.cancelPendingGestures()
        binding.widgetGrid.exitEditMode()
        super.onPause()
    }

    private fun applyInsets() {
        val baseH = 12.dpToPx()
        val baseTop = 16.dpToPx()
        val baseBottom = 32.dpToPx()
        val baseDoneBottom = 40.dpToPx()
        ViewCompat.setOnApplyWindowInsetsListener(binding.widgetPageRoot) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.widgetGrid.setPadding(baseH + bars.left, baseTop + bars.top, baseH + bars.right, baseBottom + bars.bottom)
            (binding.btnEditDoneGlass.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = baseDoneBottom + bars.bottom
                binding.btnEditDoneGlass.layoutParams = lp
            }
            insets
        }
    }

    private fun setupGridCallbacks() {
        binding.widgetGrid.apply {
            onEmptyLongPress = { x, y -> showEmptyAreaMenu(x, y) }
            onEmptySwipeUp = { openAppDrawer() }
            onEmptySwipeDown = { expandNotificationDrawer(requireContext()) }
            onEmptyDoubleTap = { handleDoubleTapLock() }
            onWidgetLongPress = { item, widgetView -> showWidgetActionMenu(item, widgetView) }
            onWidgetChanged = { updated -> prefs.upsertWidgetItem(updated) }
            onEditModeChanged = { mode ->
                val editing = mode != WidgetGridLayout.EditMode.NONE
                viewModel.widgetPagerScrollEnabled.value = !editing
                binding.btnEditDoneGlass.isVisible = mode == WidgetGridLayout.EditMode.RESIZE
            }
        }
    }

    private fun loadWidgets() {
        val mainActivity = activity as? MainActivity ?: return
        val host = mainActivity.appWidgetHost
        val manager = mainActivity.appWidgetManager

        val stored = prefs.getWidgetsForPage(pageIndex)
        val validItems = mutableListOf<WidgetItem>()
        for (item in stored) {
            if (item.isBuiltIn) {
                validItems.add(item)
                continue
            }
            val info = manager.getAppWidgetInfo(item.appWidgetId)
            if (info == null) {
                prefs.removeWidgetItem(item.appWidgetId)
                try {
                    host.deleteAppWidgetId(item.appWidgetId)
                } catch (_: Exception) {
                }
            } else {
                validItems.add(item)
            }
        }

        val cols = prefs.widgetGridColumns
        val rows = prefs.widgetGridRows
        val hasMeasuredSize = binding.widgetGrid.width > 0 && binding.widgetGrid.height > 0
        val sizedItems = if (hasMeasuredSize) {
            val (cellWDp, cellHDp) = binding.widgetGrid.getCellSizeDp()
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            validItems.map { item ->
                if (item.isBuiltIn) return@map item
                val info = manager.getAppWidgetInfo(item.appWidgetId) ?: return@map item
                val minWDp = (info.minWidth / density).toInt()
                val minHDp = (info.minHeight / density).toInt()
                val (minCols, minRows) = WidgetGridMath.cellSpanForDp(minWDp, minHDp, cellWDp, cellHDp, cols, rows)
                val targetRows = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    info.targetCellWidth == info.targetCellHeight &&
                    info.targetCellWidth in 1..2 &&
                    cols >= 6
                ) {
                    maxOf(minRows, kotlin.math.ceil(info.targetCellWidth * (cols / 4f)).toInt())
                } else {
                    minRows
                }
                if (item.colSpan < minCols || item.rowSpan < targetRows) {
                    item.copy(
                        colSpan = maxOf(item.colSpan, minCols).coerceIn(1, cols),
                        rowSpan = maxOf(item.rowSpan, targetRows).coerceIn(1, rows)
                    )
                } else {
                    item
                }
            }
        } else {
            if (validItems.isNotEmpty()) {
                binding.widgetGrid.post { if (_binding != null) loadWidgets() }
            }
            validItems
        }
        val reflowed = WidgetGridMath.reflowWidgetsForGrid(sizedItems, cols, rows)
        if (reflowed != validItems) {
            reflowed.forEach { prefs.upsertWidgetItem(it) }
        }

        binding.widgetGrid.setGridSize(cols, rows)
        binding.widgetGrid.setWidgets(
            newItems = reflowed,
            createHostView = { item, info ->
                host.createView(mainActivity.applicationContext, item.appWidgetId, info) as LauncherAppWidgetHostView
            },
            infoLookup = { id -> manager.getAppWidgetInfo(id) },
            createBuiltInView = { item ->
                when (item.builtInType) {
                    Constants.WIDGET_TYPE_GLASS_TIMER -> GlassTimerWidgetView(
                        context = requireContext(),
                        widgetId = item.appWidgetId,
                    )
                    Constants.WIDGET_TYPE_GLASS_MUSIC,
                    Constants.WIDGET_TYPE_GLASS_MUSIC_ORB,
                    Constants.WIDGET_TYPE_GLASS_MUSIC_BAR,
                    Constants.WIDGET_TYPE_GLASS_MUSIC_SPLIT -> GlassMusicWidgetView(
                        context = requireContext(),
                        widgetId = item.appWidgetId,
                        widgetType = item.builtInType.orEmpty(),
                    )
                    else -> GlassCalendarWidgetView(
                        context = requireContext(),
                        widgetId = item.appWidgetId,
                        widgetType = item.builtInType.orEmpty(),
                        onRequestCalendarPermission = {
                            requestCalendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                        },
                    )
                }
            }
        )
        binding.emptyHintGlass.isVisible = reflowed.isEmpty()
    }

    private fun showEmptyAreaMenu(x: Float, y: Float) {
        if (viewModel.currentHomePage.value != pageIndex) return
        if (viewModel.isHomePagerScrolling.value == true) return
        val pageLoc = IntArray(2)
        binding.widgetPageRoot.getLocationOnScreen(pageLoc)
        if (kotlin.math.abs(pageLoc[0]) > 4) return
        val items = buildList {
            add(GlassMenuItem(MENU_ADD_WIDGET, getString(R.string.add_widget)))
            add(GlassMenuItem(MENU_ADD_PAGE, getString(R.string.add_page)))
            if (prefs.widgetPageCount > Constants.MIN_HOME_PAGES) {
                add(GlassMenuItem(MENU_REMOVE_PAGE, getString(R.string.remove_page), destructive = true))
            }
            add(GlassMenuItem(MENU_SETTINGS, getString(R.string.widget_settings)))
        }
        showGlassMenu(x + binding.widgetGrid.left, y + binding.widgetGrid.top, items) { id ->
            when (id) {
                MENU_ADD_WIDGET -> openWidgetPicker()
                MENU_ADD_PAGE -> addPage()
                MENU_REMOVE_PAGE -> confirmAndRemovePage()
                MENU_SETTINGS -> openSettings()
            }
        }
    }

    private fun showWidgetActionMenu(item: WidgetItem, widgetView: View) {
        if (viewModel.currentHomePage.value != pageIndex) return
        if (viewModel.isHomePagerScrolling.value == true) return
        val pageLoc = IntArray(2)
        binding.widgetPageRoot.getLocationOnScreen(pageLoc)
        if (kotlin.math.abs(pageLoc[0]) > 4) return
        val mainActivity = activity as? MainActivity ?: return
        val info = if (item.isBuiltIn) null else mainActivity.appWidgetManager.getAppWidgetInfo(item.appWidgetId)
        val canResize = item.isBuiltIn || (info != null && info.resizeMode != AppWidgetProviderInfo.RESIZE_NONE)

        val anchorX = if (widgetView.x + widgetView.width / 2f < binding.widgetPageRoot.width / 2f) {
            widgetView.x + 12.dpToPx()
        } else {
            widgetView.x + widgetView.width - 12.dpToPx()
        }
        val anchorY = widgetView.y + widgetView.height / 2f
        val isCalendar = item.builtInType == Constants.WIDGET_TYPE_GLASS_CALENDAR_MONTH ||
            item.builtInType == Constants.WIDGET_TYPE_GLASS_CALENDAR_AGENDA
        val items = buildList {
            if (isCalendar) {
                add(GlassMenuItem(MENU_CALENDARS, getString(R.string.calendars)))
            }
            add(GlassMenuItem(MENU_MOVE_WIDGET, getString(R.string.move_widget)))
            if (canResize) {
                add(GlassMenuItem(MENU_RESIZE_WIDGET, getString(R.string.resize_widget)))
            }
            add(GlassMenuItem(MENU_REMOVE_WIDGET, getString(R.string.remove), destructive = true))
        }
        showGlassMenu(anchorX, anchorY, items) { id ->
            when (id) {
                MENU_CALENDARS -> {
                    app.olauncher.helper.CalendarRepository.showCalendarFilterDialog(requireContext()) {
                        binding.widgetGrid.refreshBuiltInWidgets()
                    }
                }
                MENU_MOVE_WIDGET -> binding.widgetGrid.enterMoveMode(item.appWidgetId)
                MENU_RESIZE_WIDGET -> binding.widgetGrid.enterResizeMode(item.appWidgetId)
                MENU_REMOVE_WIDGET -> removeWidget(item.appWidgetId)
            }
        }
    }

    private fun showGlassMenu(
        rawX: Float,
        rawY: Float,
        items: List<GlassMenuItem>,
        onItemClick: (Int) -> Unit,
    ) {
        val loc = IntArray(2)
        binding.widgetPageRoot.getLocationOnScreen(loc)
        val screenX = loc[0] + rawX
        val screenY = loc[1] + rawY
        val preferStart = rawX < binding.widgetPageRoot.width / 2f
        binding.popupAnchor.x = rawX.coerceIn(0f, (binding.widgetPageRoot.width - 1).coerceAtLeast(0).toFloat())
        binding.popupAnchor.y = rawY.coerceIn(0f, (binding.widgetPageRoot.height - 1).coerceAtLeast(0).toFloat())
        GlassPopupMenu.show(
            context = requireContext(),
            anchor = binding.popupAnchor,
            items = items,
            backdropSource = activity?.findViewById(android.R.id.content),
            preferStart = preferStart,
            screenX = screenX,
            screenY = screenY,
            onItemClick = onItemClick,
        )
    }

    private fun openWidgetPicker() {
        val mainActivity = activity as? MainActivity ?: return
        val (cellWDp, cellHDp) = binding.widgetGrid.getCellSizeDp()
        val cols = prefs.widgetGridColumns
        val rows = prefs.widgetGridRows
        WidgetPickerDialog.show(
            context = requireContext(),
            appWidgetManager = mainActivity.appWidgetManager,
            cellWidthDp = cellWDp,
            cellHeightDp = cellHDp,
            cols = cols,
            rows = rows,
            onBuiltInWidgetSelected = { builtInType, colSpan, rowSpan ->
                val slot = WidgetGridMath.findFirstAvailableSlot(
                    items = prefs.getWidgetsForPage(pageIndex),
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    cols = cols,
                    rows = rows
                )
                if (slot == null) {
                    requireContext().showToast(R.string.no_space_on_page)
                    return@show
                }
                val newItem = WidgetItem(
                    appWidgetId = prefs.nextBuiltInWidgetId(),
                    pageIndex = pageIndex,
                    col = slot.first,
                    row = slot.second,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    builtInType = builtInType,
                )
                prefs.upsertWidgetItem(newItem)
                loadWidgets()
            },
            onWidgetSelected = { providerInfo, colSpan, rowSpan ->
                val slot = WidgetGridMath.findFirstAvailableSlot(
                    items = prefs.getWidgetsForPage(pageIndex),
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    cols = cols,
                    rows = rows
                )
                if (slot == null) {
                    requireContext().showToast(R.string.no_space_on_page)
                    return@show
                }
                viewModel.startAddWidget(
                    activity = mainActivity,
                    providerInfo = providerInfo,
                    pageIndex = pageIndex,
                    col = slot.first,
                    row = slot.second,
                    colSpan = colSpan,
                    rowSpan = rowSpan
                )
            }
        )
    }

    private fun removeWidget(appWidgetId: Int) {
        val mainActivity = activity as? MainActivity ?: return
        val isBuiltIn = prefs.getWidgetItems().find { it.appWidgetId == appWidgetId }?.isBuiltIn == true
        prefs.removeWidgetItem(appWidgetId)
        binding.widgetGrid.removeWidgetView(appWidgetId)
        if (!isBuiltIn) {
            try {
                mainActivity.appWidgetHost.deleteAppWidgetId(appWidgetId)
            } catch (_: Exception) {
            }
        }
        binding.emptyHintGlass.isVisible = binding.widgetGrid.getCurrentItems().isEmpty()
    }

    private fun addPage() {
        val newCount = prefs.widgetPageCount + 1
        prefs.widgetPageCount = newCount
        viewModel.widgetPagesChanged.value = newCount - 1
    }

    private fun confirmAndRemovePage() {
        val hasWidgets = prefs.getWidgetsForPage(pageIndex).isNotEmpty()
        if (!hasWidgets) {
            executeRemovePage()
            return
        }
        requireContext().createDialog(
            title = R.string.remove_page,
            message = R.string.remove_page_confirm,
            action = R.string.remove,
            destructiveAction = true,
            onAction = { executeRemovePage() }
        ).showRespectingStatusBar()
    }

    private fun executeRemovePage() {
        val mainActivity = activity as? MainActivity ?: return
        val deletedIds = prefs.removePageAndShiftWidgets(pageIndex)
        for (id in deletedIds) {
            if (id < 0) continue
            try {
                mainActivity.appWidgetHost.deleteAppWidgetId(id)
            } catch (_: Exception) {
            }
        }
        val target = (pageIndex - 1).coerceAtLeast(1)
            .coerceAtMost(prefs.widgetPageCount - 1)
        viewModel.widgetPagesChanged.value = target
    }

    private fun openAppDrawer() {
        viewModel.getAppList(false)
        try {
            findNavController().navigate(
                R.id.action_mainFragment_to_appListFragment,
                bundleOf(
                    Constants.Key.FLAG to Constants.FLAG_LAUNCH_APP,
                    Constants.Key.RENAME to false
                )
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun openSettings() {
        try {
            findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
            viewModel.firstOpen(false)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun handleDoubleTapLock() {
        when (prefs.lockMethod) {
            Constants.LOCK_METHOD_TIMEOUT -> {
                if (!TimeoutLockHelper.lock(requireActivity())) {
                    requireContext().showToast(getString(R.string.please_turn_on_double_tap_to_unlock), Toast.LENGTH_LONG)
                    openSettings()
                }
            }
            Constants.LOCK_METHOD_DEVICE_ADMIN -> {
                try {
                    deviceManager.lockNow()
                } catch (_: SecurityException) {
                    requireContext().showToast(getString(R.string.please_turn_on_double_tap_to_unlock), Toast.LENGTH_LONG)
                    openSettings()
                } catch (_: Exception) {
                    requireContext().showToast(getString(R.string.launcher_failed_to_lock_device), Toast.LENGTH_LONG)
                    prefs.lockMethod = Constants.LOCK_METHOD_OFF
                }
            }
            else -> return
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_PAGE_INDEX = "page_index"

        private const val MENU_ADD_WIDGET = 1
        private const val MENU_ADD_PAGE = 2
        private const val MENU_REMOVE_PAGE = 3
        private const val MENU_SETTINGS = 4
        private const val MENU_MOVE_WIDGET = 10
        private const val MENU_RESIZE_WIDGET = 11
        private const val MENU_REMOVE_WIDGET = 12
        private const val MENU_CALENDARS = 13

        fun newInstance(pageIndex: Int): WidgetPageFragment = WidgetPageFragment().apply {
            arguments = bundleOf(ARG_PAGE_INDEX to pageIndex)
        }
    }
}
