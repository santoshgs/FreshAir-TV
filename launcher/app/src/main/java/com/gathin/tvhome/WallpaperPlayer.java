package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Displays and rotates a theme's local wallpaper images while Home is visible. */
final class WallpaperPlayer {
    interface HeroListener {
        void onHeroClicked(String actionUri);
        void onHeroFocused();
        boolean onHeroVerticalKey(int keyCode);
    }

    private final FrameLayout root;
    private final ImageView image;
    private final int backgroundColor;
    private List<File> files;
    private long interval;
    private final String order;
    private final SharedPreferences preferences;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Random random = new Random();
    private final int width;
    /** config wallpaper_true_color: ARGB_8888 instead of RGB_565. */
    private final Bitmap.Config bitmapConfig;
    private final int height;
    private final float dp;
    private boolean pluginHeroMode;
    private FrameLayout heroCard;
    private TextView heroArrowLeft;
    private TextView heroArrowRight;
    private boolean lastHeroArrowRight = true;
    private int heroSeq;
    private final Matrix heroMatrix = new Matrix();
    private int lastVw, lastVh, lastBw, lastBh;
    private HeroListener heroListener;
    private Map<String, String> actions = Collections.emptyMap();
    /** wallpaper_dim as an ARGB black, painted into each picture once instead of a full-screen shade view. */
    private int dimColor;
    /** The picture on screen, released once the next one has been drawn. */
    private Bitmap current;
    private boolean active;
    private boolean closed;
    private boolean loading;
    private String displayed = "";
    /** wallpaper_captions: the shown picture's name from wallpapers/captions.txt; null when off or there are none. */
    private TextView caption;
    private Map<String, String> names;
    /** The grid is scrolled away from the dock, so the caption is faded out (scrolledAway). */
    private boolean captionAway;
    /** wallpaper_moods: the collection's groups by time of day; empty rotates through all of it. */
    private final Map<String, Set<String>> moods;
    /** config.xml latitude and longitude for the sun's times, and today's {sunrise, sunset} once worked out. */
    private final String latitude, longitude;
    private LocalDate sunDay;
    private int[] sun;

    WallpaperPlayer(Context context, FrameLayout root, Config config) {
        this.root = root;
        backgroundColor = config.backgroundColor;
        files = new ArrayList<>(config.wallpapers);
        interval = config.wallpaperRotationMinutes * 60_000L;
        bitmapConfig = config.wallpaperTrueColor ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        // The dim is painted into the picture (decode), so no full-screen shade layer is drawn on every frame.
        dimColor = config.wallpaperDim > 0 ? (config.wallpaperDim * 255 / 100) << 24 : 0;
        order = config.wallpaperOrder;
        preferences = context.getSharedPreferences("wallpaper_rotation", Context.MODE_PRIVATE);
        moods = config.wallpaperMoods;
        latitude = moods.isEmpty() ? "" : context.getString(R.string.latitude);
        longitude = moods.isEmpty() ? "" : context.getString(R.string.longitude);
        // Playback state belongs to one collection. Changing the collection starts from its first
        // picture instead of resuming a filename that belonged to the previous one.
        String collection = collectionKey(files);
        if (!collection.equals(preferences.getString("collection", ""))) {
            preferences.edit().putString("collection", collection)
                    .remove("image").remove("changed").apply();
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        dp = metrics.density;
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        names = config.wallpaperCaptions && config.wallpaperEnabled && !files.isEmpty()
                ? WallpaperCaptions.read(files.get(0).getParentFile()) : Collections.emptyMap();
        caption = names.isEmpty() ? null : makeCaption(context, root);
        if (config.wallpaperEnabled && !files.isEmpty()) {
            root.addView(image, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            showFirst();
        }
    }

    void setHeroListener(HeroListener listener) {
        this.heroListener = listener;
    }

    boolean hasHeroCard() {
        return pluginHeroMode && heroCard != null && heroCard.getVisibility() == View.VISIBLE;
    }

    boolean focusHeroCard() {
        return hasHeroCard() && heroCard.requestFocus();
    }

    /** Replaces the active wallpaper collection from a Projectivy wallpaper provider plugin. */
    void setPluginWallpapers(List<File> pluginFiles, Map<String, String> pluginCaptions,
                             Map<String, String> pluginActions,
                             int rotationMinutes, int dimPercent) {
        if (closed || pluginFiles == null || pluginFiles.isEmpty()) return;
        pluginHeroMode = true;
        files = new ArrayList<>(pluginFiles);
        names = pluginCaptions == null ? Collections.emptyMap() : pluginCaptions;
        actions = pluginActions == null ? Collections.emptyMap() : pluginActions;
        interval = Math.max(1, rotationMinutes) * 60_000L;
        dimColor = dimPercent > 0 ? (Math.min(90, dimPercent) * 255 / 100) << 24 : 0;
        if (caption == null && !names.isEmpty()) {
            caption = makeCaption(root.getContext(), root);
        }
        ensureHeroCard(root.getContext());
        updateHeroArrows();
        String collection = collectionKey(files);
        if (!collection.equals(preferences.getString("collection", ""))) {
            preferences.edit().putString("collection", collection)
                    .remove("image").remove("changed").apply();
            displayed = "";
        }
        if (current == null) showFirst();
        else update();
    }

    /** Creates the full-screen background hero layer for plugin wallpapers (e.g. SofaDrop). */
    private void ensureHeroCard(Context context) {
        if (heroCard == null) {
            heroCard = new FrameLayout(context);

            if (image.getParent() instanceof ViewGroup) {
                ((ViewGroup) image.getParent()).removeView(image);
            }
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            heroCard.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            View topScrim = new View(context);
            topScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x99000000, 0x00000000}));
            heroCard.addView(topScrim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.round(92 * dp), Gravity.TOP));

            View bottomScrim = new View(context);
            bottomScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                    new int[]{0xD9000000, 0x00000000}));
            heroCard.addView(bottomScrim, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.round(196 * dp), Gravity.BOTTOM));

            heroArrowLeft = makeHeroArrow(context, "\u2039");
            heroArrowRight = makeHeroArrow(context, "\u203A");
            FrameLayout.LayoutParams leftLp = new FrameLayout.LayoutParams(
                    Math.round(36 * dp), Math.round(36 * dp), Gravity.LEFT | Gravity.CENTER_VERTICAL);
            leftLp.leftMargin = Math.round(16 * dp);
            FrameLayout.LayoutParams rightLp = new FrameLayout.LayoutParams(
                    Math.round(36 * dp), Math.round(36 * dp), Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            rightLp.rightMargin = Math.round(16 * dp);
            heroCard.addView(heroArrowLeft, leftLp);
            heroCard.addView(heroArrowRight, rightLp);

            heroCard.setFocusable(true);
            heroCard.setClickable(true);
            heroCard.setOnFocusChangeListener((v, focused) -> {
                updateHeroArrowHighlight(focused);
                if (focused && heroListener != null) heroListener.onHeroFocused();
            });
            updateHeroArrowHighlight(false);
            heroCard.setOnClickListener(v -> {
                if (heroListener != null) heroListener.onHeroClicked(actions.get(displayed));
            });
            heroCard.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    stepHero(-1);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    stepHero(1);
                    return true;
                }
                return heroListener != null && heroListener.onHeroVerticalKey(keyCode);
            });

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            root.addView(heroCard, 0, lp);
        } else if (image.getParent() != heroCard) {
            if (image.getParent() instanceof ViewGroup) {
                ((ViewGroup) image.getParent()).removeView(image);
            }
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            heroCard.addView(image, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        root.setBackgroundColor(backgroundColor);
    }

    private TextView makeHeroArrow(Context context, String glyph) {
        TextView v = new TextView(context);
        v.setText(glyph);
        v.setTextSize(20f);
        v.setTextColor(0xE6FFFFFF);
        v.setGravity(Gravity.CENTER);
        v.setIncludeFontPadding(false);
        v.setFocusable(false);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xB3141820);
        bg.setStroke(Math.max(1, Math.round(dp)), 0x26FFFFFF);
        v.setBackground(bg);
        v.setAlpha(0.65f);
        v.setVisibility(View.INVISIBLE);
        return v;
    }

    private void updateHeroArrows() {
        int vis = pluginHeroMode && files.size() > 1 ? View.VISIBLE : View.INVISIBLE;
        if (heroArrowLeft != null) heroArrowLeft.setVisibility(vis);
        if (heroArrowRight != null) heroArrowRight.setVisibility(vis);
        updateHeroArrowHighlight(heroCard != null && heroCard.isFocused());
    }

    private void updateHeroArrowHighlight(boolean focused) {
        styleHeroArrow(heroArrowLeft, focused && !lastHeroArrowRight, focused);
        styleHeroArrow(heroArrowRight, focused && lastHeroArrowRight, focused);
    }

    private void styleHeroArrow(TextView arrow, boolean active, boolean heroFocused) {
        if (arrow == null || !(arrow.getBackground() instanceof GradientDrawable)) return;
        GradientDrawable bg = (GradientDrawable) arrow.getBackground();
        if (active) {
            bg.setColor(0x4DFFFFFF);
            bg.setStroke(Math.max(2, Math.round(2.5f * dp)), 0xFFFFFFFF);
            arrow.setTextColor(0xFFFFFFFF);
            arrow.setAlpha(1f);
            arrow.setScaleX(1.15f);
            arrow.setScaleY(1.15f);
        } else {
            bg.setColor(0xB3141820);
            bg.setStroke(Math.max(1, Math.round(dp)), heroFocused ? 0x4DFFFFFF : 0x26FFFFFF);
            arrow.setTextColor(0xE6FFFFFF);
            arrow.setAlpha(heroFocused ? 0.72f : 0.50f);
            arrow.setScaleX(1f);
            arrow.setScaleY(1f);
        }
    }

    private void stepHero(int delta) {
        if (closed || files.size() <= 1) return;
        lastHeroArrowRight = delta > 0;
        updateHeroArrowHighlight(heroCard != null && heroCard.isFocused());
        int cur = 0;
        for (int i = 0; i < files.size(); i++) {
            if (files.get(i).getName().equals(displayed)) {
                cur = i;
                break;
            }
        }
        int nextIdx = (cur + delta + files.size()) % files.size();
        File next = files.get(nextIdx);
        if (heroCard != null) {
            heroCard.playSoundEffect(delta < 0
                    ? SoundEffectConstants.NAVIGATION_LEFT : SoundEffectConstants.NAVIGATION_RIGHT);
        }
        final int seq = ++heroSeq;
        decoder.execute(() -> {
            Bitmap bitmap = decode(next);
            root.post(() -> {
                if (closed || seq != heroSeq) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) return;
                show(bitmap);
                displayed = next.getName();
                showCaption(true);
                preferences.edit().putString("image", displayed)
                        .putLong("changed", System.currentTimeMillis()).apply();
            });
        });
    }

    /** Crops the hero card image from near the top so SofaDrop titles/synopsis stay visible below the top bar. */
    private void applyHeroMatrix() {
        if (!pluginHeroMode || current == null) return;
        int vw = image.getWidth();
        int vh = image.getHeight();
        int bw = current.getWidth();
        int bh = current.getHeight();
        if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) return;
        if (vw == lastVw && vh == lastVh && bw == lastBw && bh == lastBh) return;
        lastVw = vw;
        lastVh = vh;
        lastBw = bw;
        lastBh = bh;
        float scale = Math.max((float) vw / bw, (float) vh / bh);
        float dx = (vw - bw * scale) * 0.5f;
        float excessY = bh * scale - vh;
        float dy = excessY > 0 ? -excessY * 0.08f : (vh - bh * scale) * 0.5f;
        heroMatrix.setScale(scale, scale);
        heroMatrix.postTranslate(dx, dy);
        image.setImageMatrix(heroMatrix);
    }

    /** Fades the full-screen background hero out when scrolling down into Continue watching or apps. */
    void setHeroScroll(int scrollY) {
        if (!pluginHeroMode || heroCard == null) return;
        int y = Math.max(0, scrollY);
        float alpha = Math.max(0f, 1f - y / (90f * dp));
        heroCard.setAlpha(alpha);
        heroCard.setVisibility(alpha <= 0.02f ? View.INVISIBLE : View.VISIBLE);
    }

    /**
     * The picture Home opens with is decoded right here, on the main thread, as the single wallpaper always was:
     * Home's first frame already has it instead of drawing the plain colour and the picture popping in later.
     * Only the later changes of a rotation decode in the background.
     */
    private void showFirst() {
        String previous = preferences.getString("image", "");
        List<File> playable = playable();
        File first = WallpaperRotation.find(playable, previous);
        if (first == null) first = WallpaperRotation.pick(playable, previous, order, random);
        while (first != null) {
            Bitmap bitmap = decode(first);
            if (bitmap != null) {
                show(bitmap);
                if (!pluginHeroMode) root.setBackground(null);
                displayed = first.getName();
                showCaption(false);
                if (!displayed.equals(previous)) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
                return;
            }
            files.remove(first);   // unreadable or over 4K: try another, or keep the plain colour
            playable = playable();
            first = WallpaperRotation.pick(playable, previous, order, random);
        }
    }

    void start() {
        active = true;
        update();
    }

    void stop() {
        active = false;
    }

    /** Drops the wallpaper texture when Home is hidden and Android asks the process to free memory. */
    void releaseForMemoryPressure() {
        if (current == null) return;
        image.setImageDrawable(null);
        // The renderer may still have a queued frame that references this hardware bitmap. Drop our references and
        // let Android reclaim its native buffer after rendering releases it instead of recycling it mid-frame.
        current = null;
        displayed = "";
        root.setBackgroundColor(backgroundColor);
    }

    /** The pictures the rotation picks from now: wallpaper_moods' group for the time of day, or the whole collection. */
    private List<File> playable() {
        if (moods.isEmpty()) return files;
        LocalDateTime now = LocalDateTime.now();
        if (!now.toLocalDate().equals(sunDay)) {
            sunDay = now.toLocalDate();
            sun = WallpaperMood.sun(sunDay, latitude, longitude, ZoneId.systemDefault());
        }
        return WallpaperMood.select(files, moods, WallpaperMood.timeOfDay(now.getHour() * 60 + now.getMinute(), sun[0], sun[1]));
    }

    void close() {
        active = false;
        closed = true;
        decoder.shutdownNow();
    }

    void update() {
        if (!active || closed || loading || files.isEmpty()) return;
        String previous = preferences.getString("image", "");
        // A picture outside the time of day's group (the group changed) is replaced at once, not after the interval.
        List<File> playable = playable();
        File selected = WallpaperRotation.find(playable, previous);
        long changed = preferences.getLong("changed", 0);
        if (selected == null || WallpaperRotation.due(changed, System.currentTimeMillis(), interval)) {
            selected = WallpaperRotation.pick(playable, previous, order, random);
        }
        if (selected == null || selected.getName().equals(displayed)) return;
        File next = selected;
        loading = true;
        decoder.execute(() -> {
            Bitmap bitmap = decode(next);
            root.post(() -> {
                loading = false;
                if (closed || !active) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    files.remove(next);
                    Log.w("TvHome.Wallpaper", "Skipping unreadable image: " + next.getName());
                    update();
                    return;
                }
                show(bitmap);
                displayed = next.getName();
                showCaption(true);
                if (!displayed.equals(previous) || changed == 0) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
            });
        });
    }

    /**
     * Small light text under the top-right buttons, above everything else and never focusable. It sits a gap
     * below the buttons' row rather than flush against it; the offset is fixed, so a taller top bar (font scale,
     * an extra date line) eats into that gap — and it has to stay clear of the clock block and of the tiles.
     */
    private static TextView makeCaption(Context context, FrameLayout root) {
        float dp = context.getResources().getDisplayMetrics().density;
        TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        text.setTextColor(0xD9FFFFFF);
        text.setShadowLayer(6 * dp, 0, dp, 0xCC000000);
        // Room for the shadow (6 dp of blur, 1 dp down) inside the view: Home's root, and the layer a fade draws
        // through, cut everything at the view's edges, which left a hard-edged dark box around the text. The
        // margins below take the padding back, so the text stays where it was.
        int pad = Math.round(8 * dp);
        text.setPadding(pad, pad, pad, pad);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(Math.round(520 * dp) + 2 * pad);
        text.setFocusable(false);
        text.setAlpha(0f);
        try {
            text.setTypeface(UiFont.get(context, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        params.topMargin = Math.round(137 * dp) - pad;
        params.setMarginEnd(Math.round(62 * dp) - pad);
        // In a holder of its own, so scrolling can fade it (scrolledAway) without fighting the picture-change fade.
        FrameLayout holder = new FrameLayout(context);
        holder.addView(text, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(holder, params);
        return text;
    }

    /**
     * Home scrolled away from the dock (true) or back to it (false). The caption sits on the screen, not in the
     * grid, so rows scrolled up under it would put the text over the tiles: it fades out while the grid is scrolled.
     */
    void scrolledAway(boolean away) {
        if (caption == null || away == captionAway) return;
        captionAway = away;
        View holder = (View) caption.getParent();
        holder.animate().cancel();
        holder.animate().alpha(away ? 0f : 1f).setDuration(away ? 150 : 300).start();
    }

    /** The displayed picture's name, faded across a change; a picture without a name hides the caption. */
    private void showCaption(boolean fade) {
        if (caption == null) return;
        String name = names.get(displayed);
        caption.animate().cancel();
        if (name == null) {
            caption.setAlpha(0f);
            return;
        }
        caption.setContentDescription(name);
        if (!fade || caption.getAlpha() == 0f) {
            caption.setText(name);
            caption.setAlpha(1f);
            return;
        }
        caption.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            caption.setText(name);
            caption.animate().alpha(1f).setDuration(350).start();
        }).start();
    }

    /** Names plus sizes: enough to notice a different collection without hashing every image. */
    private static String collectionKey(List<File> images) {
        StringBuilder key = new StringBuilder();
        for (File file : images) key.append(file.getName()).append(':').append(file.length()).append(';');
        return key.toString();
    }

    /** Puts a picture on screen and releases the previous one after a frame has drawn the new one. */
    private void show(Bitmap bitmap) {
        Bitmap old = current;
        current = bitmap;
        lastBw = 0;
        // Full-screen wallpaper covers the whole root; in plugin hero card mode keep the dark background underneath.
        if (!pluginHeroMode) root.setBackground(null);
        image.setImageBitmap(bitmap);
        if (pluginHeroMode) applyHeroMatrix();
        if (old != null && old != bitmap) image.postDelayed(old::recycle, 500);
    }

    private Bitmap decode(File file) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), options);
            int width = options.outWidth, height = options.outHeight;
            if (width <= 0 || height <= 0) return null;
            int sample = WallpaperSize.sampleSize(width, height, this.width, this.height);
            if (!WallpaperSize.accepted(width / sample, height / sample)) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(width / sample, height / sample, this.width, this.height);
            if (scale != null) {
                options.inScaled = true;
                options.inDensity = scale[0];
                options.inTargetDensity = scale[1];
            }
            options.inPreferredConfig = bitmapConfig;
            // Into sRGB once, here. A photo with an Adobe RGB or Display P3 profile otherwise keeps that colour space
            // and the GPU converts the full-screen picture on every frame: ~90% late frames on a MiTV-MOOQ1 (Mali,
            // Android 10) against 0% for the same picture without the profile.
            options.inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
            options.inMutable = dimColor != 0;
            Bitmap decoded = BitmapFactory.decodeFile(file.getPath(), options);
            if (decoded == null) return null;
            if (dimColor != 0) new Canvas(decoded).drawColor(dimColor);
            // One copy in GPU memory instead of a software bitmap plus its texture; the decode stays off the UI
            // thread for rotations, and Home's return no longer uploads 4-8 MB to the GPU.
            Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
            if (gpu == null) return decoded;
            decoded.recycle();
            return gpu;
        } catch (Exception | OutOfMemoryError failure) {
            return null;
        }
    }
}
