package com.gathin.tvhome;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;
import android.util.LruCache;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Preferences, lazy JSON feed fetching, session caching, and hardware-bitmap image loading for
 * Page 2 (Personal Pulse & Watchlist). Never runs network requests on the family Home screen.
 */
final class PersonalPulse {
    private static final String TAG = "TvHome.Pulse";
    private static final String CACHE_PREFS = "personal_pulse_cache";
    private static final String KEY_JSON = "last_json";
    private static final String KEY_FETCH_MS = "last_fetch_ms";
    private static final long CACHE_TTL_MS = 30 * 60_000L;

    static final String KEY_PULSE_ENABLED = "pulse_enabled";
    static final String KEY_PULSE_REGION = "pulse_region";
    static final String KEY_MOD_MOVIES = "pulse_mod_movies";
    static final String KEY_MOD_APP_RECS = "pulse_mod_app_recs";
    static final String KEY_MOD_YOUTUBE = "pulse_mod_youtube";
    static final String KEY_MOD_MEMES = "pulse_mod_memes";
    static final String KEY_CONTINUE_WATCHING = "show_continue_watching";
    static final String KEY_DOCK_TITLE = "dock_title";

    static final String[] REGIONS = {"CA", "US", "GB", "IN", "AU", "DE", "FR", "JP"};
    private static final String[] SMARTTUBE_PKGS = {
            "app.smarttube.fdroid",
            "com.liskovsoft.smarttubetv",
            "com.teamsmart.videomanager.tv",
            "com.liskovsoft.smarttubetv.beta"
    };

    private static final ExecutorService NET_EXEC = Executors.newSingleThreadExecutor();
    private static final ExecutorService IMG_EXEC = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> IMG_CACHE = new LruCache<>(24);
    private static volatile Feed sessionFeed;

    static final class CastMember {
        final String name;
        final String photoUrl;

        CastMember(String name, String photoUrl) {
            this.name = name;
            this.photoUrl = photoUrl;
        }
    }

    static final class MovieItem {
        final int id;
        final String title;
        final String year;
        final double rating;
        final String runtime;
        final String genres;
        final String overview;
        final String posterUrl;
        final String backdropUrl;
        final boolean onWatchlist;
        final boolean trendingOverlap;
        final Map<String, List<String>> providers;
        final Map<String, List<String>> providerLogos;
        final Map<String, List<String>> rentProviders;
        final Map<String, List<String>> rentProviderLogos;
        final List<CastMember> cast;

        MovieItem(int id, String title, String year, double rating, String runtime, String genres,
                  String overview, String posterUrl, String backdropUrl, boolean onWatchlist,
                  boolean trendingOverlap, Map<String, List<String>> providers,
                  Map<String, List<String>> providerLogos,
                  Map<String, List<String>> rentProviders,
                  Map<String, List<String>> rentProviderLogos,
                  List<CastMember> cast) {
            this.id = id;
            this.title = title;
            this.year = year;
            this.rating = rating;
            this.runtime = runtime;
            this.genres = genres;
            this.overview = overview;
            this.posterUrl = posterUrl;
            this.backdropUrl = backdropUrl;
            this.onWatchlist = onWatchlist;
            this.trendingOverlap = trendingOverlap;
            this.providers = providers;
            this.providerLogos = providerLogos;
            this.rentProviders = rentProviders;
            this.rentProviderLogos = rentProviderLogos;
            this.cast = cast;
        }

        String providersFor(String region) {
            List<String> list = providers.get(region);
            if (list == null || list.isEmpty()) return "";
            return String.join(" \u00B7 ", list);
        }

        List<String> providerLogosFor(String region) {
            List<String> list = providerLogos.get(region);
            return list == null ? Collections.emptyList() : list;
        }

        String rentProvidersFor(String region) {
            List<String> list = rentProviders.get(region);
            if (list == null || list.isEmpty()) return "";
            return String.join(" \u00B7 ", list);
        }

        List<String> rentProviderLogosFor(String region) {
            List<String> list = rentProviderLogos.get(region);
            return list == null ? Collections.emptyList() : list;
        }
    }

    static final class YoutubeItem {
        final String videoId;
        final String title;
        final String channel;
        final String published;
        final String thumbnail;
        final String url;

        YoutubeItem(String videoId, String title, String channel, String published,
                    String thumbnail, String url) {
            this.videoId = videoId;
            this.title = title;
            this.channel = channel;
            this.published = published;
            this.thumbnail = thumbnail;
            this.url = url;
        }
    }

    static final class MemeItem {
        final String title;
        final String subreddit;
        final String imageUrl;
        final String permalink;

        MemeItem(String title, String subreddit, String imageUrl, String permalink) {
            this.title = title;
            this.subreddit = subreddit;
            this.imageUrl = imageUrl;
            this.permalink = permalink;
        }
    }

    static final class Feed {
        final String updatedAt;
        final int watchlistCount;
        final int trendingOverlapCount;
        final List<MovieItem> movies;
        final List<YoutubeItem> youtube;
        final List<MemeItem> memes;

        Feed(String updatedAt, int watchlistCount, int trendingOverlapCount,
             List<MovieItem> movies, List<YoutubeItem> youtube, List<MemeItem> memes) {
            this.updatedAt = updatedAt;
            this.watchlistCount = watchlistCount;
            this.trendingOverlapCount = trendingOverlapCount;
            this.movies = movies;
            this.youtube = youtube;
            this.memes = memes;
        }
    }

    interface Callback {
        void onResult(Feed feed, String error);
    }

    private PersonalPulse() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_PULSE_ENABLED, ctx.getResources().getBoolean(R.bool.pulse_enabled));
    }

    static void setEnabled(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_PULSE_ENABLED, on).apply();
    }

    static String region(Context ctx) {
        String saved = prefs(ctx).getString(KEY_PULSE_REGION, "");
        if (!saved.isEmpty()) return saved;
        String sys = Locale.getDefault().getCountry().toUpperCase(Locale.ROOT);
        for (String r : REGIONS) if (r.equals(sys)) return r;
        return "CA";
    }

    static void setRegion(Context ctx, String region) {
        prefs(ctx).edit().putString(KEY_PULSE_REGION, region).apply();
    }

    static boolean showMovies(Context ctx) { return prefs(ctx).getBoolean(KEY_MOD_MOVIES, true); }
    static void setShowMovies(Context ctx, boolean on) { prefs(ctx).edit().putBoolean(KEY_MOD_MOVIES, on).apply(); }

    static boolean showAppRecs(Context ctx) { return prefs(ctx).getBoolean(KEY_MOD_APP_RECS, true); }
    static void setShowAppRecs(Context ctx, boolean on) { prefs(ctx).edit().putBoolean(KEY_MOD_APP_RECS, on).apply(); }

    static boolean showYoutube(Context ctx) { return prefs(ctx).getBoolean(KEY_MOD_YOUTUBE, true); }
    static void setShowYoutube(Context ctx, boolean on) { prefs(ctx).edit().putBoolean(KEY_MOD_YOUTUBE, on).apply(); }

    static boolean showMemes(Context ctx) { return prefs(ctx).getBoolean(KEY_MOD_MEMES, true); }
    static void setShowMemes(Context ctx, boolean on) { prefs(ctx).edit().putBoolean(KEY_MOD_MEMES, on).apply(); }

    static boolean showContinueWatching(Context ctx) {
        return prefs(ctx).getBoolean(KEY_CONTINUE_WATCHING,
                ctx.getResources().getBoolean(R.bool.show_continue_watching));
    }

    static void setContinueWatching(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_CONTINUE_WATCHING, on).apply();
    }

    static void fetch(Context ctx, boolean force, Callback cb) {
        if (!force && sessionFeed != null) {
            cb.onResult(sessionFeed, null);
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final String feedUrl = ctx.getString(R.string.pulse_feed_url);
        SharedPreferences cache = appCtx.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE);
        long age = System.currentTimeMillis() - cache.getLong(KEY_FETCH_MS, 0);
        String cachedJson = cache.getString(KEY_JSON, "");
        if (!force && !cachedJson.isEmpty() && age < CACHE_TTL_MS) {
            Feed parsed = parse(cachedJson);
            if (parsed != null) {
                sessionFeed = parsed;
                cb.onResult(parsed, null);
                return;
            }
        }
        NET_EXEC.execute(() -> {
            try {
                byte[] bytes = downloadBytes(feedUrl, 12000);
                if (bytes == null || bytes.length == 0) {
                    Feed fallback = cachedJson.isEmpty() ? null : parse(cachedJson);
                    cb.onResult(fallback, "Empty response");
                    return;
                }
                String raw = new String(bytes, StandardCharsets.UTF_8);
                Feed parsed = parse(raw);
                if (parsed == null) {
                    Feed fallback = cachedJson.isEmpty() ? null : parse(cachedJson);
                    cb.onResult(fallback, "Invalid feed JSON");
                    return;
                }
                sessionFeed = parsed;
                cache.edit().putString(KEY_JSON, raw)
                        .putLong(KEY_FETCH_MS, System.currentTimeMillis()).apply();
                cb.onResult(parsed, null);
            } catch (Exception e) {
                Log.w(TAG, "Feed fetch failed", e);
                Feed fallback = cachedJson.isEmpty() ? null : parse(cachedJson);
                cb.onResult(fallback, e.getMessage());
            }
        });
    }

    static Feed parse(String raw) {
        try {
            JSONObject root = new JSONObject(raw);
            String updatedAt = root.optString("updatedAt", "");
            JSONObject stats = root.optJSONObject("stats");
            int wlCount = stats != null ? stats.optInt("watchlistCount", 0) : 0;
            int overlap = stats != null ? stats.optInt("trendingOverlapCount", 0) : 0;

            List<MovieItem> movies = new ArrayList<>();
            JSONArray mArr = root.optJSONArray("movies");
            if (mArr != null) {
                for (int i = 0; i < mArr.length(); i++) {
                    JSONObject o = mArr.optJSONObject(i);
                    if (o == null) continue;
                    Map<String, List<String>> prov = parseRegionMap(o.optJSONObject("providers"));
                    Map<String, List<String>> provLogos = parseRegionMap(o.optJSONObject("providerLogos"));
                    Map<String, List<String>> rentProv = parseRegionMap(o.optJSONObject("rentProviders"));
                    Map<String, List<String>> rentProvLogos = parseRegionMap(o.optJSONObject("rentProviderLogos"));
                    List<CastMember> cast = new ArrayList<>();
                    JSONArray cArr = o.optJSONArray("cast");
                    if (cArr != null) {
                        for (int j = 0; j < cArr.length(); j++) {
                            JSONObject co = cArr.optJSONObject(j);
                            if (co == null) continue;
                            String cname = co.optString("name", "");
                            if (!cname.isEmpty()) {
                                cast.add(new CastMember(cname, co.optString("photo", "")));
                            }
                        }
                    }
                    movies.add(new MovieItem(
                            o.optInt("id", 0),
                            o.optString("title", ""),
                            o.optString("year", ""),
                            o.optDouble("rating", 0.0),
                            o.optString("runtime", ""),
                            o.optString("genres", ""),
                            o.optString("overview", ""),
                            o.optString("poster", ""),
                            o.optString("backdrop", ""),
                            o.optBoolean("onWatchlist", false),
                            o.optBoolean("trendingOverlap", false),
                            prov,
                            provLogos,
                            rentProv,
                            rentProvLogos,
                            cast));
                }
            }

            List<YoutubeItem> youtube = new ArrayList<>();
            JSONArray yArr = root.optJSONArray("youtube");
            if (yArr != null) {
                for (int i = 0; i < yArr.length(); i++) {
                    JSONObject o = yArr.optJSONObject(i);
                    if (o == null) continue;
                    youtube.add(new YoutubeItem(
                            o.optString("videoId", ""),
                            o.optString("title", ""),
                            o.optString("channel", ""),
                            o.optString("published", ""),
                            o.optString("thumbnail", ""),
                            o.optString("url", "")));
                }
            }

            List<MemeItem> memes = new ArrayList<>();
            JSONArray mmArr = root.optJSONArray("memes");
            if (mmArr != null) {
                for (int i = 0; i < mmArr.length(); i++) {
                    JSONObject o = mmArr.optJSONObject(i);
                    if (o == null) continue;
                    memes.add(new MemeItem(
                            o.optString("title", ""),
                            o.optString("subreddit", ""),
                            o.optString("imageUrl", ""),
                            o.optString("permalink", "")));
                }
            }

            return new Feed(updatedAt, wlCount, overlap, movies, youtube, memes);
        } catch (Exception e) {
            Log.w(TAG, "JSON parse error", e);
            return null;
        }
    }

    private static Map<String, List<String>> parseRegionMap(JSONObject obj) {
        Map<String, List<String>> out = new HashMap<>();
        if (obj == null) return out;
        JSONArray keys = obj.names();
        if (keys == null) return out;
        for (int k = 0; k < keys.length(); k++) {
            String reg = keys.optString(k);
            JSONArray pList = obj.optJSONArray(reg);
            if (pList == null) continue;
            List<String> names = new ArrayList<>();
            for (int j = 0; j < pList.length(); j++) {
                String n = pList.optString(j);
                if (!n.isEmpty()) names.add(n);
            }
            if (!names.isEmpty()) out.put(reg, names);
        }
        return out;
    }

    static void loadImage(Context ctx, String url, ImageView target) {
        target.setTag(url);
        if (url == null || url.isEmpty()) {
            target.setImageDrawable(null);
            return;
        }
        Bitmap hit = IMG_CACHE.get(url);
        if (hit != null && !hit.isRecycled()) {
            target.setImageBitmap(hit);
            return;
        }
        target.setImageDrawable(null);
        IMG_EXEC.execute(() -> {
            byte[] bytes = downloadBytes(url, 10000);
            if (bytes == null || bytes.length == 0) return;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return;
            int sample = 1;
            while (opts.outWidth / (sample * 2) >= 440 && opts.outHeight / (sample * 2) >= 260) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (decoded == null) return;
            Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
            if (gpu != null) {
                decoded.recycle();
                decoded = gpu;
            }
            IMG_CACHE.put(url, decoded);
            final Bitmap shown = decoded;
            target.post(() -> {
                if (url.equals(target.getTag())) target.setImageBitmap(shown);
            });
        });
    }

    private static byte[] downloadBytes(String urlString, int timeoutMs) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = (HttpURLConnection) new URL(urlString).openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "FreshAirTV/1.0");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;
            in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > 2 * 1024 * 1024) return null;
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            if (conn != null) conn.disconnect();
        }
    }

    static boolean openInSmartTube(Context ctx, String url) {
        if (url == null || url.isEmpty()) return false;
        PackageManager pm = ctx.getPackageManager();
        for (String pkg : SMARTTUBE_PKGS) {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .setPackage(pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pm.resolveActivity(i, 0) != null) {
                try {
                    ctx.startActivity(i);
                    return true;
                } catch (ActivityNotFoundException | SecurityException ignored) {
                }
            }
        }
        Intent fallback = new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(fallback);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }
}
