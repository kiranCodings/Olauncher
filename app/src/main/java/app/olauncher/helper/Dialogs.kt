package app.olauncher.helper

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.annotation.MenuRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import app.olauncher.data.Prefs
import app.olauncher.databinding.DialogBaseBinding
import app.olauncher.ui.glass.GlassMenuItem
import app.olauncher.ui.glass.GlassPopupMenu
import app.olauncher.ui.glass.LiquidGlassTokens
import app.olauncher.ui.glass.LiquidGlassView
import app.olauncher.ui.glass.isLiquidGlassEnabled

/**
 * Shows a floating Liquid Glass popup menu when Liquid Glass is enabled,
 * falling back to Olauncher's original [PopupMenu] when disabled.
 */
fun View.showPopupMenu(
    @MenuRes menuRes: Int = 0,
    configure: (Menu) -> Unit = {},
    onItemClick: (MenuItem) -> Unit,
): PopupMenu? {
    val popup = PopupMenu(context, this, Gravity.END)
    if (menuRes != 0) popup.menuInflater.inflate(menuRes, popup.menu)
    configure(popup.menu)

    if (!context.isLiquidGlassEnabled()) {
        popup.setOnMenuItemClickListener { item ->
            onItemClick(item)
            true
        }
        popup.show()
        return popup
    }

    val glassItems = buildList {
        for (i in 0 until popup.menu.size()) {
            val mi = popup.menu.getItem(i)
            if (mi.isVisible && mi.isEnabled) {
                add(GlassMenuItem(id = mi.itemId, title = mi.title?.toString().orEmpty()))
            }
        }
    }
    val backdrop = context.findActivity()?.findViewById<View>(android.R.id.content) ?: rootView
    GlassPopupMenu.show(
        context = context,
        anchor = this,
        items = glassItems,
        backdropSource = backdrop,
        preferStart = false,
    ) { id ->
        popup.menu.findItem(id)?.let { onItemClick(it) }
    }
    return null
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * App dialog: renders inside an [LiquidGlassView] (28dp corner radius, real live backdrop blur,
 * AGSL lens refraction & specular rim) when Liquid Glass is enabled, or Olauncher's classic
 * AlertDialog when disabled.
 */
class OlDialog(context: Context) : AlertDialog(context) {

    private var blur: WindowBlur? = null

    fun showRespectingStatusBar() {
        val window = window
        if (window == null || Prefs(context).showStatusBar) {
            show()
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            show()
            window.hideStatusBar()
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        if (window != null && context.isLiquidGlassEnabled()) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        blur = window?.let { WindowBlur(it).apply { fadeIn() } }
    }

    override fun dismiss() {
        val blur = blur ?: return super.dismiss()
        this.blur = null
        blur.fadeOut { super.dismiss() }
    }
}

/**
 * Builds a dialog using the app's own layout: wraps it in [LiquidGlassView] (28dp radius)
 * when Liquid Glass is ON so every dialog, confirmation, widget picker, and grid dialog shares
 * the exact Liquid Glass surface.
 */
fun Context.createDialog(
    @StringRes title: Int,
    @StringRes action: Int,
    @StringRes message: Int = 0,
    @StringRes neutral: Int = 0,
    onNeutral: () -> Unit = {},
    onAction: () -> Unit = {},
    destructiveAction: Boolean = false,
    content: ((ViewGroup) -> View)? = null,
): OlDialog {
    val dialog = OlDialog(this)
    val binding = DialogBaseBinding.inflate(LayoutInflater.from(dialog.context))
    binding.tvTitle.setText(title)
    binding.tvAction.setText(action)
    if (message != 0) {
        binding.tvMessage.setText(message)
        binding.tvMessage.isVisible = true
    }
    if (neutral != 0) {
        binding.tvNeutral.setText(neutral)
        binding.tvNeutral.isVisible = true
    }
    content?.let {
        binding.contentContainer.addView(it(binding.contentContainer))
        binding.contentContainer.isVisible = true
    }

    if (isLiquidGlassEnabled()) {
        val isDark = isDarkThemeOn()
        binding.tvTitle.setTextColor(if (isDark) LiquidGlassTokens.TEXT_DARK else LiquidGlassTokens.TEXT_LIGHT)
        binding.tvTitle.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        binding.tvMessage.setTextColor(if (isDark) LiquidGlassTokens.TEXT_SECONDARY_DARK else LiquidGlassTokens.TEXT_SECONDARY_LIGHT)
        binding.tvMessage.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        binding.tvAction.setTextColor(
            if (destructiveAction) LiquidGlassTokens.DESTRUCTIVE else LiquidGlassTokens.ACCENT
        )
        binding.tvAction.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        binding.tvNeutral.setTextColor(if (isDark) LiquidGlassTokens.TEXT_SECONDARY_DARK else LiquidGlassTokens.TEXT_SECONDARY_LIGHT)
        binding.tvNeutral.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

        val backdrop = findActivity()?.findViewById<View>(android.R.id.content)
        val glassContainer = LiquidGlassView(dialog.context).apply {
            cornerRadiusDp = LiquidGlassTokens.DIALOG_RADIUS_DP
            setBackdropSource(backdrop)
            addView(binding.root)
        }
        val outer = android.widget.FrameLayout(dialog.context).apply {
            setPadding(20.dpToPx(), 0, 20.dpToPx(), 0)
            addView(
                glassContainer,
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        dialog.setView(outer)
    } else {
        dialog.setView(binding.root)
    }

    binding.ivClose.setOnClickListener { dialog.dismiss() }
    binding.tvNeutral.setOnClickListener {
        onNeutral()
        dialog.dismiss()
    }
    binding.tvAction.setOnClickListener {
        onAction()
        dialog.dismiss()
    }
    return dialog
}

/** Title with a close icon, a message and a single action. */
fun Context.showMessageDialog(
    @StringRes title: Int,
    @StringRes message: Int,
    @StringRes action: Int,
    onAction: () -> Unit,
): OlDialog {
    val dialog = createDialog(title, action, message = message, onAction = onAction)
    dialog.showRespectingStatusBar()
    return dialog
}
