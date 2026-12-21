package app.olauncher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.text.Spannable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SearchView
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.Recycler
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.AppModel
import app.olauncher.data.Constants
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentAppDrawerBinding
import app.olauncher.helper.deletePinnedShortcut
import app.olauncher.helper.dpToPx
import app.olauncher.helper.getColorFromAttr
import app.olauncher.helper.hideKeyboard
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import app.olauncher.helper.isSystemApp
import app.olauncher.helper.openAppInfo
import app.olauncher.helper.openSearch
import app.olauncher.helper.openUrl
import app.olauncher.helper.showKeyboard
import app.olauncher.helper.showToast
import app.olauncher.helper.uninstall
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.LiquidGlassView
import app.olauncher.ui.glass.isLiquidGlassEnabled

class AppDrawerFragment : BaseFragment() {

    private lateinit var prefs: Prefs
    private lateinit var adapter: AppDrawerAdapter
    private lateinit var linearLayoutManager: LinearLayoutManager
    private var searchTextView: TextView? = null
    private var cachedIsCjkKeyboard: Boolean? = null
    private var dividerDecoration: RecyclerView.ItemDecoration? = null
    private var letterToPosition: Map<Char, Int> = emptyMap()

    private var flag = Constants.FLAG_LAUNCH_APP
    private var canRename = false
    private var currentAppList: List<AppModel>? = null
    private var currentPrivateSpaceApps: List<AppModel>? = null
    private var currentPrivateSpaceLocked: Boolean = true
    private var currentPrivateSpaceAvailable: Boolean = false

    private val viewModel: MainViewModel by activityViewModels()
    private var _binding: FragmentAppDrawerBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAppDrawerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        arguments?.let {
            flag = it.getInt(Constants.Key.FLAG, Constants.FLAG_LAUNCH_APP)
            canRename = it.getBoolean(Constants.Key.RENAME, false)
        }

        initViews()
        initSearch()
        initAdapter()
        initObservers()
        initClickListeners()
        applyDrawerGlass()
    }

    private fun applyDrawerGlass() {
        val glassOn = requireContext().isLiquidGlassEnabled()
        val isDark = requireContext().isDarkThemeOn()
        val searchGlass = binding.searchGlassContainer
        val cardGlass = binding.drawerGlassCard

        adapter.glassMode = glassOn
        binding.searchIcon.isVisible = glassOn
        binding.tvDrawerHeader.isVisible = glassOn
        binding.alphabetIndex.isVisible = glassOn

        val cardLp = cardGlass.layoutParams as? LinearLayout.LayoutParams
        val searchLp = searchGlass.layoutParams as? LinearLayout.LayoutParams

        if (glassOn) {
            // Identical transparent root + unified LiquidGlassView material used in Settings/Popups/Dialogs
            binding.root.setBackgroundColor(Color.TRANSPARENT)

            searchGlass.glassEnabled = true
            searchGlass.cornerRadiusDp = LiquidGlassTokens.PILL_RADIUS_DP
            searchGlass.sampleForegroundViews = false
            searchGlass.setBackdropSource(null)
            searchLp?.setMargins(16.dpToPx(), 40.dpToPx(), 16.dpToPx(), 0)

            cardGlass.glassEnabled = true
            cardGlass.cornerRadiusDp = LiquidGlassTokens.DIALOG_RADIUS_DP
            cardGlass.sampleForegroundViews = false
            cardGlass.setBackdropSource(null)
            cardLp?.setMargins(16.dpToPx(), 16.dpToPx(), 16.dpToPx(), 20.dpToPx())

            binding.tvDrawerHeader.setTextColor(
                if (isDark) Color.argb(140, 255, 255, 255) else Color.argb(140, 20, 20, 24)
            )
            binding.alphabetIndex.setTheme(isDark)
            binding.alphabetIndex.bringToFront()
            binding.alphabetIndex.onLetterSelected = { letter ->
                letterToPosition[letter]?.let { pos ->
                    binding.recyclerView.stopScroll()
                    linearLayoutManager.scrollToPositionWithOffset(pos, 0)
                }
            }
            searchTextView?.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            searchTextView?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
            searchTextView?.includeFontPadding = false
            attachGlassDividers(isDark)
        } else {
            binding.root.setBackgroundColor(requireContext().getColorFromAttr(R.attr.primaryShadeDarkColor))
            searchGlass.glassEnabled = false
            searchGlass.setBackdropSource(null)
            searchLp?.setMargins(16.dpToPx(), 24.dpToPx(), 16.dpToPx(), 0)

            cardGlass.glassEnabled = false
            cardGlass.setBackdropSource(null)
            cardLp?.setMargins(0, 12.dpToPx(), 0, 24.dpToPx())

            searchTextView?.gravity = prefs.appLabelAlignment
            detachGlassDividers()
        }
        searchGlass.layoutParams = searchLp
        cardGlass.layoutParams = cardLp
        updateHeaderAndIndex(adapter.appFilteredList)
    }

    private fun attachGlassDividers(isDark: Boolean) {
        detachGlassDividers()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) LiquidGlassTokens.SEPARATOR_DARK else LiquidGlassTokens.SEPARATOR_LIGHT
            strokeWidth = (0.85f * resources.displayMetrics.density).coerceAtLeast(1f)
        }
        val leftInset = 22.dpToPx().toFloat()
        val rightInset = 42.dpToPx().toFloat()
        val decoration = object : RecyclerView.ItemDecoration() {
            override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                for (i in 0 until parent.childCount) {
                    val child = parent.getChildAt(i)
                    val pos = parent.getChildAdapterPosition(child)
                    if (pos == RecyclerView.NO_POSITION) continue
                    val next = adapter.appFilteredList.getOrNull(pos + 1) ?: continue
                    if (next is AppModel.PrivateSpaceHeader || next.appPackage.isEmpty()) continue
                    val current = adapter.appFilteredList.getOrNull(pos) ?: continue
                    if (current is AppModel.PrivateSpaceHeader || current.appPackage.isEmpty()) continue
                    val y = child.bottom.toFloat()
                    c.drawLine(leftInset, y, parent.width - rightInset, y, paint)
                }
            }
        }
        dividerDecoration = decoration
        binding.recyclerView.addItemDecoration(decoration)
    }

    private fun detachGlassDividers() {
        dividerDecoration?.let { binding.recyclerView.removeItemDecoration(it) }
        dividerDecoration = null
    }

    private fun updateHeaderAndIndex(items: List<AppModel>) {
        if (!isAdded || _binding == null) return
        val realApps = items.filter { it !is AppModel.PrivateSpaceHeader && it.appPackage.isNotEmpty() }
        val prefix = when {
            flag == Constants.FLAG_HIDDEN_APPS -> "HIDDEN APPS"
            flag in Constants.FLAG_SET_HOME_APP_1..Constants.FLAG_SET_CALENDAR_APP -> "SELECT APP"
            else -> "ALL APPS"
        }
        binding.tvDrawerHeader.text = "$prefix • ${realApps.size}"

        val map = linkedMapOf<Char, Int>()
        items.forEachIndexed { idx, app ->
            if (app !is AppModel.PrivateSpaceHeader && app.appPackage.isNotEmpty()) {
                val first = app.appLabel.trim().firstOrNull()?.uppercaseChar()
                if (first != null && first.isLetter() && first !in map) {
                    map[first] = idx
                }
            }
        }
        letterToPosition = map
        binding.alphabetIndex.setLetters(map.keys.toList())
        binding.alphabetIndex.isVisible = requireContext().isLiquidGlassEnabled() && map.size >= 2
    }

    private fun initViews() {
        binding.search.queryHint = when {
            flag == Constants.FLAG_HIDDEN_APPS -> getString(R.string.hidden_apps)
            flag in Constants.FLAG_SET_HOME_APP_1..Constants.FLAG_SET_CALENDAR_APP -> "Select an app..."
            else -> "Search apps..."
        }
        try {
            searchTextView = binding.search.findViewById(R.id.search_src_text)
            val isDark = requireContext().isDarkThemeOn()
            val glassOn = requireContext().isLiquidGlassEnabled()
            searchTextView?.gravity = if (glassOn) {
                Gravity.START or Gravity.CENTER_VERTICAL
            } else {
                prefs.appLabelAlignment
            }
            if (glassOn) {
                searchTextView?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
                searchTextView?.includeFontPadding = false
                searchTextView?.isCursorVisible = true
                val cursorColor = if (isDark) Color.WHITE else LiquidGlassTokens.TEXT_LIGHT
                searchTextView?.setTextColor(cursorColor)
                searchTextView?.setHintTextColor(
                    if (isDark) Color.argb(145, 255, 255, 255)
                    else Color.argb(145, 20, 20, 24)
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val density = resources.displayMetrics.density
                    searchTextView?.textCursorDrawable = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                        setColor(cursorColor)
                        setSize((1.5f * density).toInt().coerceAtLeast(2), (20f * density).toInt())
                    }
                }
            } else {
                searchTextView?.setHintTextColor(
                    if (isDark) Color.argb(145, 255, 255, 255)
                    else Color.argb(145, 20, 20, 24)
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun initSearch() {
        binding.search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                if (query?.startsWith("!") == true)
                    requireContext().openUrl(Constants.URL_DUCK_SEARCH + query.replace(" ", "%20"))
                else if (adapter.itemCount == 0)
                    requireContext().openSearch(query?.trim())
                else
                    adapter.launchFirstInList()
                return true
            }

            override fun onQueryTextChange(newText: String): Boolean {
                try {
                    adapter.allowAutoLaunch = !isSearchComposing()
                    adapter.filter.filter(newText)
                    binding.appRename.visibility =
                        if (canRename && newText.isNotBlank()) View.VISIBLE else View.GONE
                    return true
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                return false
            }
        })
    }

    private fun isSearchComposing(): Boolean {
        val text = searchTextView?.text
        if (text !is Spannable) return false
        val start = BaseInputConnection.getComposingSpanStart(text)
        val end = BaseInputConnection.getComposingSpanEnd(text)
        if (start !in 0 until end) return false
        return isCjkKeyboard()
    }

    private fun isCjkKeyboard(): Boolean {
        cachedIsCjkKeyboard?.let { return it }
        val result = try {
            val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            val subtype = imm.currentInputMethodSubtype
            val language = when {
                subtype == null -> ""
                subtype.languageTag.isNotEmpty() -> subtype.languageTag // e.g. "zh-CN", "ja-JP", "en-US"
                else -> subtype.locale // deprecated fallback, e.g. "zh_CN"
            }
            language.startsWith("zh") || language.startsWith("ja") || language.startsWith("ko")
        } catch (e: Exception) {
            false
        }
        cachedIsCjkKeyboard = result
        return result
    }

    private fun initAdapter() {
        adapter = AppDrawerAdapter(
            flag,
            prefs.appLabelAlignment,
            appClickListener = { appModel ->
                viewModel.selectedApp(appModel, flag)
                if (flag == Constants.FLAG_LAUNCH_APP || flag == Constants.FLAG_HIDDEN_APPS)
                    findNavController().popBackStack(R.id.mainFragment, false)
                else
                    closeDrawer()
            },
            appInfoListener = {
                openAppInfo(
                    requireContext(),
                    it.user,
                    it.appPackage
                )
                findNavController().popBackStack(R.id.mainFragment, false)
            },
            appDeleteListener = { appModel ->
                when (appModel) {
                    is AppModel.PrivateSpaceHeader -> {}
                    is AppModel.PinnedShortcut ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                            requireContext().deletePinnedShortcut(
                                packageName = appModel.appPackage,
                                shortcutIdToDelete = appModel.shortcutId,
                                user = appModel.user,
                            )
                        }

                    is AppModel.App -> {
                        if (appModel.user != Process.myUserHandle()) {
                            openAppInfo(requireContext(), appModel.user, appModel.appPackage)
                        } else if (requireContext().isSystemApp(appModel.appPackage, appModel.user)) {
                            requireContext().showToast(getString(R.string.system_app_cannot_delete))
                            openAppInfo(requireContext(), appModel.user, appModel.appPackage)
                        } else {
                            requireContext().uninstall(appModel.appPackage)
                        }
                    }
                }
                viewModel.getAppList()
            },
            appHideListener = { appModel, position ->
                if (appModel is AppModel.PinnedShortcut) {
                    requireContext().showToast("Hiding pinned shortcuts is not supported")
                    return@AppDrawerAdapter
                }
                adapter.appFilteredList.removeAt(position)
                adapter.notifyItemRemoved(position)
                adapter.appsList.remove(appModel)

                val newSet = mutableSetOf<String>()
                newSet.addAll(prefs.hiddenApps)
                if (flag == Constants.FLAG_HIDDEN_APPS)
                    newSet.remove(appModel.appPackage + "|" + appModel.user.toString())
                else
                    newSet.add(appModel.appPackage + "|" + appModel.user.toString())

                prefs.hiddenApps = newSet
                if (newSet.isEmpty())
                    closeDrawer()
                if (prefs.firstHide) {
                    binding.search.hideKeyboard()
                    prefs.firstHide = false
                    viewModel.showDialog.postValue(Constants.Dialog.HIDDEN)
                    findNavController().navigate(R.id.action_appListFragment_to_settingsFragment2)
                }
                viewModel.getAppList()
                viewModel.getHiddenApps()
            },
            appRenameListener = { appModel, renameLabel ->
                val identifier = when (appModel) {
                    is AppModel.PinnedShortcut -> appModel.identity
                    is AppModel.App -> appModel.appPackage
                    else -> return@AppDrawerAdapter
                }
                prefs.setAppRenameLabel(identifier, renameLabel)
                viewModel.getAppList()
            },
            privateSpaceToggleListener = {
                viewModel.togglePrivateSpaceLock()
            },
            privateSpaceSettingsListener = {
                viewModel.openPrivateSpaceSettings()
                findNavController().popBackStack(R.id.mainFragment, false)
            },
            onFilteredListChanged = { items ->
                updateHeaderAndIndex(items)
            }
        )

        linearLayoutManager = object : LinearLayoutManager(requireContext()) {
            override fun scrollVerticallyBy(
                dx: Int,
                recycler: Recycler,
                state: RecyclerView.State,
            ): Int {
                val scrollRange = super.scrollVerticallyBy(dx, recycler, state)
                val overScroll = dx - scrollRange
                if (overScroll < -10 && binding.recyclerView.scrollState == RecyclerView.SCROLL_STATE_DRAGGING)
                    checkMessageAndExit()
                return scrollRange
            }
        }

        binding.recyclerView.layoutManager = linearLayoutManager
        binding.recyclerView.adapter = adapter
        binding.recyclerView.addOnScrollListener(getRecyclerViewOnScrollListener())
        binding.recyclerView.itemAnimator = null
        if (requireContext().isEinkDisplay())
            binding.recyclerView.overScrollMode = View.OVER_SCROLL_NEVER
        else if (requireContext().isSystemAnimationsDisabled().not())
            binding.recyclerView.layoutAnimation =
                AnimationUtils.loadLayoutAnimation(requireContext(), R.anim.layout_anim_from_bottom)
    }

    private fun initObservers() {
        viewModel.firstOpen.observe(viewLifecycleOwner) {
        }
        if (flag == Constants.FLAG_HIDDEN_APPS) {
            viewModel.hiddenApps.observe(viewLifecycleOwner) {
                it?.let {
                    adapter.setAppList(it.toMutableList())
                }
            }
        } else {
            viewModel.appList.observe(viewLifecycleOwner) {
                currentAppList = it
                updateCombinedAppList()
            }
            if (flag == Constants.FLAG_LAUNCH_APP) {
                viewModel.privateSpaceAvailable.observe(viewLifecycleOwner) {
                    currentPrivateSpaceAvailable = it
                    updateCombinedAppList()
                }
                viewModel.privateSpaceLocked.observe(viewLifecycleOwner) {
                    currentPrivateSpaceLocked = it
                    updateCombinedAppList()
                }
                viewModel.privateSpaceApps.observe(viewLifecycleOwner) {
                    currentPrivateSpaceApps = it
                    updateCombinedAppList()
                }
            }
        }
    }

    private fun updateCombinedAppList() {
        val apps = currentAppList ?: return
        val combined = apps.toMutableList()

        if (flag == Constants.FLAG_LAUNCH_APP && currentPrivateSpaceAvailable) {
            combined.add(AppModel.PrivateSpaceHeader(isLocked = currentPrivateSpaceLocked))
            if (!currentPrivateSpaceLocked) {
                currentPrivateSpaceApps?.let { combined.addAll(it) }
            }
        }

        adapter.setAppList(combined)
        adapter.filter.filter(binding.search.query)
    }

    private fun initClickListeners() {
        binding.drawerRoot.setOnClickListener {
            closeDrawer()
        }
        binding.appRename.setOnClickListener {
            val name = binding.search.query.toString().trim()
            if (name.isEmpty()) {
                requireContext().showToast(getString(R.string.type_a_new_app_name_first))
                binding.search.showKeyboard()
                return@setOnClickListener
            }

            when (flag) {
                Constants.FLAG_SET_HOME_APP_1 -> prefs.appName1 = name
                Constants.FLAG_SET_HOME_APP_2 -> prefs.appName2 = name
                Constants.FLAG_SET_HOME_APP_3 -> prefs.appName3 = name
                Constants.FLAG_SET_HOME_APP_4 -> prefs.appName4 = name
                Constants.FLAG_SET_HOME_APP_5 -> prefs.appName5 = name
                Constants.FLAG_SET_HOME_APP_6 -> prefs.appName6 = name
                Constants.FLAG_SET_HOME_APP_7 -> prefs.appName7 = name
                Constants.FLAG_SET_HOME_APP_8 -> prefs.appName8 = name
            }
            closeDrawer()
        }
    }

    private fun getRecyclerViewOnScrollListener(): RecyclerView.OnScrollListener {
        return object : RecyclerView.OnScrollListener() {

            var onTop = false

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (!requireContext().isLiquidGlassEnabled()) return
                val firstPos = linearLayoutManager.findFirstVisibleItemPosition()
                if (firstPos != RecyclerView.NO_POSITION) {
                    val item = adapter.appFilteredList.getOrNull(firstPos)
                    val ch = item?.appLabel?.trim()?.firstOrNull()?.uppercaseChar()
                    if (ch != null && ch.isLetter()) {
                        binding.alphabetIndex.setActiveLetter(ch)
                    }
                }
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                super.onScrollStateChanged(recyclerView, newState)
                when (newState) {

                    RecyclerView.SCROLL_STATE_DRAGGING -> {
                        onTop = !recyclerView.canScrollVertically(-1)
                        if (onTop)
                            binding.search.hideKeyboard()
                    }

                    RecyclerView.SCROLL_STATE_IDLE -> {
                        if (!recyclerView.canScrollVertically(1))
                            binding.search.hideKeyboard()
                        else if (!recyclerView.canScrollVertically(-1))
                            if (!onTop && isRemoving.not())
                                binding.search.showKeyboard(prefs.autoShowKeyboard)
                    }
                }
            }
        }
    }

    private fun checkMessageAndExit() {
        if (!closeDrawer()) return
        if (flag == Constants.FLAG_LAUNCH_APP)
            viewModel.checkForMessages.call()
    }

    // Pops only the drawer. A plain popBackStack() from a late overscroll frame could pop the
    // home screen too, leaving a drawer that auto-launch and back can't close (#766)
    private fun closeDrawer() = findNavController().popBackStack(R.id.appListFragment, true)

    override fun onStart() {
        super.onStart()
        cachedIsCjkKeyboard = null
        binding.search.showKeyboard(prefs.autoShowKeyboard)
    }

    override fun onStop() {
        binding.search.hideKeyboard()
        super.onStop()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        searchTextView = null
        _binding = null
    }
}
