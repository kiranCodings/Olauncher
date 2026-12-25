package app.olauncher.ui

import android.app.admin.DevicePolicyManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.PopupMenu
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.fragment.findNavController
import app.olauncher.MainActivity
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.data.WidgetItem
import app.olauncher.databinding.FragmentHomeBinding
import app.olauncher.helper.WidgetGridMath
import app.olauncher.helper.TimeoutLockHelper
import app.olauncher.helper.dpToPx
import app.olauncher.helper.expandNotificationDrawer
import app.olauncher.helper.getChangedAppTheme
import app.olauncher.helper.getUserHandleFromString
import app.olauncher.helper.isPackageInstalled
import app.olauncher.helper.openAlarmApp
import app.olauncher.helper.openCalendar
import app.olauncher.helper.openCameraApp
import app.olauncher.helper.openDialerApp
import app.olauncher.helper.setPlainWallpaperByTheme
import app.olauncher.helper.showToast
import app.olauncher.listener.OnSwipeTouchListener
import app.olauncher.listener.ViewSwipeTouchListener
import app.olauncher.ui.glass.GlassMenuItem
import app.olauncher.ui.glass.GlassPopupMenu
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.isLiquidGlassEnabled
import app.olauncher.ui.widget.LauncherAppWidgetHostView
import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import app.olauncher.ui.widget.GlassCalendarWidgetView
import app.olauncher.ui.widget.GlassMusicWidgetView
import app.olauncher.ui.widget.GlassTimerWidgetView
import app.olauncher.ui.widget.WidgetGridLayout
import app.olauncher.ui.widget.WidgetPickerDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeFragment : BaseFragment(), View.OnClickListener, View.OnLongClickListener {

    private lateinit var prefs: Prefs
    private lateinit var viewModel: MainViewModel
    private lateinit var deviceManager: DevicePolicyManager

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val requestCalendarPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            binding.homeWidgetGrid.refreshBuiltInWidgets()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        viewModel = activity?.run {
            ViewModelProvider(this)[MainViewModel::class.java]
        } ?: throw Exception("Invalid Activity")

        deviceManager = context?.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

        initObservers()
        setHomeAlignment(prefs.homeAlignment)
        initSwipeTouchListener()
        initClickListeners()
        initHomeWidgetGrid()
    }

    override fun onPause() {
        binding.homeWidgetGrid.cancelPendingGestures()
        binding.homeWidgetGrid.exitEditMode()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        binding.homeWidgetGrid.refreshBuiltInWidgets()
        populateHomeScreen(false)
        viewModel.isOlauncherDefault()
        if ((viewModel.currentHomePage.value ?: 0) == 0) {
            if (prefs.showStatusBar) showStatusBar()
            else hideStatusBar()
        }
    }

    override fun onClick(view: View) {
        when (view.id) {
            R.id.lock -> {}
            // Home button for recents feature disabled
            // R.id.recents -> {}
            R.id.clock -> openClockApp()
            R.id.date -> openCalendarApp()
            R.id.setDefaultLauncher -> viewModel.resetLauncherLiveData.call()

            else -> {
                try { // Launch app
                    val appLocation = view.tag.toString().toInt()
                    homeAppClicked(appLocation)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private fun openClockApp() {
        if (prefs.clockAppPackage.isBlank())
            openAlarmApp(requireContext())
        else
            launchApp(
                "Clock",
                prefs.clockAppPackage,
                prefs.clockAppClassName,
                prefs.clockAppUser
            )
    }

    private fun openCalendarApp() {
        if (prefs.calendarAppPackage.isBlank())
            openCalendar(requireContext())
        else
            launchApp(
                "Calendar",
                prefs.calendarAppPackage,
                prefs.calendarAppClassName,
                prefs.calendarAppUser
            )
    }

    override fun onLongClick(view: View): Boolean {
        when (view.id) {
            R.id.homeApp1 -> showAppList(Constants.FLAG_SET_HOME_APP_1, prefs.appName1.isNotEmpty(), true)
            R.id.homeApp2 -> showAppList(Constants.FLAG_SET_HOME_APP_2, prefs.appName2.isNotEmpty(), true)
            R.id.homeApp3 -> showAppList(Constants.FLAG_SET_HOME_APP_3, prefs.appName3.isNotEmpty(), true)
            R.id.homeApp4 -> showAppList(Constants.FLAG_SET_HOME_APP_4, prefs.appName4.isNotEmpty(), true)
            R.id.homeApp5 -> showAppList(Constants.FLAG_SET_HOME_APP_5, prefs.appName5.isNotEmpty(), true)
            R.id.homeApp6 -> showAppList(Constants.FLAG_SET_HOME_APP_6, prefs.appName6.isNotEmpty(), true)
            R.id.homeApp7 -> showAppList(Constants.FLAG_SET_HOME_APP_7, prefs.appName7.isNotEmpty(), true)
            R.id.homeApp8 -> showAppList(Constants.FLAG_SET_HOME_APP_8, prefs.appName8.isNotEmpty(), true)
            R.id.clock -> {
                showAppList(Constants.FLAG_SET_CLOCK_APP)
                prefs.clockAppPackage = ""
                prefs.clockAppClassName = ""
                prefs.clockAppUser = ""
            }

            R.id.date -> {
                showAppList(Constants.FLAG_SET_CALENDAR_APP)
                prefs.calendarAppPackage = ""
                prefs.calendarAppClassName = ""
                prefs.calendarAppUser = ""
            }

            R.id.setDefaultLauncher -> {
                prefs.hideSetDefaultLauncher = true
                binding.setDefaultLauncher.visibility = View.GONE
                if (viewModel.isOlauncherDefault.value != true) {
                    requireContext().showToast(R.string.set_as_default_launcher)
                    findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
                }
            }
        }
        return true
    }

    private fun initObservers() {
        if (prefs.firstSettingsOpen) {
            binding.firstRunTips.visibility = View.VISIBLE
            binding.setDefaultLauncher.visibility = View.GONE
        } else binding.firstRunTips.visibility = View.GONE

        viewModel.refreshHome.observe(viewLifecycleOwner) {
            populateHomeScreen(it)
        }
        viewModel.isOlauncherDefault.observe(viewLifecycleOwner, Observer {
            if (it != true) {
                prefs.homeBottomAlignment = false
                setHomeAlignment()
            }
            if (binding.firstRunTips.isVisible) return@Observer
            binding.setDefaultLauncher.isVisible = it.not() && prefs.hideSetDefaultLauncher.not()
        })
        viewModel.homeAppAlignment.observe(viewLifecycleOwner) {
            setHomeAlignment(it)
        }
        viewModel.toggleDateTime.observe(viewLifecycleOwner) {
            populateDateTime()
        }
        viewModel.triggerSwipeRightOnHome.observe(viewLifecycleOwner) {
            if ((viewModel.currentHomePage.value ?: 0) == 0) openSwipeRightApp()
        }
        viewModel.widgetUpdated.observe(viewLifecycleOwner) { (updatedPage, _) ->
            if (updatedPage == 0) loadHomeWidgets()
        }
        viewModel.widgetGridChanged.observe(viewLifecycleOwner) {
            binding.homeWidgetGrid.setGridSize(prefs.widgetGridColumns, prefs.widgetGridRows)
            updateHomeBlockedCells()
            loadHomeWidgets()
        }
        viewModel.isHomePagerScrolling.observe(viewLifecycleOwner) { scrolling ->
            if (scrolling) binding.homeWidgetGrid.cancelPendingGestures()
        }
        viewModel.glassConfigChanged.observe(viewLifecycleOwner) {
            binding.homeWidgetGrid.refreshBuiltInWidgets()
        }
        viewModel.requestAddHomeWidget.observe(viewLifecycleOwner) {
            binding.mainLayout.post {
                if (_binding != null) openHomeWidgetPicker()
            }
        }
        viewModel.glassConfigChanged.observe(viewLifecycleOwner) {
            applyHomeGlassStyling()
        }
        applyHomeGlassStyling()
        // Home button for recents feature disabled
        // viewModel.showRecentApps.observe(viewLifecycleOwner) {
        //     binding.recents.performClick()
        // }
    }

    private fun initSwipeTouchListener() {
        val context = requireContext()
        binding.mainLayout.setOnTouchListener(getSwipeGestureListener(context))
        binding.homeApp1.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp1))
        binding.homeApp2.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp2))
        binding.homeApp3.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp3))
        binding.homeApp4.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp4))
        binding.homeApp5.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp5))
        binding.homeApp6.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp6))
        binding.homeApp7.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp7))
        binding.homeApp8.setOnTouchListener(getViewSwipeTouchListener(context, binding.homeApp8))
    }

    private fun initClickListeners() {
        binding.lock.setOnClickListener(this)
        // Home button for recents feature disabled
        // binding.recents.setOnClickListener(this)
        binding.clock.setOnClickListener(this)
        binding.date.setOnClickListener(this)
        binding.clock.setOnLongClickListener(this)
        binding.date.setOnLongClickListener(this)
        binding.setDefaultLauncher.setOnClickListener(this)
        binding.setDefaultLauncher.setOnLongClickListener(this)

        // These fire only on d-pad/keyboard events; touch is consumed by ViewSwipeTouchListener
        binding.homeApp1.setOnClickListener(this)
        binding.homeApp2.setOnClickListener(this)
        binding.homeApp3.setOnClickListener(this)
        binding.homeApp4.setOnClickListener(this)
        binding.homeApp5.setOnClickListener(this)
        binding.homeApp6.setOnClickListener(this)
        binding.homeApp7.setOnClickListener(this)
        binding.homeApp8.setOnClickListener(this)
        binding.homeApp1.setOnLongClickListener(this)
        binding.homeApp2.setOnLongClickListener(this)
        binding.homeApp3.setOnLongClickListener(this)
        binding.homeApp4.setOnLongClickListener(this)
        binding.homeApp5.setOnLongClickListener(this)
        binding.homeApp6.setOnLongClickListener(this)
        binding.homeApp7.setOnLongClickListener(this)
        binding.homeApp8.setOnLongClickListener(this)
    }

    private fun setHomeAlignment(horizontalGravity: Int = prefs.homeAlignment) {
        val verticalGravity = if (prefs.homeBottomAlignment) Gravity.BOTTOM else Gravity.CENTER_VERTICAL
        binding.homeAppsLayout.gravity = horizontalGravity or verticalGravity
        binding.dateTimeLayout.gravity = horizontalGravity
        binding.homeApp1.gravity = horizontalGravity
        binding.homeApp2.gravity = horizontalGravity
        binding.homeApp3.gravity = horizontalGravity
        binding.homeApp4.gravity = horizontalGravity
        binding.homeApp5.gravity = horizontalGravity
        binding.homeApp6.gravity = horizontalGravity
        binding.homeApp7.gravity = horizontalGravity
        binding.homeApp8.gravity = horizontalGravity
        binding.mainLayout.post { if (_binding != null) updateHomeBlockedCells() }
    }

    private fun populateDateTime() {
        binding.dateTimeLayout.isVisible = prefs.dateTimeVisibility != Constants.DateTime.OFF
        binding.clock.isVisible = Constants.DateTime.isTimeVisible(prefs.dateTimeVisibility)
        binding.date.isVisible = Constants.DateTime.isDateVisible(prefs.dateTimeVisibility)

//        var dateText = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date())
        val dateFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
        var dateText = dateFormat.format(Date())

        if (!prefs.showStatusBar) {
            val battery = (requireContext().getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (battery > 0)
                dateText = getString(R.string.day_battery, dateText, battery)
        }
        binding.date.text = dateText.replace(".,", ",")
    }

    private fun populateHomeScreen(appCountUpdated: Boolean) {
        if (appCountUpdated) hideHomeApps()
        populateDateTime()

        val homeAppsNum = prefs.homeAppsNum
        if (homeAppsNum == 0) return

        binding.homeApp1.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp1, prefs.appName1, prefs.appPackage1, prefs.appUser1, prefs.isShortcut1, prefs.shortcutId1)) {
            prefs.appName1 = ""
            prefs.appPackage1 = ""
        }
        if (homeAppsNum == 1) return

        binding.homeApp2.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp2, prefs.appName2, prefs.appPackage2, prefs.appUser2, prefs.isShortcut2, prefs.shortcutId2)) {
            prefs.appName2 = ""
            prefs.appPackage2 = ""
        }
        if (homeAppsNum == 2) return

        binding.homeApp3.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp3, prefs.appName3, prefs.appPackage3, prefs.appUser3, prefs.isShortcut3, prefs.shortcutId3)) {
            prefs.appName3 = ""
            prefs.appPackage3 = ""
        }
        if (homeAppsNum == 3) return

        binding.homeApp4.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp4, prefs.appName4, prefs.appPackage4, prefs.appUser4, prefs.isShortcut4, prefs.shortcutId4)) {
            prefs.appName4 = ""
            prefs.appPackage4 = ""
        }
        if (homeAppsNum == 4) return

        binding.homeApp5.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp5, prefs.appName5, prefs.appPackage5, prefs.appUser5, prefs.isShortcut5, prefs.shortcutId5)) {
            prefs.appName5 = ""
            prefs.appPackage5 = ""
        }
        if (homeAppsNum == 5) return

        binding.homeApp6.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp6, prefs.appName6, prefs.appPackage6, prefs.appUser6, prefs.isShortcut6, prefs.shortcutId6)) {
            prefs.appName6 = ""
            prefs.appPackage6 = ""
        }
        if (homeAppsNum == 6) return

        binding.homeApp7.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp7, prefs.appName7, prefs.appPackage7, prefs.appUser7, prefs.isShortcut7, prefs.shortcutId7)) {
            prefs.appName7 = ""
            prefs.appPackage7 = ""
        }
        if (homeAppsNum == 7) return

        binding.homeApp8.visibility = View.VISIBLE
        if (!setHomeAppText(binding.homeApp8, prefs.appName8, prefs.appPackage8, prefs.appUser8, prefs.isShortcut8, prefs.shortcutId8)) {
            prefs.appName8 = ""
            prefs.appPackage8 = ""
        }
    }

    private fun setHomeAppText(
        textView: TextView,
        appName: String,
        packageName: String,
        userString: String,
        isShortcut: Boolean,
        shortcutId: String?,
    ): Boolean {
        // Get user handle for the app/shortcut
        val userHandle = getUserHandleFromString(requireContext(), userString)

        // If it's a shortcut, verify it still exists
        if (isShortcut) {
            val launcherApps = requireContext().getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps

            // Query for the specific shortcut
            val query = LauncherApps.ShortcutQuery().apply {
                setPackage(packageName)
                setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            }

            try {
                val shortcuts = launcherApps.getShortcuts(query, userHandle)
                // Check if our shortcut still exists
                if (shortcuts?.any { it.id == shortcutId } == true) {
                    textView.text = appName
                    return true
                }
                textView.text = ""
                return false
            } catch (e: Exception) {
                e.printStackTrace()
                textView.text = ""
                return false
            }
        }

        // Regular app check
        if (isPackageInstalled(requireContext(), packageName, userString)) {
            textView.text = appName
            return true
        }
        textView.text = ""
        return false
    }

    private fun hideHomeApps() {
        binding.homeApp1.visibility = View.GONE
        binding.homeApp2.visibility = View.GONE
        binding.homeApp3.visibility = View.GONE
        binding.homeApp4.visibility = View.GONE
        binding.homeApp5.visibility = View.GONE
        binding.homeApp6.visibility = View.GONE
        binding.homeApp7.visibility = View.GONE
        binding.homeApp8.visibility = View.GONE
    }

    private fun launchAppOrShortcut(
        appName: String,
        packageName: String,
        activityClassName: String?,
        shortcutId: String?,
        isShortcut: Boolean,
        userString: String,
        fallback: (() -> Unit)? = null,
    ) {
        if (appName.isEmpty()) {
            showLongPressToast()
            return
        }
        if (isShortcut && !shortcutId.isNullOrEmpty()) {
            launchShortcut(
                packageName = packageName,
                shortcutId = shortcutId,
                shortcutLabel = appName,
                userString = userString
            )
        } else if (packageName.isNotEmpty()) {
            launchApp(
                appName = appName,
                packageName = packageName,
                activityClassName = activityClassName,
                userString = userString
            )
        } else {
            fallback?.invoke()
        }
    }

    private fun launchShortcut(shortcutId: String, packageName: String, shortcutLabel: String, userString: String) {
        viewModel.selectedApp(
            AppModel.PinnedShortcut(
                shortcutId = shortcutId,
                appLabel = shortcutLabel,
                user = getUserHandleFromString(requireContext(), userString),
                key = null,
                appPackage = packageName,
                isNew = false,
            ),
            Constants.FLAG_LAUNCH_APP
        )
    }

    private fun launchApp(appName: String, packageName: String, activityClassName: String?, userString: String) {
        viewModel.selectedApp(
            AppModel.App(
                appLabel = appName,
                key = null,
                appPackage = packageName,
                activityClassName = activityClassName,
                isNew = false,
                user = getUserHandleFromString(requireContext(), userString)
            ),
            Constants.FLAG_LAUNCH_APP
        )
    }

    private fun homeAppClicked(location: Int) {
        launchAppOrShortcut(
            appName = prefs.getAppName(location),
            packageName = prefs.getAppPackage(location),
            activityClassName = prefs.getAppActivityClassName(location),
            shortcutId = prefs.getShortcutId(location),
            isShortcut = prefs.getIsShortcut(location),
            userString = prefs.getAppUser(location)
        )
    }

    private var lastSwipeRightMs = 0L

    private fun openSwipeRightApp() {
        if (!prefs.swipeRightEnabled) return
        val now = System.currentTimeMillis()
        if (now - lastSwipeRightMs < 500L) return
        lastSwipeRightMs = now
        launchAppOrShortcut(
            appName = prefs.appNameSwipeRight,
            packageName = prefs.appPackageSwipeRight,
            activityClassName = prefs.appActivityClassNameRight,
            shortcutId = prefs.shortcutIdSwipeRight,
            isShortcut = prefs.isShortcutSwipeRight,
            userString = prefs.appUserSwipeRight,
            fallback = { openDialerApp(requireContext()) }
        )
    }

    private fun openSwipeLeftApp() {
        // When Widget Page is selected (default), ViewPager2 handles swipe-left paging
        if (!prefs.swipeLeftEnabled || prefs.swipeLeftIsWidgetPage) return
        launchAppOrShortcut(
            appName = prefs.appNameSwipeLeft,
            packageName = prefs.appPackageSwipeLeft,
            activityClassName = prefs.appActivityClassNameSwipeLeft,
            shortcutId = prefs.shortcutIdSwipeLeft,
            isShortcut = prefs.isShortcutSwipeLeft,
            userString = prefs.appUserSwipeLeft,
            fallback = { openCameraApp(requireContext()) }
        )
    }

    private fun showAppList(flag: Int, rename: Boolean = false, includeHiddenApps: Boolean = false) {
        viewModel.getAppList(includeHiddenApps)
        try {
            findNavController().navigate(
                R.id.action_mainFragment_to_appListFragment,
                bundleOf(
                    Constants.Key.FLAG to flag,
                    Constants.Key.RENAME to rename
                )
            )
        } catch (e: Exception) {
            findNavController().navigate(
                R.id.appListFragment,
                bundleOf(
                    Constants.Key.FLAG to flag,
                    Constants.Key.RENAME to rename
                )
            )
            e.printStackTrace()
        }
    }

    private fun lockPhone() {
        requireActivity().runOnUiThread {
            try {
                deviceManager.lockNow()
            } catch (e: SecurityException) {
                requireContext().showToast(getString(R.string.please_turn_on_double_tap_to_unlock), Toast.LENGTH_LONG)
                findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
            } catch (e: Exception) {
                requireContext().showToast(getString(R.string.launcher_failed_to_lock_device), Toast.LENGTH_LONG)
                prefs.lockModeOn = false
            }
        }
    }

    private fun showStatusBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            requireActivity().window.insetsController?.show(WindowInsets.Type.statusBars())
        else
            @Suppress("DEPRECATION", "InlinedApi")
            requireActivity().window.decorView.apply {
                systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            }
    }

    private fun hideStatusBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            requireActivity().window.insetsController?.hide(WindowInsets.Type.statusBars())
        else {
            @Suppress("DEPRECATION")
            requireActivity().window.decorView.apply {
                systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE or View.SYSTEM_UI_FLAG_FULLSCREEN
            }
        }
    }

    private fun changeAppTheme() {
        // Daily/rotational wallpaper removed
    }

    private fun showLongPressToast() = requireContext().showToast(getString(R.string.long_press_to_select_app))

    private fun textOnClick(view: View) = onClick(view)

    private fun textOnLongClick(view: View) = onLongClick(view)

    private fun getSwipeGestureListener(context: Context): View.OnTouchListener {
        return object : OnSwipeTouchListener(context) {
            override fun onSwipeLeft() {
                super.onSwipeLeft()
                openSwipeLeftApp()
            }

            override fun onSwipeRight() {
                super.onSwipeRight()
                openSwipeRightApp()
            }

            override fun onSwipeUp() {
                super.onSwipeUp()
                showAppList(Constants.FLAG_LAUNCH_APP)
            }

            override fun onSwipeDown() {
                super.onSwipeDown()
                expandNotificationDrawer(requireContext())
            }

            override fun onLongClick() {
                super.onLongClick()
                try {
                    findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
                    viewModel.firstOpen(false)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            override fun onDoubleClick() {
                super.onDoubleClick()
                when (prefs.lockMethod) {
                    Constants.LOCK_METHOD_TIMEOUT -> {
                        if (!TimeoutLockHelper.lock(requireActivity())) {
                            requireContext().showToast(getString(R.string.please_turn_on_double_tap_to_unlock), Toast.LENGTH_LONG)
                            findNavController().navigate(R.id.action_mainFragment_to_settingsFragment)
                        }
                    }
                    Constants.LOCK_METHOD_DEVICE_ADMIN -> lockPhone()
                    else -> return
                }
            }

            override fun onClick() {
                super.onClick()
                viewModel.checkForMessages.call()
            }
        }
    }

    private fun getViewSwipeTouchListener(context: Context, view: View): View.OnTouchListener {
        return object : ViewSwipeTouchListener(context, view) {
            override fun onSwipeLeft() {
                super.onSwipeLeft()
                openSwipeLeftApp()
            }

            override fun onSwipeRight() {
                super.onSwipeRight()
                openSwipeRightApp()
            }

            override fun onSwipeUp() {
                super.onSwipeUp()
                showAppList(Constants.FLAG_LAUNCH_APP)
            }

            override fun onSwipeDown() {
                super.onSwipeDown()
                expandNotificationDrawer(requireContext())
            }

            override fun onLongClick(view: View) {
                super.onLongClick(view)
                textOnLongClick(view)
            }

            override fun onClick(view: View) {
                super.onClick(view)
                textOnClick(view)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun applyHomeGlassStyling() {
        val glassOn = requireContext().isLiquidGlassEnabled()
        val backdrop = activity?.findViewById<View>(android.R.id.content)
        binding.btnHomeEditDoneGlass.apply {
            glassEnabled = glassOn
            cornerRadiusDp = LiquidGlassTokens.PILL_RADIUS_DP
            enablePressBulge = glassOn
            setBackdropSource(if (glassOn) backdrop else null)
        }
        binding.btnHomeEditDone.background = if (glassOn) null else requireContext().getDrawable(R.drawable.rounded_primary_gradient)
    }

    private fun initHomeWidgetGrid() {
        val baseH = 12.dpToPx()
        val baseTop = 16.dpToPx()
        val baseBottom = 32.dpToPx()
        val baseDoneBottom = 40.dpToPx()
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainLayout) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.homeWidgetGrid.setPadding(
                baseH + bars.left,
                baseTop + bars.top,
                baseH + bars.right,
                baseBottom + bars.bottom
            )
            (binding.btnHomeEditDoneGlass.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = baseDoneBottom + bars.bottom
                binding.btnHomeEditDoneGlass.layoutParams = lp
            }
            binding.mainLayout.post { if (_binding != null) updateHomeBlockedCells() }
            insets
        }

        binding.homeWidgetGrid.apply {
            handleEmptyGestures = false
            setGridSize(prefs.widgetGridColumns, prefs.widgetGridRows)
            onWidgetLongPress = { item, widgetView -> showHomeWidgetMenu(item, widgetView) }
            onWidgetChanged = { updated -> prefs.upsertWidgetItem(updated) }
            onEditModeChanged = { mode ->
                val editing = mode != WidgetGridLayout.EditMode.NONE
                viewModel.widgetPagerScrollEnabled.value = !editing
                binding.btnHomeEditDoneGlass.isVisible = mode == WidgetGridLayout.EditMode.RESIZE
                if (editing) updateHomeBlockedCells()
            }
        }
        binding.btnHomeEditDone.setOnClickListener { binding.homeWidgetGrid.exitEditMode() }
        binding.homeWidgetGrid.post {
            if (_binding != null) {
                updateHomeBlockedCells()
                loadHomeWidgets()
            }
        }
    }

    private fun updateHomeBlockedCells() {
        val grid = _binding?.homeWidgetGrid ?: return
        if (grid.width <= 0 || grid.height <= 0) return
        val gridLoc = IntArray(2)
        grid.getLocationInWindow(gridLoc)
        val viewsToBlock = listOf(
            binding.clock,
            binding.date,
            binding.firstRunTips,
            binding.setDefaultLauncher,
            binding.homeApp1,
            binding.homeApp2,
            binding.homeApp3,
            binding.homeApp4,
            binding.homeApp5,
            binding.homeApp6,
            binding.homeApp7,
            binding.homeApp8,
        )
        val rects = buildList {
            for (v in viewsToBlock) {
                if (!v.isVisible || v.width <= 0 || v.height <= 0) continue
                val loc = IntArray(2)
                v.getLocationInWindow(loc)
                val l = (loc[0] - gridLoc[0]).toFloat()
                val t = (loc[1] - gridLoc[1]).toFloat()
                add(floatArrayOf(l, t, l + v.width, t + v.height))
            }
        }
        grid.blockedCells = WidgetGridMath.computeBlockedCells(
            rects = rects,
            gridWidth = grid.width.toFloat(),
            gridHeight = grid.height.toFloat(),
            paddingLeft = grid.paddingLeft.toFloat(),
            paddingTop = grid.paddingTop.toFloat(),
            paddingRight = grid.paddingRight.toFloat(),
            paddingBottom = grid.paddingBottom.toFloat(),
            cols = prefs.widgetGridColumns,
            rows = prefs.widgetGridRows,
        )
    }

    private fun loadHomeWidgets() {
        val mainActivity = activity as? MainActivity ?: return
        val host = mainActivity.appWidgetHost
        val manager = mainActivity.appWidgetManager
        val stored = prefs.getWidgetsForPage(0)
        val validItems = mutableListOf<WidgetItem>()
        for (item in stored) {
            if (item.isBuiltIn) {
                validItems.add(item)
                continue
            }
            if (manager.getAppWidgetInfo(item.appWidgetId) == null) {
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
        val reflowed = WidgetGridMath.reflowWidgetsForGrid(validItems, cols, rows, binding.homeWidgetGrid.blockedCells)
        if (reflowed != validItems) {
            reflowed.forEach { prefs.upsertWidgetItem(it) }
        }
        binding.homeWidgetGrid.setGridSize(cols, rows)
        binding.homeWidgetGrid.setWidgets(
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
    }

    private fun openHomeWidgetPicker() {
        val mainActivity = activity as? MainActivity ?: return
        updateHomeBlockedCells()
        val (cellWDp, cellHDp) = binding.homeWidgetGrid.getCellSizeDp()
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
                    items = prefs.getWidgetsForPage(0),
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    cols = cols,
                    rows = rows,
                    blockedCells = binding.homeWidgetGrid.blockedCells
                )
                if (slot == null) {
                    requireContext().showToast(R.string.no_space_on_page)
                    return@show
                }
                val newItem = WidgetItem(
                    appWidgetId = prefs.nextBuiltInWidgetId(),
                    pageIndex = 0,
                    col = slot.first,
                    row = slot.second,
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    builtInType = builtInType,
                )
                prefs.upsertWidgetItem(newItem)
                loadHomeWidgets()
            },
            onWidgetSelected = { providerInfo, colSpan, rowSpan ->
                val slot = WidgetGridMath.findFirstAvailableSlot(
                    items = prefs.getWidgetsForPage(0),
                    colSpan = colSpan,
                    rowSpan = rowSpan,
                    cols = cols,
                    rows = rows,
                    blockedCells = binding.homeWidgetGrid.blockedCells
                )
                if (slot == null) {
                    requireContext().showToast(R.string.no_space_on_page)
                    return@show
                }
                viewModel.startAddWidget(
                    activity = mainActivity,
                    providerInfo = providerInfo,
                    pageIndex = 0,
                    col = slot.first,
                    row = slot.second,
                    colSpan = colSpan,
                    rowSpan = rowSpan
                )
            }
        )
    }

    private fun showHomeWidgetMenu(item: WidgetItem, widgetView: View) {
        if (viewModel.currentHomePage.value != 0) return
        if (viewModel.isHomePagerScrolling.value == true) return
        val rootLoc = IntArray(2)
        binding.mainLayout.getLocationOnScreen(rootLoc)
        if (kotlin.math.abs(rootLoc[0]) > 4) return
        val mainActivity = activity as? MainActivity ?: return
        val info = if (item.isBuiltIn) null else mainActivity.appWidgetManager.getAppWidgetInfo(item.appWidgetId)
        val canResize = item.isBuiltIn || (info != null && info.resizeMode != AppWidgetProviderInfo.RESIZE_NONE)

        val rawX = if (widgetView.x + widgetView.width / 2f < binding.mainLayout.width / 2f) {
            widgetView.x + 12.dpToPx()
        } else {
            widgetView.x + widgetView.width - 12.dpToPx()
        }
        val rawY = widgetView.y + widgetView.height / 2f
        val loc = IntArray(2)
        binding.mainLayout.getLocationOnScreen(loc)
        val screenX = loc[0] + rawX
        val screenY = loc[1] + rawY
        val preferStart = rawX < binding.mainLayout.width / 2f
        binding.homePopupAnchor.x = rawX.coerceIn(0f, (binding.mainLayout.width - 1).coerceAtLeast(0).toFloat())
        binding.homePopupAnchor.y = rawY.coerceIn(0f, (binding.mainLayout.height - 1).coerceAtLeast(0).toFloat())

        val isCalendar = item.builtInType == Constants.WIDGET_TYPE_GLASS_CALENDAR_MONTH ||
            item.builtInType == Constants.WIDGET_TYPE_GLASS_CALENDAR_AGENDA
        val items = buildList {
            if (isCalendar) add(GlassMenuItem(4, getString(R.string.calendars)))
            add(GlassMenuItem(1, getString(R.string.move_widget)))
            if (canResize) add(GlassMenuItem(2, getString(R.string.resize_widget)))
            add(GlassMenuItem(3, getString(R.string.remove), destructive = true))
        }
        GlassPopupMenu.show(
            context = requireContext(),
            anchor = binding.homePopupAnchor,
            items = items,
            backdropSource = activity?.findViewById(android.R.id.content),
            preferStart = preferStart,
            screenX = screenX,
            screenY = screenY,
        ) { id ->
            when (id) {
                4 -> app.olauncher.helper.CalendarRepository.showCalendarFilterDialog(requireContext()) {
                    binding.homeWidgetGrid.refreshBuiltInWidgets()
                }
                1 -> binding.homeWidgetGrid.enterMoveMode(item.appWidgetId)
                2 -> binding.homeWidgetGrid.enterResizeMode(item.appWidgetId)
                3 -> {
                    prefs.removeWidgetItem(item.appWidgetId)
                    binding.homeWidgetGrid.removeWidgetView(item.appWidgetId)
                    if (!item.isBuiltIn) {
                        try {
                            mainActivity.appWidgetHost.deleteAppWidgetId(item.appWidgetId)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
    }
}