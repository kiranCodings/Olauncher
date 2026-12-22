# Olauncher — Liquid Glass & Widgets Fork

A minimal, ad-free Android launcher fork of [Olauncher](https://github.com/tanujnotes/Olauncher) focused on **Liquid Glass visuals**, **multi-page resizable widgets**, and **payment-app-friendly privacy** (no Accessibility Service, no Screen Time tracking, no background wallpaper workers).

## Screenshots

| App Drawer (Liquid Glass) | Long-Press Action Menu |
| :---: | :---: |
| <img src="docs/screenshots/app_drawer_glass.png" alt="Liquid Glass App Drawer" width="260" /> | <img src="docs/screenshots/app_drawer_menu.png" alt="App Drawer Context Menu" width="260" /> |

| Widget Picker (Frosted Glass) | Widget Page & Floating Menu |
| :---: | :---: |
| <img src="docs/screenshots/widget_picker_glass.png" alt="Liquid Glass Widget Picker" width="260" /> | <img src="docs/screenshots/widget_page_menu.png" alt="Widget Page Floating Menu" width="260" /> |

| Settings (Clean Fork) | Gestures, Widgets & Grid Size |
| :---: | :---: |
| <img src="docs/screenshots/settings_top.png" alt="Liquid Glass Settings Top" width="260" /> | <img src="docs/screenshots/settings_bottom.png" alt="Liquid Glass Settings Bottom" width="260" /> |

---

## What Changed & Why

### 1. Liquid Glass UI System (Toggleable)
- **What:** Added a single **Liquid Glass** ON/OFF toggle in Settings powered by GPU-accelerated backdrop blur, subtle lens edge refraction, specular highlights, and rounded glass surfaces (`LiquidGlassView`, `GlassPopupMenu`, `GlassToast`).
- **Why:** Keeps Olauncher's clean typography and minimalism while giving the App Drawer, Search bar, Settings cards, Widget picker, context menus, and popups a crisp modern frosted-glass look over colorful wallpapers. Turning it OFF restores the classic solid theme.

### 2. Multi-Page Home Screen & Resizable Widgets
- **What:**
  - Converted the home screen into a swipeable `ViewPager2` with **Page 0** keeping the minimalist text home screen and **Page 1+** hosting customizable Android widget pages.
  - Added **Widget Page as the default swipe-left option** (configurable back to any app at any time).
  - Enabled placing **widgets directly on the home page** alongside your clock, date, and app list — including the top-right space next to the clock/date.
  - Added customizable **Widget Grid Size** (`3–6` columns × `4–10` rows) with automatic widget reflow and dense-grid sizing so `2×2` and larger widgets don't get cropped.
  - Fixed `ViewPager2` diagonal swipe-up sensitivity so the App Drawer opens reliably on the first swipe, and prevented phantom `Move / Resize / Remove` popups while scrolling between pages.
- **Why:** Lets you keep a distraction-free main page while still having full Android widgets (Calendar, UPI/scanner, tasks, etc.) one swipe away or tucked into free space on your home screen.

### 3. Double-Tap to Lock Without Accessibility (Payment / Banking App Safe)
- **What:**
  - **Completely removed `MyAccessibilityService` (`BIND_ACCESSIBILITY_SERVICE`)** from the APK.
  - Added **Immersive Timeout Lock** (`TimeoutLockHelper`, using `WRITE_SETTINGS`) as the recommended double-tap lock mode: hides the status/navigation bars, smoothly fades to black (`550ms`) with dimmed brightness, briefly lowers `SCREEN_OFF_TIMEOUT` so Android sleeps naturally, and automatically restores your original timeout, brightness, and system bars on screen off (or tap to cancel).
  - Kept **Device Admin (`lockNow()`)** as an optional instant fallback inside the Settings popup (`Off` / `Timeout (keeps fingerprint)` / `Device Admin (instant, PIN)`).
- **Why:** Banking and UPI apps block devices with **any** third-party Accessibility Service enabled, while Device Admin `lockNow()` disables fingerprint/face unlock for the next unlock. Timeout Lock avoids both issues — **payment apps work normally and fingerprint unlock stays enabled**.

### 4. Stripped Unneeded Permissions, Features & Clutter
- **Removed Screen Time / Usage Stats** (`PACKAGE_USAGE_STATS` permission, `tvScreenTime` view on Home, and Settings toggle): fewer sensitive permissions and frees up the top-right home grid slot for widgets.
- **Removed Daily / Rotational Wallpapers** (`WallpaperWorker` background `WorkManager` job and Settings toggle): no background network/wallpaper switching.
- **Cleaned Settings:** Removed upstream promotional links, Pro upsells, Twitter/X, Privacy/Rate/Share links, and the Notes app footer. Only this fork's GitHub link remains.

---

## Permissions Summary

| Permission | Purpose |
| :--- | :--- |
| `QUERY_ALL_PACKAGES` | Standard launcher permission to list installed apps |
| `WRITE_SETTINGS` | Optional — used only by **Timeout Lock** to briefly sleep the screen while keeping fingerprint unlock |
| `MANAGE_EXTERNAL_STORAGE` | Optional — lets **Liquid Glass** read the live wallpaper for backdrop blur on Android 13–16 |
| `BIND_DEVICE_ADMIN` | Optional — fallback instant lock mode (if chosen instead of Timeout Lock) |
| `SET_WALLPAPER`, `READ_MEDIA_IMAGES`, `EXPAND_STATUS_BAR`, `REQUEST_DELETE_PACKAGES`, `SET_ALARM`, `ACCESS_HIDDEN_PROFILES`, `INTERNET` | Standard launcher features |

No Accessibility Service. No Usage Stats / Screen Time tracking.

---

## Build & Install

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## License

Licensed under **GNU GPLv3** — see the upstream [Olauncher](https://github.com/tanujnotes/Olauncher) project by [@tanujnotes](https://x.com/tanujnotes) for original credits and license terms.
