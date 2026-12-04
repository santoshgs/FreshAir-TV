package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Integrates Projectivy-compatible wallpaper provider plugins (action {@code tv.projectivy.plugin.WALLPAPER_PROVIDER},
 * such as SofaDrop) via their AIDL {@code IWallpaperProviderService} contract, caching images locally for
 * {@link WallpaperPlayer}.
 */
final class ProjectivyWallpapers {

    private static final String TAG = "TvHome.PluginWallpaper";
    static final String ACTION_PROVIDER = "tv.projectivy.plugin.WALLPAPER_PROVIDER";
    static final String ACTION_UPDATED = "tv.projectivy.plugin.action.WALLPAPER_PROVIDER_UPDATED";
    private static final String DESCRIPTOR = "tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService";
    private static final int TYPE_IMAGE = 0;
    private static final int TIME_ELAPSED = 1;
    private static final int MAX_IMAGES = 12;
    private static final long DEFAULT_CACHE_MS = 15 * 60_000L;
    private static final long MIN_SYNC_GAP_MS = 3 * 60_000L;

    static final String KEY_PKG = "wallpaper_plugin_pkg";
    static final String KEY_CLS = "wallpaper_plugin_cls";
    static final String KEY_NAME = "wallpaper_plugin_name";
    private static final String KEY_LAST_SYNC = "wallpaper_plugin_last_sync";

    private static final ExecutorService SYNC_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean SYNCING = new AtomicBoolean(false);

    static final class ProviderInfo {
        final String packageName;
        final String serviceName;
        final String label;
        final String settingsActivity;
        final long cacheDurationMs;

        ProviderInfo(String packageName, String serviceName, String label,
                     String settingsActivity, long cacheDurationMs) {
            this.packageName = packageName;
            this.serviceName = serviceName;
            this.label = label;
            this.settingsActivity = settingsActivity;
            this.cacheDurationMs = cacheDurationMs;
        }
    }

    static final class SyncResult {
        final List<File> files;
        final Map<String, String> captions;
        final Map<String, String> actions;

        SyncResult(List<File> files, Map<String, String> captions, Map<String, String> actions) {
            this.files = files;
            this.captions = captions;
            this.actions = actions;
        }
    }

    interface Callback {
        void onSynced(SyncResult result);
    }

    private ProjectivyWallpapers() {}

    static List<ProviderInfo> listProviders(Context context) {
        PackageManager pm = context.getPackageManager();
        List<ResolveInfo> resolved = pm.queryIntentServices(
                new Intent(ACTION_PROVIDER), PackageManager.GET_META_DATA);
        List<ProviderInfo> out = new ArrayList<>();
        for (ResolveInfo ri : resolved) {
            ServiceInfo si = ri.serviceInfo;
            if (si == null || !si.enabled) continue;
            Bundle meta = si.metaData;
            String label = readMetaString(pm, si, meta, "name");
            if (label == null || label.trim().isEmpty()) {
                CharSequence appLabel = ri.loadLabel(pm);
                label = appLabel != null ? appLabel.toString() : si.packageName;
            }
            String settingsCls = readMetaString(pm, si, meta, "settingsActivity");
            if (settingsCls != null && settingsCls.startsWith(".")) {
                settingsCls = si.packageName + settingsCls;
            }
            long cacheMs = DEFAULT_CACHE_MS;
            if (meta != null && meta.containsKey("itemsCacheDurationMillis")) {
                Object raw = meta.get("itemsCacheDurationMillis");
                if (raw instanceof Number) cacheMs = ((Number) raw).longValue();
                else if (raw instanceof String) {
                    try {
                        cacheMs = Long.parseLong((String) raw);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            out.add(new ProviderInfo(si.packageName, si.name, label.trim(),
                    settingsCls == null ? "" : settingsCls.trim(),
                    Math.max(MIN_SYNC_GAP_MS, cacheMs)));
        }
        return out;
    }

    private static String readMetaString(PackageManager pm, ServiceInfo si, Bundle meta, String key) {
        if (meta == null || !meta.containsKey(key)) return null;
        Object v = meta.get(key);
        if (v instanceof Integer) {
            try {
                return pm.getResourcesForApplication(si.applicationInfo).getString((Integer) v);
            } catch (Exception e) {
                return null;
            }
        }
        return v != null ? v.toString() : null;
    }

    static ProviderInfo selected(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        String pkg = prefs.getString(KEY_PKG, "");
        String cls = prefs.getString(KEY_CLS, "");
        if (pkg.isEmpty() || cls.isEmpty()) return null;
        for (ProviderInfo p : listProviders(context)) {
            if (p.packageName.equals(pkg) && p.serviceName.equals(cls)) return p;
        }
        return null;
    }

    static String selectedName(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_NAME, "");
    }

    static void setSelected(Context context, ProviderInfo p) {
        SharedPreferences.Editor ed = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE).edit();
        if (p == null) {
            ed.remove(KEY_PKG).remove(KEY_CLS).remove(KEY_NAME).remove(KEY_LAST_SYNC).apply();
        } else {
            ed.putString(KEY_PKG, p.packageName)
                    .putString(KEY_CLS, p.serviceName)
                    .putString(KEY_NAME, p.label)
                    .remove(KEY_LAST_SYNC)
                    .apply();
        }
    }

    static Intent settingsIntent(Context context, ProviderInfo p) {
        if (p == null) return null;
        if (!p.settingsActivity.isEmpty()) {
            Intent explicit = new Intent().setClassName(p.packageName, p.settingsActivity);
            if (context.getPackageManager().resolveActivity(explicit, 0) != null) return explicit;
        }
        Intent leanback = context.getPackageManager().getLeanbackLaunchIntentForPackage(p.packageName);
        if (leanback != null) return leanback;
        return context.getPackageManager().getLaunchIntentForPackage(p.packageName);
    }

    static File cacheDir(Context context, ProviderInfo p) {
        File root = new File(context.getCacheDir(), "plugin_wallpapers");
        return new File(root, p.packageName);
    }

    static Intent actionIntent(Context context, String actionUri) {
        if (actionUri == null || actionUri.trim().isEmpty()) return null;
        String raw = actionUri.trim();
        Intent intent;
        try {
            if (raw.startsWith("intent:") || raw.contains("#Intent;")) {
                intent = Intent.parseUri(raw, Intent.URI_INTENT_SCHEME);
            } else {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(raw));
            }
        } catch (Exception e) {
            intent = new Intent(Intent.ACTION_VIEW, Uri.parse(raw));
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    static SyncResult cached(Context context, ProviderInfo p) {
        if (p == null) return new SyncResult(Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap());
        File dir = cacheDir(context, p);
        List<File> files = WallpaperRotation.images(dir);
        Map<String, String> captions = files.isEmpty()
                ? Collections.emptyMap() : WallpaperCaptions.read(dir);
        Map<String, String> actions = files.isEmpty()
                ? Collections.emptyMap() : readActions(dir);
        return new SyncResult(files, captions, actions);
    }

    private static Map<String, String> readActions(File dir) {
        File file = new File(dir, "actions.txt");
        if (!file.isFile() || file.length() > 256 * 1024) return Collections.emptyMap();
        Map<String, String> out = new HashMap<>();
        try {
            List<String> lines = java.nio.file.Files.readAllLines(
                    file.toPath(), java.nio.charset.StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line == null) continue;
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String name = line.substring(0, tab).trim();
                String act = line.substring(tab + 1).trim();
                if (!name.isEmpty() && !act.isEmpty()) out.put(name, act);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static void syncIfNeeded(Context context, boolean force, Callback callback) {
        ProviderInfo p = selected(context);
        if (p == null) return;
        SharedPreferences prefs = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        long last = prefs.getLong(KEY_LAST_SYNC, 0);
        long now = System.currentTimeMillis();
        File dir = cacheDir(context, p);
        List<File> existing = WallpaperRotation.images(dir);
        boolean hasActions = new File(dir, "actions.txt").exists();
        if (!force && hasActions && !existing.isEmpty() && now - last < Math.min(p.cacheDurationMs, DEFAULT_CACHE_MS)) {
            return;
        }
        if (!SYNCING.compareAndSet(false, true)) return;
        final Context appCtx = context.getApplicationContext();
        SYNC_EXECUTOR.execute(() -> {
            try {
                SyncResult res = syncBlocking(appCtx, p);
                prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply();
                if (callback != null && !res.files.isEmpty()) {
                    callback.onSynced(res);
                }
            } catch (Exception e) {
                Log.w(TAG, "Plugin wallpaper sync failed for " + p.packageName, e);
            } finally {
                SYNCING.set(false);
            }
        });
    }

    private static final class WallpaperItem {
        final String uri;
        final String title;
        final String author;
        final String actionUri;

        WallpaperItem(String uri, String title, String author, String actionUri) {
            this.uri = uri;
            this.title = title;
            this.author = author;
            this.actionUri = actionUri;
        }
    }

    private static SyncResult syncBlocking(Context context, ProviderInfo p) {
        List<WallpaperItem> items = queryBinder(context, p);
        if (items.isEmpty()) return cached(context, p);
        File dir = cacheDir(context, p);
        if (!dir.exists() && !dir.mkdirs()) return cached(context, p);

        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (f.isFile() && f.getName().startsWith("wp_")) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
        List<File> saved = new ArrayList<>();
        Map<String, String> captions = new HashMap<>();
        Map<String, String> actions = new HashMap<>();
        StringBuilder capText = new StringBuilder();
        StringBuilder actText = new StringBuilder();
        int count = Math.min(items.size(), MAX_IMAGES);
        for (int i = 0; i < count; i++) {
            WallpaperItem item = items.get(i);
            String name = String.format(java.util.Locale.US, "wp_%02d_%d.jpg", i, System.currentTimeMillis() % 100000);
            File target = new File(dir, name);
            if (download(context, item.uri, target)) {
                saved.add(target);
                String cap = formatCaption(item.title, item.author);
                if (!cap.isEmpty()) {
                    captions.put(name, cap);
                    capText.append(name).append('\t').append(cap).append('\n');
                }
                if (item.actionUri != null && !item.actionUri.trim().isEmpty()) {
                    String act = item.actionUri.trim();
                    actions.put(name, act);
                    actText.append(name).append('\t').append(act).append('\n');
                }
            } else {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }
        File capFile = new File(dir, "captions.txt");
        if (capText.length() > 0) {
            try (FileOutputStream fos = new FileOutputStream(capFile)) {
                fos.write(capText.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException ignored) {
            }
        } else {
            //noinspection ResultOfMethodCallIgnored
            capFile.delete();
        }
        File actFile = new File(dir, "actions.txt");
        if (actText.length() > 0) {
            try (FileOutputStream fos = new FileOutputStream(actFile)) {
                fos.write(actText.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException ignored) {
            }
        } else {
            //noinspection ResultOfMethodCallIgnored
            actFile.delete();
        }
        return saved.isEmpty() ? cached(context, p) : new SyncResult(saved, captions, actions);
    }

    private static String formatCaption(String title, String author) {
        String t = title == null ? "" : title.replace('\t', ' ').replace('\n', ' ').trim();
        String a = author == null ? "" : author.replace('\t', ' ').replace('\n', ' ').trim();
        if (!t.isEmpty() && !a.isEmpty() && !t.equals(a)) return t + " — " + a;
        return !t.isEmpty() ? t : a;
    }

    private static List<WallpaperItem> queryBinder(Context context, ProviderInfo p) {
        final IBinder[] holder = new IBinder[1];
        final CountDownLatch latch = new CountDownLatch(1);
        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                holder[0] = service;
                latch.countDown();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                latch.countDown();
            }
        };
        Intent intent = new Intent(ACTION_PROVIDER).setClassName(p.packageName, p.serviceName);
        boolean bound = false;
        try {
            bound = context.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            if (!bound) return Collections.emptyList();
            if (!latch.await(6, TimeUnit.SECONDS) || holder[0] == null) {
                return Collections.emptyList();
            }
            return transactGetWallpapers(holder[0]);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Collections.emptyList();
        } catch (Exception e) {
            Log.w(TAG, "Error querying wallpaper service " + p.packageName, e);
            return Collections.emptyList();
        } finally {
            if (bound) {
                try {
                    context.unbindService(conn);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    private static List<WallpaperItem> transactGetWallpapers(IBinder binder) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(1);           // non-null Event
            data.writeInt(TIME_ELAPSED); // Event.TimeElapsed
            binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0);
            reply.readException();
            int count = reply.readInt();
            if (count <= 0) return Collections.emptyList();
            List<WallpaperItem> out = new ArrayList<>(Math.min(count, MAX_IMAGES));
            for (int i = 0; i < count; i++) {
                if (reply.readInt() == 0) continue;
                String uri = reply.readString();
                int type = reply.readInt();
                reply.readInt(); // displayMode
                String title = reply.readString();
                reply.readString(); // source
                String author = reply.readString();
                String actionUri = reply.readString();
                if (type == TYPE_IMAGE && uri != null && !uri.isEmpty()) {
                    out.add(new WallpaperItem(uri, title, author, actionUri));
                }
            }
            return out;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean download(Context context, String uriString, File out) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            if (uriString.startsWith("http://") || uriString.startsWith("https://")) {
                conn = (HttpURLConnection) new URL(uriString).openConnection();
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(15_000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "CleanYourTV/1.0");
                if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return false;
                in = conn.getInputStream();
            } else {
                in = context.getContentResolver().openInputStream(Uri.parse(uriString));
            }
            if (in == null) return false;
            try (FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[16384];
                long total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > 10L * 1024 * 1024) return false;
                    fos.write(buf, 0, n);
                }
                return total > 0;
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed downloading wallpaper " + uriString, e);
            return false;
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
}
