package com.gathin.tvhome;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Log;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Reads Android TV's Watch Next and Preview Channel rows (requires {@code READ_TV_LISTINGS}) and loads
 * their widescreen poster artwork asynchronously into a small in-memory cache.
 */
final class ContinueWatching {

    private static final String TAG = "TvHome.Continue";
    static final String PERMISSION = "android.permission.READ_TV_LISTINGS";
    private static final Uri WATCH_NEXT_URI = Uri.parse("content://android.media.tv/watch_next_program");
    private static final Uri CHANNELS_URI = Uri.parse("content://android.media.tv/channel");
    private static final Uri PREVIEW_URI = Uri.parse("content://android.media.tv/preview_program");
    private static final int MAX_ITEMS = 20;

    private static final String[] WATCH_NEXT_COLS = {
            "_id", "package_name", "title", "episode_title",
            "season_display_number", "episode_display_number",
            "poster_art_uri", "thumbnail_uri", "intent_uri",
            "watch_next_type", "last_engagement_time_utc_millis",
            "last_playback_position_millis", "duration_millis"
    };
    private static final String[] CHANNEL_COLS = {"_id", "package_name", "display_name"};
    private static final String[] PREVIEW_COLS = {
            "_id", "channel_id", "package_name", "title", "episode_title",
            "season_display_number", "episode_display_number",
            "poster_art_uri", "thumbnail_uri", "intent_uri",
            "last_playback_position_millis", "duration_millis", "weight"
    };

    static final class Item {
        final String pkg;
        final String title;
        final String subtitle;
        final String posterUri;
        final String intentUri;
        final long timestampMs;
        final float progress;

        Item(String pkg, String title, String subtitle, String posterUri,
             String intentUri, long timestampMs, float progress) {
            this.pkg = pkg;
            this.title = title;
            this.subtitle = subtitle;
            this.posterUri = posterUri;
            this.intentUri = intentUri;
            this.timestampMs = timestampMs;
            this.progress = progress;
        }
    }

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(10 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private static final ExecutorService IMAGE_LOADER = Executors.newFixedThreadPool(2);

    private ContinueWatching() {}

    static boolean hasPermission(Context context) {
        return context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    static List<Item> load(Context context) {
        if (!hasPermission(context)) return Collections.emptyList();
        ContentResolver cr = context.getContentResolver();
        PackageManager pm = context.getPackageManager();
        Map<String, String> appLabels = new HashMap<>();

        List<Item> watchNext = new ArrayList<>();
        Set<String> seenIntents = new HashSet<>();

        // Query without selection: callers without ACCESS_ALL_EPG_DATA get SecurityException on any WHERE clause.
        try (Cursor c = cr.query(WATCH_NEXT_URI, WATCH_NEXT_COLS, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    Item item = readWatchNextRow(c, pm, appLabels);
                    if (item != null && seenIntents.add(item.intentUri)) {
                        watchNext.add(item);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "WatchNext query failed", e);
        }
        Collections.sort(watchNext, (a, b) -> Long.compare(b.timestampMs, a.timestampMs));

        List<Item> continueChannels = new ArrayList<>();
        List<Item> fallbackPreview = new ArrayList<>();
        readPreviewChannels(cr, pm, appLabels, seenIntents, continueChannels, fallbackPreview);

        List<Item> out = new ArrayList<>(MAX_ITEMS);
        for (Item item : watchNext) {
            out.add(item);
            if (out.size() >= MAX_ITEMS) return out;
        }
        for (Item item : continueChannels) {
            out.add(item);
            if (out.size() >= MAX_ITEMS) return out;
        }
        // On devices like Chromecast GTV where Watch Next is empty and apps such as YouTube only expose
        // preview channels, surface recent preview picks so the row stays useful.
        if (out.isEmpty()) {
            for (Item item : fallbackPreview) {
                out.add(item);
                if (out.size() >= MAX_ITEMS) break;
            }
        }
        return out;
    }

    static final class AppShelf {
        final String pkg;
        final String appLabel;
        final List<Item> items;

        AppShelf(String pkg, String appLabel, List<Item> items) {
            this.pkg = pkg;
            this.appLabel = appLabel;
            this.items = items;
        }
    }

    /** Returns one dynamic shelf per installed app that publishes PreviewPrograms. */
    static List<AppShelf> loadAppRecommendationShelves(Context context, int maxPerApp) {
        if (!hasPermission(context)) return Collections.emptyList();
        ContentResolver cr = context.getContentResolver();
        PackageManager pm = context.getPackageManager();
        Map<String, String> appLabels = new HashMap<>();
        Set<String> seenIntents = new HashSet<>();
        List<Item> continueChannels = new ArrayList<>();
        List<Item> recs = new ArrayList<>();
        readPreviewChannels(cr, pm, appLabels, seenIntents, continueChannels, recs);

        Map<String, List<Item>> byPkg = new HashMap<>();
        for (Item item : recs) {
            if (item.pkg.isEmpty() || !isInstalled(pm, item.pkg)) continue;
            List<Item> list = byPkg.get(item.pkg);
            if (list == null) {
                list = new ArrayList<>();
                byPkg.put(item.pkg, list);
            }
            if (list.size() < maxPerApp) list.add(item);
        }
        List<AppShelf> shelves = new ArrayList<>(byPkg.size());
        for (Map.Entry<String, List<Item>> entry : byPkg.entrySet()) {
            String label = appLabel(pm, appLabels, entry.getKey());
            shelves.add(new AppShelf(entry.getKey(), label.isEmpty() ? entry.getKey() : label, entry.getValue()));
        }
        Collections.sort(shelves, (a, b) -> a.appLabel.compareToIgnoreCase(b.appLabel));
        return shelves;
    }

    private static Item readWatchNextRow(Cursor c, PackageManager pm, Map<String, String> appLabels) {
        String title = str(c, 2);
        String intentUri = str(c, 8);
        if (title.isEmpty() || intentUri.isEmpty()) return null;
        String pkg = str(c, 1);
        if (pkg.isEmpty()) pkg = packageFromIntent(intentUri);
        int type = c.isNull(9) ? 0 : c.getInt(9);
        long pos = c.isNull(11) ? 0 : c.getLong(11);
        long dur = c.isNull(12) ? 0 : c.getLong(12);
        if (type == 0 && dur > 0 && pos >= dur * 0.97f) return null;
        float progress = dur > 0 && pos > 0 ? Math.min(1f, Math.max(0.02f, pos / (float) dur)) : -1f;
        String poster = str(c, 6);
        if (poster.isEmpty()) poster = str(c, 7);
        long ts = c.isNull(10) ? 0 : c.getLong(10);
        String subtitle = buildSubtitle(str(c, 4), str(c, 5), str(c, 3), appLabel(pm, appLabels, pkg));
        return new Item(pkg, title, subtitle, poster, intentUri, ts, progress);
    }

    private static void readPreviewChannels(ContentResolver cr, PackageManager pm, Map<String, String> appLabels,
                                            Set<String> seenIntents, List<Item> continueOut, List<Item> fallbackOut) {
        Map<Long, String> channelNames = new HashMap<>();
        try (Cursor ch = cr.query(CHANNELS_URI, CHANNEL_COLS, null, null, null)) {
            if (ch != null) {
                while (ch.moveToNext()) {
                    long id = ch.getLong(0);
                    String name = str(ch, 2);
                    channelNames.put(id, name);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Channel query failed", e);
        }
        try (Cursor p = cr.query(PREVIEW_URI, PREVIEW_COLS, null, null, null)) {
            if (p == null) return;
            while (p.moveToNext()) {
                long channelId = p.getLong(1);
                String pkg = str(p, 2);
                String title = str(p, 3);
                String intentUri = str(p, 9);
                if (title.isEmpty() || intentUri.isEmpty()) continue;
                if (pkg.isEmpty()) pkg = packageFromIntent(intentUri);
                if (!seenIntents.add(intentUri)) continue;
                long pos = p.isNull(10) ? 0 : p.getLong(10);
                long dur = p.isNull(11) ? 0 : p.getLong(11);
                float progress = dur > 0 && pos > 0 ? Math.min(1f, Math.max(0.02f, pos / (float) dur)) : -1f;
                String poster = str(p, 7);
                if (poster.isEmpty()) poster = str(p, 8);
                String chName = channelNames.get(channelId);
                String label = appLabel(pm, appLabels, pkg);
                String subtitle = buildSubtitle(str(p, 5), str(p, 6), str(p, 4),
                        chName != null && !chName.isEmpty() && !chName.equalsIgnoreCase(label)
                                ? label + " \u00B7 " + chName : label);
                Item item = new Item(pkg, title, subtitle, poster, intentUri, 0, progress);
                String lower = chName == null ? "" : chName.toLowerCase(Locale.ROOT);
                if (lower.contains("continue") || lower.contains("watch next")
                        || lower.contains("up next") || lower.contains("resume")) {
                    continueOut.add(item);
                } else if (isInstalled(pm, pkg)) {
                    fallbackOut.add(item);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Preview query failed", e);
        }
    }

    private static boolean isInstalled(PackageManager pm, String pkg) {
        if (pkg.isEmpty()) return false;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return ai.enabled;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static String appLabel(PackageManager pm, Map<String, String> cache, String pkg) {
        if (pkg.isEmpty()) return "";
        String cached = cache.get(pkg);
        if (cached != null) return cached;
        try {
            String label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
            cache.put(pkg, label);
            return label;
        } catch (PackageManager.NameNotFoundException e) {
            cache.put(pkg, pkg);
            return pkg;
        }
    }

    private static String buildSubtitle(String season, String episode, String epTitle, String appName) {
        StringBuilder sb = new StringBuilder();
        if (!season.isEmpty() && !episode.isEmpty()) {
            sb.append("S").append(season).append(" E").append(episode);
        } else if (!episode.isEmpty()) {
            sb.append("E").append(episode);
        }
        if (!epTitle.isEmpty()) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(epTitle);
        }
        if (!appName.isEmpty()) {
            if (sb.length() > 0) sb.append(" \u00B7 ");
            sb.append(appName);
        }
        return sb.toString();
    }

    private static String packageFromIntent(String intentUri) {
        try {
            Intent i = Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME);
            if (i.getPackage() != null) return i.getPackage();
            if (i.getComponent() != null) return i.getComponent().getPackageName();
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String str(Cursor c, int col) {
        if (c.isNull(col)) return "";
        String s = c.getString(col);
        return s == null ? "" : s.trim();
    }

    static void loadPoster(Context context, Item item, ImageView poster, ImageView fallbackIcon) {
        poster.setTag(item.posterUri);
        if (item.posterUri.isEmpty()) {
            poster.setImageDrawable(null);
            showAppFallback(context, item.pkg, fallbackIcon);
            return;
        }
        Bitmap hit = CACHE.get(item.posterUri);
        if (hit != null && !hit.isRecycled()) {
            poster.setImageBitmap(hit);
            fallbackIcon.setImageDrawable(null);
            return;
        }
        poster.setImageDrawable(null);
        showAppFallback(context, item.pkg, fallbackIcon);
        final Context appCtx = context.getApplicationContext();
        final String uri = item.posterUri;
        IMAGE_LOADER.execute(() -> {
            Bitmap bmp = fetchBitmap(appCtx, uri);
            if (bmp == null) return;
            CACHE.put(uri, bmp);
            poster.post(() -> {
                if (uri.equals(poster.getTag())) {
                    poster.setImageBitmap(bmp);
                    fallbackIcon.setImageDrawable(null);
                }
            });
        });
    }

    private static void showAppFallback(Context context, String pkg, ImageView target) {
        if (pkg.isEmpty()) {
            target.setImageDrawable(null);
            return;
        }
        try {
            Drawable icon = context.getPackageManager().getApplicationIcon(pkg);
            target.setImageDrawable(icon);
        } catch (PackageManager.NameNotFoundException e) {
            target.setImageDrawable(null);
        }
    }

    private static Bitmap fetchBitmap(Context context, String uriString) {
        byte[] bytes = readUriBytes(context, uriString);
        if (bytes == null || bytes.length == 0) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
        int sample = 1;
        while (opts.outWidth / (sample * 2) >= 420 && opts.outHeight / (sample * 2) >= 240) {
            sample *= 2;
        }
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (decoded == null) return null;
        Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
        if (gpu == null) return decoded;
        decoded.recycle();
        return gpu;
    }

    private static byte[] readUriBytes(Context context, String uriString) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            if (uriString.startsWith("http://") || uriString.startsWith("https://")) {
                conn = (HttpURLConnection) new URL(uriString).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setInstanceFollowRedirects(true);
                if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;
                in = conn.getInputStream();
            } else {
                in = context.getContentResolver().openInputStream(Uri.parse(uriString));
            }
            if (in == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > 4 * 1024 * 1024) return null;
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
            if (conn != null) conn.disconnect();
        }
    }

    static boolean launch(Context context, Item item) {
        try {
            Intent intent = Intent.parseUri(item.intentUri, Intent.URI_INTENT_SCHEME);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (!item.pkg.isEmpty() && intent.getPackage() == null && intent.getComponent() == null) {
                intent.setPackage(item.pkg);
            }
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            if (!item.pkg.isEmpty()) {
                Intent fallback = context.getPackageManager().getLeanbackLaunchIntentForPackage(item.pkg);
                if (fallback != null) {
                    try {
                        context.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        return true;
                    } catch (Exception ignored) {
                    }
                }
            }
            return false;
        }
    }
}
