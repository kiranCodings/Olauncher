# liquidglass-Inspired Liquid Glass & Immersive UI Redesign Plan

## 1. Codebase Audit (Current Architecture)

- **UI Framework:** Pure Android **XML Views + ViewBinding + AppCompat 1.7 + Material 1.12** (`compileSdk 36`, `minSdk 24`). No Jetpack Compose, no Hilt, no Room.
- **License:** GPL-3.0 (same as liquidglass). We will **independently reimplement** the Liquid Glass visual language natively in Android Views/Canvas/`RenderEffect` so it integrates cleanly with Olauncher's architecture and minimal dependency footprint.
- **Screens in Scope:**
  1. `HomePagerFragment` — horizontal `ViewPager2` container + bottom page indicator.
  2. `HomeFragment` (Page 0) — clock, date, screen time, `homeApp1..8`, first-run tips, default-launcher prompt, `homeWidgetGrid`.
  3. `WidgetPageFragment` (Page 1+) — `WidgetGridLayout`, empty-page hint, Move/Resize overlay, `Done` pill.
  4. `AppDrawerFragment` — search bar (`SearchView`), `RecyclerView` app list, Private Space header, rename action.
  5. `SettingsFragment` — grouped cards (Appearance/Home/Gestures/Widgets/Footer) + all picker popups & dialogs.
  6. **All Dialogs & Menus:** `OlDialog` / `createDialog()` (`Dialogs.kt`), `WidgetPickerDialog`, `dialog_widget_grid_size.xml`, `dialog_text_size.xml`, `dialog_not_working.xml`, `PopupMenu` (`OlPopupMenu`).
  7. **All Toasts:** Centralized `showToast()` helper (`Utils.kt`).
- **Existing Reusable Primitives:**
  - `WindowBlur.kt` — Android 12+ (`API 31+`) cross-window `FLAG_BLUR_BEHIND` with dynamic availability listener and e-ink guard.
  - `rounded_rect_shade_color.xml`, `rounded_rectangle_dark.xml`, `rounded_primary_gradient.xml`, `bg_dialog.xml`.
  - `styles.xml` / `values-night/styles.xml` + `attrs.xml` theme tokens.
  - `Prefs.kt` (`SharedPreferences`), `MainActivity.kt` (`FLAG_LAYOUT_NO_LIMITS`), `MainViewModel.kt`.
- **Out of Scope (Not Present in Olauncher):** App folders, icon packs, separate backup/restore screen. We will not invent fake placeholder screens for features Olauncher does not have.

---

## 2. Design System Architecture (`Liquid Glass` Layer)

### Two Independent Top-Level Toggles
1. **Liquid Glass UI (`liquidGlassEnabled: Boolean`, default `true`):** Switches the visual system between **Liquid Glass** (layered translucent glass, optical rim highlight, specular top edge, live blur where supported) and **Standard** (existing Olauncher appearance). Switching never resets home apps, widgets, or grid settings.
2. **Full-screen Immersive Mode (`immersiveFullScreen: Boolean`, default `false`):** Independently hides both Android **status bar** and **navigation bar** using `WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` (API 30+) / sticky immersive flags (API 24–29), while allowing edge-to-edge layout behind bars and keeping gesture navigation usable.

### Appearance Presets & Fine-Grained Tokens
Stored in `Prefs.kt` and exposed via a single immutable `GlassConfig` model:
- **Presets (`glassPreset`):**
  - `BALANCED` (default) — moderate blur (`22dp`), subtle tint (`0.22`), clear specular rim (`0.42`).
  - `CLEAR` — lighter tint (`0.12`), stronger wallpaper visibility, crisp highlight (`0.52`).
  - `FROSTED` — stronger blur (`32dp`), higher separation tint (`0.36`), softer highlight (`0.28`).
- **Independent Controls:**
  - `glassTopEdgeEffect: Boolean` (default `true`) — subtle top wallpaper gradient scrim for clock/status readability.
  - `glassBottomEdgeEffect: Boolean` (default `true`) — subtle bottom gradient scrim for floating nav/indicator readability.
  - `glassBlurEnabled: Boolean` (default `true`) — enables `RenderEffect` / `FLAG_BLUR_BEHIND` on API 31+ (auto-fallback to translucent glass on API 24–30, battery saver, or e-ink).
  - `glassIntensity: Float` (`0.0f..1.0f`, default `0.6f`) — scales blur radius & surface depth.
  - `glassTintAlpha: Float` (`0.05f..0.60f`, default `0.22f`) — scales light/dark adaptive fill opacity.
  - `glassHighlightIntensity: Float` (`0.0f..1.0f`, default `0.42f`) — scales specular top-edge & border rim sheen.
  - `glassReducedMotion: Boolean` (default `false`, also respects `isEinkDisplay()` / `isSystemAnimationsDisabled()`) — disables spring/scale/fade animations.

### Centralized Glass Components (`app/src/main/java/app/olauncher/ui/glass/`)
1. **`GlassConfig.kt`:** Data class + `GlassPreset` enum + `fromPrefs(prefs)` + `applyPreset(preset)`.
2. **`GlassDrawable.kt`:** Reusable `Drawable` / `Canvas` renderer drawing true layered Liquid Glass:
   - Layer 1: Adaptive wallpaper-aware translucent fill (cool dark tint in dark mode, milky frost tint in light mode).
   - Layer 2: Soft inner vertical sheen gradient (brighter top edge, deeper bottom edge).
   - Layer 3: Fine optical hairline border (`0.75dp` gradient stroke: specular highlight top-left → subtle edge bottom-right).
   - Layer 4: Subtle specular top-lip reflection highlight.
   - Zero bitmaps, zero heavy shadows, hardware-accelerated, instant theme/intensity updates without recreating views.
3. **`GlassEffects.kt`:** Helper extensions:
   - `View.applyGlassSurface(config, cornerRadiusDp, isDark)` — applies `GlassDrawable` + API 31+ `RenderEffect` / elevation depth where appropriate (never per-list-item blur!).
   - `View.applyGlassPressFeedback(reducedMotion)` — subtle spring scale (`0.97f` on press) using `SpringAnimation` / `ViewPropertyAnimator` with `OvershootInterpolator`.
   - `Window.applyImmersiveSystemBars(enabled, showStatusBar)` — unified status/nav bar controller keeping gesture navigation working.
   - `EdgeScrimView` — lightweight gradient overlay for optional top/bottom immersive edge fades.
4. **`GlassToast.kt`:** Floating glass notification pill (status icon for info/success/warning/error + rounded `GlassDrawable` + smooth fade/scale entrance/exit), wired into existing `showToast()` in `Utils.kt` so **every** toast in Olauncher adopts Liquid Glass automatically when enabled.

---

## 3. Three-Stage Implementation Plan

### Stage 1 — Glass Design System, Home Screen, Floating Nav & App Drawer
**Files:**
- `[NEW]` `app/src/main/java/app/olauncher/ui/glass/GlassConfig.kt`
- `[NEW]` `app/src/main/java/app/olauncher/ui/glass/GlassDrawable.kt`
- `[NEW]` `app/src/main/java/app/olauncher/ui/glass/GlassEffects.kt`
- `[MODIFY]` `Prefs.kt`, `MainViewModel.kt` (add `glassConfigChanged = SingleLiveEvent<Unit?>()` and `immersiveChanged = SingleLiveEvent<Unit?>()`).
- `[MODIFY]` `MainActivity.kt` — apply `immersiveFullScreen` cleanly in `onStart()`/`onResume()`/`onWindowFocusChanged()` and observe `immersiveChanged`.
- `[MODIFY]` `HomePagerFragment.kt` + `fragment_home_pager.xml` — replace plain bottom dot row with a **floating glass pill indicator** (animated active capsule, subtle rim highlight, optional top/bottom edge scrims). Keep Page 0 / Widget Page paging behavior 100% intact.
- `[MODIFY]` `HomeFragment.kt` — apply optional top/bottom edge scrims and glass surface styling on the Page 0 resize `Done` pill & widget menu; preserve exact Page 0 minimalist text layout and gestures.
- `[MODIFY]` `WidgetPageFragment.kt` + `WidgetGridLayout.kt` — apply glass styling to empty-page pill hint (subtle!), resize `Done` pill, and optional glass frame/rim behind hosted widgets (respecting `glassConfig`).
- `[MODIFY]` `AppDrawerFragment.kt` + `fragment_app_drawer.xml` — add floating **Glass Search Bar** pill with subtle rim highlight, smooth backdrop scrim/blur (reusing single root backdrop layer, **never** blurring each RecyclerView row!), and smooth entrance/exit transitions.

### Stage 2 — Settings Redesign, Dialogs, Popups & Toasts
**Files:**
- `[NEW]` `app/src/main/java/app/olauncher/ui/glass/GlassToast.kt`
- `[NEW]` `app/src/main/res/layout/view_glass_toast.xml`
- `[NEW]` `app/src/main/res/layout/dialog_liquid_glass.xml` (dedicated **Liquid Glass & Immersive** customization sheet/dialog with presets `Balanced / Clear / Frosted`, Liquid Glass ON/OFF, Full-screen Immersive ON/OFF, Top/Bottom edge effects, Background blur ON/OFF, Reduced motion ON/OFF, and sliders for Glass intensity, Glass tint, and Edge highlight intensity — live-updating immediately!).
- `[MODIFY]` `Dialogs.kt` (`OlDialog`, `showPopupMenu`) — when Liquid Glass is enabled, apply `GlassDrawable` background + `WindowBlur` + smooth scale/fade entrance to **every** dialog (`createDialog`, `WidgetPickerDialog`, `dialog_widget_grid_size`, `dialog_text_size`, `dialog_not_working`) and **every** `PopupMenu`.
- `[MODIFY]` `Utils.kt` — route `Context.showToast()` through `GlassToast` when `liquidGlassEnabled` is `true` (falling back to native `Toast` when disabled or when no Activity window is attached).
- `[MODIFY]` `SettingsFragment.kt` + `fragment_settings.xml` + `layout-land/fragment_settings.xml` — apply `GlassDrawable` to every grouped settings card (Appearance, Home, Gestures, Widgets), add **Liquid Glass & Immersive** row under **Appearance**, polish typography/spacing/press feedback, and ensure **every** existing setting and default value stays untouched.

### Stage 3 — Performance, Fallback Verification & Live Emulator Testing
- **Performance guardrails:**
  - Single reusable `GlassDrawable` per surface (no allocation inside `onDraw`).
  - No blur applied per `RecyclerView` row or per launcher icon.
  - Automatic translucent fallback on API 24–30, e-ink displays, and system blur-disabled state.
  - Respect `glassReducedMotion` / `isSystemAnimationsDisabled()`.
- **Build & Automated Tests:**
  - Add JUnit tests for `GlassConfig` presets, clamping, and persistence defaults (`GlassConfigTest.kt`).
  - Run `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon`.
- **Live Emulator Verification (Android 13 / Pixel 6 / `-gpu host`):**
  - Capture screenshots of: Page 0 (glass pill + scrims), Widget Page (glass `Done` pill & widget menu), App Drawer (floating glass search bar), Settings (grouped glass cards), **Liquid Glass & Immersive** dialog (presets + sliders), Widget Picker dialog, Glass Toast pill, **Liquid Glass OFF** fallback (Standard Olauncher), and **Full-screen Immersive Mode ON**.
  - Verify zero crashes in `logcat`, zero clipped layouts, readable contrast, and persistence across app restart.

---

## 4. Rollback & Compatibility Guarantee
- Toggling **Liquid Glass Interface → OFF** instantly restores Olauncher's exact standard look without losing any app slots, widget placements, grid sizes, or swipe settings.
- **Full-screen Immersive Mode** is strictly separate from **Liquid Glass**, defaulting to `false` so system bars behave normally until the user opts in.
- Default `Swipe left` → `Widget Page` and Page 0 direct widget placement remain 100% preserved.
