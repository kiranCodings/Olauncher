package app.olauncher.ui

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import app.olauncher.MainViewModel
import app.olauncher.R
import app.olauncher.data.Prefs
import app.olauncher.databinding.FragmentHomePagerBinding
import app.olauncher.helper.dpToPx
import app.olauncher.helper.getColorFromAttr
import app.olauncher.helper.isDarkThemeOn
import app.olauncher.helper.isEinkDisplay
import app.olauncher.helper.isSystemAnimationsDisabled
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.createEdgeScrimDrawable
import app.olauncher.ui.glass.isLiquidGlassEnabled
import kotlin.math.abs

class HomePagerFragment : BaseFragment() {

    private lateinit var prefs: Prefs
    private lateinit var viewModel: MainViewModel
    private lateinit var pagerAdapter: HomePagerAdapter

    private var _binding: FragmentHomePagerBinding? = null
    private val binding get() = _binding!!

    private val indicatorHandler = Handler(Looper.getMainLooper())
    private val hideIndicatorRunnable = Runnable { fadeOutIndicator() }
    private var nextWidgetPageId = 1L
    private val pageIds = mutableListOf<Long>()

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            super.onPageScrolled(position, positionOffset, positionOffsetPixels)
            // Keep Liquid Glass widgets aligned pixel-for-pixel with the live wallpaper while swiping pages
            invalidateGlassChildren(binding.homeViewPager)
        }

        override fun onPageSelected(position: Int) {
            super.onPageSelected(position)
            viewModel.currentHomePage.value = position
            updatePageIndicator(position)
            showIndicatorTemporarily()
        }

        override fun onPageScrollStateChanged(state: Int) {
            super.onPageScrollStateChanged(state)
            viewModel.isHomePagerScrolling.value = (state != ViewPager2.SCROLL_STATE_IDLE)
            if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                showIndicatorTemporarily(autoHide = false)
            } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                invalidateGlassChildren(binding.homeViewPager)
                showIndicatorTemporarily(autoHide = true)
            }
        }
    }

    private fun invalidateGlassChildren(view: View) {
        if (view is app.olauncher.ui.glass.LiquidGlassView) {
            view.invalidate()
            return
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                invalidateGlassChildren(view.getChildAt(i))
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomePagerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        viewModel = ViewModelProvider(requireActivity())[MainViewModel::class.java]

        applyIndicatorInsets()
        rebuildPageIds(prefs.widgetPageCount, preserveExisting = false)

        pagerAdapter = HomePagerAdapter(this)
        binding.homeViewPager.apply {
            adapter = pagerAdapter
            offscreenPageLimit = 1
            isUserInputEnabled = isWidgetPagingAllowed()
            registerOnPageChangeCallback(pageChangeCallback)
            reduceViewPagerSensitivity(this)
            attachEdgeSwipeRightDetector(this)
        }

        val initialPage = (viewModel.currentHomePage.value ?: 0)
            .coerceIn(0, (pageIds.size - 1).coerceAtLeast(0))
        binding.homeViewPager.setCurrentItem(initialPage, false)
        updatePageIndicator(initialPage)
        applyGlassChrome()

        initObservers()
    }

    private fun applyGlassChrome() {
        val glassOn = requireContext().isLiquidGlassEnabled()
        val isDark = requireContext().isDarkThemeOn()
        binding.pageIndicatorGlass.glassEnabled = glassOn
        binding.pageIndicatorGlass.cornerRadiusDp = LiquidGlassTokens.PILL_RADIUS_DP
        binding.pageIndicatorGlass.setBackdropSource(if (glassOn) binding.homeViewPager else null)
        binding.topEdgeScrim.visibility = if (glassOn) View.VISIBLE else View.GONE
        binding.bottomEdgeScrim.visibility = if (glassOn) View.VISIBLE else View.GONE
        if (glassOn) {
            binding.topEdgeScrim.background = createEdgeScrimDrawable(isTop = true, isDark = isDark)
            binding.bottomEdgeScrim.background = createEdgeScrimDrawable(isTop = false, isDark = isDark)
        }
    }

    private fun applyIndicatorInsets() {
        val baseBottomMargin = 20.dpToPx()
        ViewCompat.setOnApplyWindowInsetsListener(binding.pageIndicatorGlass) { indicator, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val lp = indicator.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                lp.bottomMargin = baseBottomMargin + navBottom
                indicator.layoutParams = lp
            }
            insets
        }
    }

    private fun isWidgetPagingAllowed(): Boolean =
        prefs.swipeLeftEnabled &&
            prefs.swipeLeftIsWidgetPage &&
            (viewModel.widgetPagerScrollEnabled.value != false)

    private fun syncPagerInputState() {
        val widgetPageEnabled = prefs.swipeLeftEnabled && prefs.swipeLeftIsWidgetPage
        binding.homeViewPager.isUserInputEnabled =
            widgetPageEnabled && (viewModel.widgetPagerScrollEnabled.value != false)
        // Only snap back to Page 0 when Widget Page mode itself is disabled, never during Move/Resize edit mode
        if (!widgetPageEnabled && binding.homeViewPager.currentItem != 0) {
            binding.homeViewPager.setCurrentItem(0, false)
        }
    }

    private fun initObservers() {
        viewModel.widgetPagerScrollEnabled.observe(viewLifecycleOwner) {
            syncPagerInputState()
        }

        viewModel.updateSwipeApps.observe(viewLifecycleOwner) {
            syncPagerInputState()
        }

        viewModel.glassConfigChanged.observe(viewLifecycleOwner) {
            applyGlassChrome()
            updatePageIndicator(binding.homeViewPager.currentItem)
        }

        viewModel.goToHomePage.observe(viewLifecycleOwner) {
            if (binding.homeViewPager.currentItem != 0) {
                val smooth = !noAnimations()
                binding.homeViewPager.setCurrentItem(0, smooth)
            }
        }

        viewModel.widgetPagesChanged.observe(viewLifecycleOwner) { targetPage ->
            val newCount = prefs.widgetPageCount
            val preserveExisting = newCount >= pageIds.size
            rebuildPageIds(newCount, preserveExisting = preserveExisting)
            pagerAdapter.notifyDataSetChanged()
            val clampedTarget = (targetPage ?: binding.homeViewPager.currentItem)
                .coerceIn(0, (pageIds.size - 1).coerceAtLeast(0))
            binding.homeViewPager.setCurrentItem(clampedTarget, !noAnimations())
            viewModel.currentHomePage.value = clampedTarget
            updatePageIndicator(clampedTarget)
            showIndicatorTemporarily()
        }
    }

    private fun rebuildPageIds(pageCount: Int, preserveExisting: Boolean) {
        if (preserveExisting && pageIds.isNotEmpty()) {
            while (pageIds.size < pageCount) {
                pageIds.add(nextWidgetPageId++)
            }
            while (pageIds.size > pageCount) {
                pageIds.removeAt(pageIds.lastIndex)
            }
        } else {
            pageIds.clear()
            pageIds.add(0L) // HomeFragment is always ID 0
            for (i in 1 until pageCount) {
                pageIds.add(nextWidgetPageId++)
            }
        }
    }

    private fun updatePageIndicator(selectedIndex: Int) {
        val container = binding.pageIndicator
        val count = pageIds.size
        if (container.childCount != count) {
            container.removeAllViews()
            val dotSize = 6.dpToPx()
            val dotMargin = 4.dpToPx()
            for (i in 0 until count) {
                val dot = View(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                        marginStart = dotMargin
                        marginEnd = dotMargin
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                    }
                }
                container.addView(dot)
            }
        }

        val activeColor = requireContext().getColorFromAttr(R.attr.primaryColor)
        val inactiveColor = requireContext().getColorFromAttr(R.attr.primaryColorTrans50)
        val dotSize = 6.dpToPx()
        val activeWidth = 18.dpToPx()
        val glassOn = requireContext().isLiquidGlassEnabled()
        for (i in 0 until container.childCount) {
            val dot = container.getChildAt(i)
            val isActive = i == selectedIndex
            val lp = dot.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                val targetW = if (glassOn && isActive) activeWidth else dotSize
                if (lp.width != targetW) {
                    lp.width = targetW
                    dot.layoutParams = lp
                }
            }
            val drawable = dot.background as? GradientDrawable
            drawable?.shape = GradientDrawable.RECTANGLE
            drawable?.cornerRadius = dotSize / 2f
            drawable?.setColor(if (isActive) activeColor else inactiveColor)
        }
    }

    private fun showIndicatorTemporarily(autoHide: Boolean = true) {
        indicatorHandler.removeCallbacks(hideIndicatorRunnable)
        val indicator = _binding?.pageIndicatorGlass ?: return
        indicator.animate().cancel()
        if (noAnimations()) {
            indicator.alpha = 1f
        } else {
            indicator.animate().alpha(1f).setDuration(150).start()
        }
        if (autoHide) {
            indicatorHandler.postDelayed(hideIndicatorRunnable, INDICATOR_HIDE_DELAY_MS)
        }
    }

    private fun fadeOutIndicator() {
        val indicator = _binding?.pageIndicatorGlass ?: return
        indicator.animate().cancel()
        if (noAnimations()) {
            indicator.alpha = 0f
        } else {
            indicator.animate().alpha(0f).setDuration(300).start()
        }
    }

    private fun noAnimations(): Boolean =
        requireContext().isEinkDisplay() || requireContext().isSystemAnimationsDisabled()

    /**
     * Raises ViewPager2's internal horizontal touchSlop so slightly diagonal vertical swipes
     * (opening the App Drawer or notification shade) don't steal focus and jiggle sideways.
     */
    private fun reduceViewPagerSensitivity(viewPager: ViewPager2, factor: Float = 2.4f) {
        try {
            val recyclerViewField = ViewPager2::class.java.getDeclaredField("mRecyclerView")
            recyclerViewField.isAccessible = true
            val recyclerView = recyclerViewField.get(viewPager) as? RecyclerView ?: return
            val touchSlopField = RecyclerView::class.java.getDeclaredField("mTouchSlop")
            touchSlopField.isAccessible = true
            val slop = touchSlopField.get(recyclerView) as? Int ?: return
            touchSlopField.set(recyclerView, (slop * factor).toInt())
        } catch (_: Exception) {
        }
    }

    /**
     * On Page 0, ViewPager2 cannot scroll left-of-0, so detect right-flings on the
     * internal RecyclerView and forward them to HomeFragment's Swipe Right shortcut.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachEdgeSwipeRightDetector(viewPager: ViewPager2) {
        val recyclerView = viewPager.getChildAt(0) as? RecyclerView ?: return
        val touchSlop = ViewConfiguration.get(requireContext()).scaledTouchSlop
        val minVelocity = ViewConfiguration.get(requireContext()).scaledMinimumFlingVelocity

        recyclerView.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            private var downX = 0f
            private var downY = 0f
            private var velocityTracker: VelocityTracker? = null
            private var trackingEdgeSwipe = false

            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                if (viewPager.currentItem != 0 || viewModel.widgetPagerScrollEnabled.value == false) {
                    reset()
                    return false
                }
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        reset()
                        downX = e.x
                        downY = e.y
                        trackingEdgeSwipe = true
                        velocityTracker = VelocityTracker.obtain().apply { addMovement(e) }
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (trackingEdgeSwipe) {
                            velocityTracker?.addMovement(e)
                        }
                    }

                    MotionEvent.ACTION_UP -> {
                        if (trackingEdgeSwipe) {
                            velocityTracker?.addMovement(e)
                            velocityTracker?.computeCurrentVelocity(1000)
                            val dx = e.x - downX
                            val dy = e.y - downY
                            val vx = velocityTracker?.xVelocity ?: 0f
                            val isRightSwipe = dx > SWIPE_DISTANCE_PX.coerceAtLeast(touchSlop * 2) &&
                                abs(dx) > abs(dy) * 1.3f &&
                                vx > minVelocity.coerceAtLeast(SWIPE_VELOCITY_THRESHOLD)
                            if (isRightSwipe && viewPager.currentItem == 0) {
                                viewModel.triggerSwipeRightOnHome.call()
                            }
                        }
                        reset()
                    }

                    MotionEvent.ACTION_CANCEL -> reset()
                }
                return false
            }

            private fun reset() {
                trackingEdgeSwipe = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        })
    }

    override fun onDestroyView() {
        indicatorHandler.removeCallbacks(hideIndicatorRunnable)
        binding.homeViewPager.unregisterOnPageChangeCallback(pageChangeCallback)
        _binding = null
        super.onDestroyView()
    }

    private inner class HomePagerAdapter(fragment: Fragment) : FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = pageIds.size

        override fun getItemId(position: Int): Long = pageIds[position]

        override fun containsItem(itemId: Long): Boolean = pageIds.contains(itemId)

        override fun createFragment(position: Int): Fragment {
            return if (position == 0) {
                HomeFragment()
            } else {
                WidgetPageFragment.newInstance(position)
            }
        }
    }

    companion object {
        private const val INDICATOR_HIDE_DELAY_MS = 1500L
        private const val SWIPE_DISTANCE_PX = 100
        private const val SWIPE_VELOCITY_THRESHOLD = 100
    }
}
