# FreshAir TV Features & Architecture

> **All hits, zero commercials.**
> Built on [CleanYourTV](https://github.com/Gathin23/cleanyourtv) and tuned for **Google Chromecast with Google TV 4K (`sabrina`, Android 14 / SDK 34)**.

---

## 1. Full-Screen Scrollable & Clickable SofaDrop Hero
- **Files**: [`ProjectivyWallpapers.java`](../launcher/app/src/main/java/com/gathin/tvhome/ProjectivyWallpapers.java), [`WallpaperPlayer.java`](../launcher/app/src/main/java/com/gathin/tvhome/WallpaperPlayer.java), [`LauncherSettingsActivity.java`](../launcher/app/src/main/java/com/gathin/tvhome/LauncherSettingsActivity.java), [`MainActivity.java`](../launcher/app/src/main/java/com/gathin/tvhome/MainActivity.java)
- **How it works**:
  - Discovers Projectivy-compatible wallpaper providers (`tv.projectivy.plugin.WALLPAPER_PROVIDER`, e.g., **SofaDrop**) and binds via `IWallpaperProviderService` AIDL.
  - Caches up to `12` images (`wp_00_*.jpg`–`wp_11_*.jpg`) locally alongside `captions.txt` and `actions.txt` (via a dedicated `readActions()` reader that preserves full intent/deep-link URIs).
  - Renders **full-screen (`MATCH_PARENT × MATCH_PARENT`)** behind the top bar and 7-column dock with top and bottom legibility scrims (`setHeroScroll()` fades it out completely when scrolling down to **Continue watching** or the app grid so background text never collides with row titles).
  - **D-pad navigation**:
    - **Up** from the dock focuses the SofaDrop hero and highlights the active `‹` / `›` arrow (`›` by default, or `‹` if you last browsed left) instead of drawing a full-screen border.
    - **Left / Right** cycles smoothly through cached SofaDrop titles on a background `decoder` thread (with sequence cancellation for rapid taps).
    - **OK** launches the title's `actionUri` (opening trailers directly in **SmartTube**).

---

## 2. Clean, Compact Top Bar
- **Files**: [`activity_main.xml`](../launcher/app/src/main/res/layout/activity_main.xml), [`config.xml`](../launcher/app/src/main/res/values/config.xml), [`ic_ambient.xml`](../launcher/app/src/main/res/drawable/ic_ambient.xml), [`MainActivity.java`](../launcher/app/src/main/java/com/gathin/tvhome/MainActivity.java)
- **Features**:
  - Greeting banner (`GOOD MORNING / AFTERNOON / EVENING`) is hidden to reclaim vertical space; clock and date sit cleanly at the top (`14dp` top padding).
  - **Icon-only top-right buttons** (`icon_only_buttons = true`, `wifi_label_width = 0`):
    - **Ambient** (`show_ambient_pill = true`): launches Google Photos Ambient screensaver (`com.google.android.pano.action.SLEEP`, fallback to `Somnambulator` / `ClockActivity`); **Hold OK** opens Ambient settings.
    - **Wi-Fi**: displays connection status and opens Wi-Fi settings.
    - **Settings**: opens system Settings; **Hold OK** opens **Launcher settings** (theme/wallpaper/SofaDrop addon configuration, dock edit, reorder mode).
  - **Inputs pill** hidden (`show_inputs_pill = false`) for streaming-only sticks.

---

## 3. Enlarged 7-Column Dock & Prominent Selection
- **Files**: [`AppAdapter.java`](../launcher/app/src/main/java/com/gathin/tvhome/AppAdapter.java), [`GlassView.java`](../launcher/app/src/main/java/com/gathin/tvhome/GlassView.java), [`activity_main.xml`](../launcher/app/src/main/res/layout/activity_main.xml), [`config.xml`](../launcher/app/src/main/res/values/config.xml)
- **Features**:
  - 7-column dock (`columns = 7`) with reduced outer screen margins (`36dp`), taller `1.18x` tile height, and enlarged icon scaling (`0.72f` / `0.64f`).
  - Floating dock title disabled (`dock_title = false`) so app names never overlap the SofaDrop hero card.
  - Prominent focus highlight: `2.5dp` pure white rim (`#FFFFFFFF`), stronger outer glow (`0x55`), and `1.15x` focus zoom.

---

## 4. Continue Watching Row
- **Files**: [`ContinueWatching.java`](../launcher/app/src/main/java/com/gathin/tvhome/ContinueWatching.java), [`ContinueRowAdapter.java`](../launcher/app/src/main/java/com/gathin/tvhome/ContinueRowAdapter.java), [`AppAdapter.java`](../launcher/app/src/main/java/com/gathin/tvhome/AppAdapter.java), [`item_continue_row.xml`](../launcher/app/src/main/res/layout/item_continue_row.xml), [`item_continue_card.xml`](../launcher/app/src/main/res/layout/item_continue_card.xml), [`continue_card_bg.xml`](../launcher/app/src/main/res/drawable/continue_card_bg.xml), [`AndroidManifest.xml`](../launcher/app/src/main/AndroidManifest.xml)
- **Features**:
  - Positioned directly below the 7-column dock and above the remaining app grid (`show_continue_watching = true`).
  - Queries Android TV `WatchNextPrograms` (`content://android.media.tv/watch_next_program`) and `PreviewPrograms` / `Channels` using `android.permission.READ_TV_LISTINGS` with explicit projections and no `WHERE` clause (safe across Google TV 14 builds).
  - Shows episode/app metadata, playback progress bar, `‹` / `›` horizontal scroll arrows, and uploads cached posters to `Bitmap.Config.HARDWARE`.
  - Automatically hides when empty or during tile reorder mode, and skips redundant `notifyDataSetChanged()` calls when items haven't changed.

---

## 5. Bottom App Library
- **Files**: [`AppLibraryDialog.java`](../launcher/app/src/main/java/com/gathin/tvhome/AppLibraryDialog.java), [`config.xml`](../launcher/app/src/main/res/values/config.xml)
- **Features**:
  - Enabled at the bottom of the Home grid (`app_library = true`, `show_library_pill = true`).
  - **Consistent click & hold** (`library_ok_opens = true`): pressing **OK** opens any app (including apps removed from Home), while **Hold OK** opens the options menu (*Add to Home* / *Remove from Home* / *App info*).
  - Displays `‹` / `›` horizontal scroll arrows based on `canScrollHorizontally(-1)` / `canScrollHorizontally(1)`.

---

## 6. De-bloating, Redirect Mode & Remote Keys
- **Files**: [`config.xml`](../launcher/app/src/main/res/values/config.xml), [`tools/disable.sh`](../tools/disable.sh), [`tools/restore.sh`](../tools/restore.sh), [`docs/watch-next.md`](watch-next.md)
- **Features**:
  - **Disable, never uninstall** (`pm disable-user --user 0`) for telemetry, feedback, and Privacy Sandbox bloat, leaving Google Assistant, Cast (`mediashell`), Google Ambient (`dreamx` / `backdrop`), and firmware updaters intact.
  - **Redirect mode** (`stock_home_redirect = com.google.android.apps.tv.launcherx`, `restore_key_services = true`) preserves built-in Chromecast phone casting.
  - **Remote button remapping** (`app_keys`): YouTube button (`190`) → SmartTube (`app.smarttube.fdroid`), Netflix button (`191`) → Netflix (`com.netflix.ninja`).
  - **AdGuard Private DNS**: `dns.adguard-dns.com` (`private_dns_mode = hostname`).

---

## 7. Page 2: Personal Pulse & Watchlist
- **Files**: [`PulseActivity.java`](../launcher/app/src/main/java/com/gathin/tvhome/PulseActivity.java), [`PersonalPulse.java`](../launcher/app/src/main/java/com/gathin/tvhome/PersonalPulse.java), [`activity_pulse.xml`](../launcher/app/src/main/res/layout/activity_pulse.xml), [`dialog_pulse_movie.xml`](../launcher/app/src/main/res/layout/dialog_pulse_movie.xml), [`item_pulse_poster.xml`](../launcher/app/src/main/res/layout/item_pulse_poster.xml), [`TopFade.java`](../launcher/app/src/main/java/com/gathin/tvhome/TopFade.java), [`tools/sync_personal_feed.py`](../tools/sync_personal_feed.py), [`.github/workflows/update-personal-feed.yml`](../.github/workflows/update-personal-feed.yml)
- **Features**:
  - **Zero impact on Home**: Never runs network requests or background timers on `MainActivity`; `personal-feed.json` is fetched lazily with a 30-minute session/SharedPreferences cache only when **Pulse** is opened.
  - **2:3 Portrait Watchlist & Trending Shelf**: Combines your IMDb watchlist (`docs/data/imdb-watchlist.csv`) and TMDB daily trending movies, showing watchlist/trending badges and region-aware streaming service logo icons (`providerLogos` / `rentProviderLogos`).
  - **SofaDrop-Style Movie Detail Modal**: Frosted-glass `820dp` modal with `w780` backdrop artwork, `2:3` poster, rating, year, runtime, genres, streaming / rent-buy status for the active region, 4-line overview, circular cast avatars + names, and **Watch trailer** in SmartTube.
  - **Dynamic Per-App Shelves**: Uses `ContinueWatching.loadAppRecommendationShelves()` to group installed apps' `PreviewPrograms` into separate rows automatically as apps are installed or removed.
  - **Modular Toggles & Region Picker**: Configurable in **Launcher settings** (`PulseActivity` enable/disable, streaming region `CA`/`US`/`GB`/`IN`/`AU`/`DE`/`FR`/`JP`, and individual toggles for Movies, App Recommendations, YouTube, and Memes).
