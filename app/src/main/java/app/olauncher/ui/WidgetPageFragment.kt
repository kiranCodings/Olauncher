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
import app.olauncher.helper.WidgetGridMath
import app.olauncher.helper.createDialog
import app.olauncher.helper.dpToPx
import app.olauncher.helper.expandNotificationDrawer
import app.olauncher.helper.hideStatusBar
import app.olauncher.helper.showStatusBar
import app.olauncher.helper.showToast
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

        viewModel.widgetUpdated.observe(viewLifecycleOwner) { updatedPage ->
            if (updatedPage == pageIndex) {
                loadWidgets()
            }
        }
        viewModel.widgetGridChanged.observe(viewLifecycleOwner) {
            binding.widgetGrid.setGridSize(prefs.widgetGridColumns, prefs.widgetGridRows)
            loadWidgets()
        }

        loadWidgets()
    }

    override fun onResume() {
        super.onResume()
        if ((viewModel.currentHomePage.value ?: 0) == pageIndex) {
            if (prefs.showStatusBar) requireActivity().window.showStatusBar()
            else requireActivity().window.hideStatusBar()
        }
    }

    override fun onPause() {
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
            (binding.btnEditDone.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = baseDoneBottom + bars.bottom
                binding.btnEditDone.layoutParams = lp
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
                binding.btnEditDone.isVisible = mode == WidgetGridLayout.EditMode.RESIZE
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

        binding.widgetGrid.setGridSize(prefs.widgetGridColumns, prefs.widgetGridRows)
        binding.widgetGrid.setWidgets(
            newItems = validItems,
            createHostView = { item, info ->
                val view = host.createView(requireContext(), item.appWidgetId, info) as LauncherAppWidgetHostView
                view.setAppWidget(item.appWidgetId, info)
                view
            },
            infoLookup = { id -> manager.getAppWidgetInfo(id) }
        )
        binding.tvEmptyHint.isVisible = validItems.isEmpty()
    }

    private fun showEmptyAreaMenu(x: Float, y: Float) {
        val anchorX = x + binding.widgetGrid.left
        val anchorY = y + binding.widgetGrid.top
        showAnchoredPopup(anchorX, anchorY, configure = { menu ->
            menu.add(Menu.NONE, MENU_ADD_WIDGET, 1, R.string.add_widget)
            menu.add(Menu.NONE, MENU_ADD_PAGE, 2, R.string.add_page)
            if (prefs.widgetPageCount > Constants.MIN_HOME_PAGES) {
                menu.add(Menu.NONE, MENU_REMOVE_PAGE, 3, R.string.remove_page)
            }
            menu.add(Menu.NONE, MENU_SETTINGS, 4, R.string.widget_settings)
        }) { item ->
            when (item.itemId) {
                MENU_ADD_WIDGET -> openWidgetPicker()
                MENU_ADD_PAGE -> addPage()
                MENU_REMOVE_PAGE -> confirmAndRemovePage()
                MENU_SETTINGS -> openSettings()
            }
        }
    }

    private fun showWidgetActionMenu(item: WidgetItem, widgetView: View) {
        val mainActivity = activity as? MainActivity ?: return
        val info = mainActivity.appWidgetManager.getAppWidgetInfo(item.appWidgetId)
        val canResize = info != null && info.resizeMode != AppWidgetProviderInfo.RESIZE_NONE

        val anchorX = if (widgetView.x + widgetView.width / 2f < binding.widgetPageRoot.width / 2f) {
            widgetView.x + 12.dpToPx()
        } else {
            widgetView.x + widgetView.width - 12.dpToPx()
        }
        val anchorY = widgetView.y + widgetView.height / 2f
        showAnchoredPopup(anchorX, anchorY, configure = { menu ->
            menu.add(Menu.NONE, MENU_MOVE_WIDGET, 1, R.string.move_widget)
            if (canResize) {
                menu.add(Menu.NONE, MENU_RESIZE_WIDGET, 2, R.string.resize_widget)
            }
            menu.add(Menu.NONE, MENU_REMOVE_WIDGET, 3, R.string.remove)
        }) { menuItem ->
            when (menuItem.itemId) {
                MENU_MOVE_WIDGET -> binding.widgetGrid.enterMoveMode(item.appWidgetId)
                MENU_RESIZE_WIDGET -> binding.widgetGrid.enterResizeMode(item.appWidgetId)
                MENU_REMOVE_WIDGET -> removeWidget(item.appWidgetId)
            }
        }
    }

    private fun showAnchoredPopup(
        rawX: Float,
        rawY: Float,
        configure: (Menu) -> Unit,
        onItemClick: (android.view.MenuItem) -> Unit,
    ) {
        val safeMargin = 16.dpToPx().toFloat()
        val maxW = (binding.widgetPageRoot.width - safeMargin).coerceAtLeast(safeMargin)
        val maxH = (binding.widgetPageRoot.height - safeMargin).coerceAtLeast(safeMargin)
        val x = rawX.coerceIn(safeMargin, maxW)
        val y = rawY.coerceIn(safeMargin, maxH)
        binding.popupAnchor.x = x
        binding.popupAnchor.y = y

        // Open to the right when anchored on the left half so items never clip off x=0
        val gravity = if (x < binding.widgetPageRoot.width / 2f) Gravity.START else Gravity.END
        PopupMenu(requireContext(), binding.popupAnchor, gravity).apply {
            configure(menu)
            setOnMenuItemClickListener {
                onItemClick(it)
                true
            }
            show()
        }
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
            onWidgetSelected = { providerInfo, colSpan, rowSpan ->
                val slot = WidgetGridMath.findFirstAvailableSlot(
                    items = binding.widgetGrid.getCurrentItems(),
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
        prefs.removeWidgetItem(appWidgetId)
        binding.widgetGrid.removeWidgetView(appWidgetId)
        try {
            mainActivity.appWidgetHost.deleteAppWidgetId(appWidgetId)
        } catch (_: Exception) {
        }
        binding.tvEmptyHint.isVisible = binding.widgetGrid.getCurrentItems().isEmpty()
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
            onAction = { executeRemovePage() }
        ).showRespectingStatusBar()
    }

    private fun executeRemovePage() {
        val mainActivity = activity as? MainActivity ?: return
        val deletedIds = prefs.removePageAndShiftWidgets(pageIndex)
        for (id in deletedIds) {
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
        if (!prefs.lockModeOn) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            binding.lock.performClick()
        } else {
            try {
                deviceManager.lockNow()
            } catch (_: SecurityException) {
                requireContext().showToast(getString(R.string.please_turn_on_double_tap_to_unlock), Toast.LENGTH_LONG)
                openSettings()
            } catch (_: Exception) {
                requireContext().showToast(getString(R.string.launcher_failed_to_lock_device), Toast.LENGTH_LONG)
                prefs.lockModeOn = false
            }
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

        fun newInstance(pageIndex: Int): WidgetPageFragment = WidgetPageFragment().apply {
            arguments = bundleOf(ARG_PAGE_INDEX to pageIndex)
        }
    }
}
