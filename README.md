# FreshAir TV

> **All hits, zero commercials.**

A fast, clutter-free Android TV / Google TV home experience built on [CleanYourTV](https://github.com/Gathin23/cleanyourtv) and customized for **Google Chromecast with Google TV 4K (`sabrina`, Android 14)**.

---

## Before & After

| Stock Google TV Home | FreshAir TV Home |
|---|---|
| ![Stock Google TV home screen](docs/images/before-stock.png) | ![FreshAir TV custom home screen](docs/images/after-home.png) |

---

## What FreshAir TV Does

- **Zero ads & telemetry cleanup (non-destructive)**: Uses `pm disable-user --user 0` (never `pm uninstall`) to silence Google TV telemetry, feedback, and Privacy Sandbox services while keeping Google Assistant, Cast receiver, and Google Photos Ambient screensaver intact.
- **AdGuard Private DNS**: System-wide tracker blocking via `dns.adguard-dns.com`.
- **Full-Screen Scrollable & Clickable SofaDrop Hero**: Binds to Projectivy `WALLPAPER_PROVIDER` plugins (such as **SofaDrop**) via AIDL, renders full-screen behind the top bar and dock with legibility scrims, highlights the active `‹` / `›` arrow (`›` by default, or `‹` when browsing left) when focused, fades out cleanly when scrolling down to **Continue watching**, and launches trailers directly in **SmartTube**.
- **Lazy-Loaded Page 2 (`Personal Pulse & Watchlist`)**: Accessed from the top-left **Pulse** pill (only fetches when opened; zero background polling on the family Home screen):
  - **2:3 Portrait Watchlist & Trending Row**: Syncs your IMDb watchlist export (`tools/sync_personal_feed.py`) + TMDB trending movies with watchlist/trending badges and region-aware streaming service icons (`CA`, `US`, `GB`, `IN`, `AU`, `DE`, `FR`, `JP`).
  - **SofaDrop-Style Movie Detail Modal**: Clicking any poster opens a frosted-glass backdrop card with `2:3` poster, rating, year, runtime, genres, streaming or rent/buy providers for your region, 4-line synopsis, circular cast photos + names, and **Watch trailer** in SmartTube.
  - **Dynamic Per-App Recommendation Shelves**: Automatically discovers installed apps publishing Android TV `PreviewPrograms` (e.g., Apple TV, Prime Video, Tubi, Pluto TV, Plex) and gives each app its own row.
  - **YouTube Subscriptions & Reddit Memes**: Optional modular shelves (configurable in **Launcher settings → Personal Pulse**) with SmartTube playback and fullscreen meme lightbox.
- **Clean, Compact Top Bar**: Greeting line removed, clock & date raised to `14dp` top padding, and compact icon-only pills for **Pulse**, **Ambient** (Google Photos screensaver), **Wi-Fi**, and **Settings**.
- **Enlarged 7-Column Dock**: Bigger tiles, hidden overlapping dock titles (`dock_title = false`), and a bolder white selection rim (`2.5dp`), stronger outer glow, and `1.15x` focus zoom.
- **Continue Watching Row**: Embedded directly below the dock and above the app grid, pulling from Android TV `WatchNextPrograms` and `PreviewPrograms` (`READ_TV_LISTINGS`) with progress bars, `‹` / `›` scroll arrows, and `Bitmap.Config.HARDWARE` poster caching.
- **Bottom App Library**: Horizontal app drawer at the bottom of Home with `‹` / `›` scroll arrows, **OK** to launch any app (even those hidden from Home), and **Hold OK** for options.
- **Remote Button Remapping**: YouTube button (`190`) → **SmartTube**, Netflix button (`191`) → **Netflix**.
- **Community App Pairing (HackerTube → SmartTube)**: Pairs seamlessly with customized community apps like **HackerTube** (*Fresh HN* with `Newest`, `Top (7d)`, and `Top (30d)` filters handing playback off to **SmartTube**).

| Personal Pulse & Watchlist (Page 2) | SofaDrop-Style Movie Modal |
|---|---|
| ![Personal Pulse & Watchlist page](docs/images/pulse-page.png) | ![Movie detail modal with streaming providers and cast](docs/images/pulse-modal.png) |

| Continue Watching | App Library | HackerTube (Fresh HN) |
|---|---|---|
| ![Continue watching row](docs/images/continue-watching.png) | ![App library popover](docs/images/app-library.png) | ![HackerTube Fresh HN view](docs/images/hackertube.png) |

See [docs/FEATURES.md](docs/FEATURES.md) for the full technical breakdown and configuration keys.

---

## Build & Install

Requires JDK 17, Android SDK Platform 34 (`build-tools;34.0.0`), Python 3 (`tools/venv`), and Wireless/USB debugging enabled on the TV.

```bash
# 1. Set up Python helper environment
python3 -m venv tools/venv
tools/venv/bin/pip install -r tools/requirements.txt

# 2. Run launcher unit tests, lint, and release APK build
cd launcher
./gradlew --no-daemon testReleaseUnitTest lintRelease assembleRelease
cd ..

# 3. Install in Redirect mode (keeps built-in casting working) & grant Watch Next access
TV_HOST=<tv-ip> bash work/build-and-install-tv.sh

# 4. Optional: push the scenes theme (wallpaper rotation)
TV_HOST=<tv-ip> bash tools/theme.sh themes/scenes
```

> [!NOTE]
> On macOS, stock `adb` can be blocked from reaching local LAN IPs by Local Network privacy. Use [`tools/relay.py`](tools/relay.py) for `adb pair` / `adb connect` / `adb tcpip 5555`, then run [`tools/tv.py`](tools/tv.py) and [`tools/b64push.py`](tools/b64push.py).

---

## Restoring & Closing ADB

- **Undo all disabled packages & Private DNS**:
  ```bash
  TV_HOST=<tv-ip> bash work/restore-all.sh
  ```
- **Close ADB when finished**: Turn **Wireless debugging** and **USB debugging** off in Developer options, revoke ADB authorizations, reboot the TV, and verify port `5555` is closed:
  ```bash
  tools/venv/bin/python -I tools/adb-closed.py <tv-ip>
  ```

---

## Credits & References

- Built on [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) (MIT License) — TV debloating safety rails, Home guard, `tools/tv.py`, `tools/disable.sh`, `tools/restore.sh`, and base launcher.
- Detailed feature & implementation notes: [docs/FEATURES.md](docs/FEATURES.md) · [docs/watch-next.md](docs/watch-next.md) · [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md)
