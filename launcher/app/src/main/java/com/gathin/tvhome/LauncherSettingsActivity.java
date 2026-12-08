package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Remote-friendly settings owned by the launcher; system settings stay one row away. */
public final class LauncherSettingsActivity extends Activity {
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }

    static final String EXTRA_REORDER = "com.gathin.tvhome.extra.REORDER_FROM_SETTINGS";
    private SharedPreferences choices;
    private final TextView[] columnChoices = new TextView[4];
    private final TextView[] rowChoices = new TextView[4];
    private static final int[] DOCK_OPACITIES = {100, 70, 50, 30};
    private final TextView[] dockChoices = new TextView[DOCK_OPACITIES.length];
    private static final String[] CLOCK_FORMATS = {"system", "12", "24"};
    private final TextView[] clockChoices = new TextView[CLOCK_FORMATS.length];
    private TextView wallpaperChoice;
    private TextView wallpaperAddonSettings;
    private TextView animationsChoice;
    private TextView advancedChoice;
    private TextView followThemeChoice;
    private TextView openOnStartChoice;
    private TextView continueWatchingChoice;
    private TextView dockTitleChoice;
    private TextView pulseScreenChoice;
    private TextView pulseRegionChoice;
    private TextView pulseMoviesChoice;
    private TextView pulseYoutubeChoice;
    private TextView pulseMemesChoice;
    private TextView pulseMarketsChoice;
    private TextView pulseNewsChoice;
    private int columns;
    private int rowsBelowDock;
    private int dockOpacity;
    private String clockFormat;
    private boolean animations;
    private boolean advancedEffects;
    private boolean dockTitle;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_launcher_settings);
        choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        Config config = Config.load(this);
        View reorderChoice = findViewById(R.id.reorderChoice);
        reorderChoice.setVisibility(config.launcherSettingsButton ? View.VISIBLE : View.GONE);
        reorderChoice.setOnClickListener(v -> {
            setResult(RESULT_OK, new Intent().putExtra(EXTRA_REORDER, true));
            finish();
        });
        columns = config.columns;
        rowsBelowDock = config.rowsBelowDock;
        dockOpacity = config.dockOpacity;
        clockFormat = config.clockFormat;
        animations = config.animations;
        advancedEffects = config.animations && config.advancedEffects;
        dockTitle = config.dockTitle;

        int[] ids = {R.id.columns4, R.id.columns5, R.id.columns6, R.id.columns7};
        for (int i = 0; i < ids.length; i++) {
            final int value = i + 4;
            columnChoices[i] = findViewById(ids[i]);
            columnChoices[i].setOnClickListener(v -> {
                if (columns == value) return;
                columns = value;
                choices.edit().putInt("columns", value).apply();
                changed();
                refresh();
            });
        }
        int[] rowIds = {R.id.rows0, R.id.rows1, R.id.rows2, R.id.rows3};
        for (int i = 0; i < rowIds.length; i++) {
            final int value = i;
            rowChoices[i] = findViewById(rowIds[i]);
            rowChoices[i].setOnClickListener(v -> {
                if (rowsBelowDock == value) return;
                rowsBelowDock = value;
                choices.edit().putInt(Config.ROWS_BELOW_DOCK_KEY, value).apply();
                changed();
                refresh();
            });
        }
        int[] dockIds = {R.id.dock100, R.id.dock70, R.id.dock50, R.id.dock30};
        for (int i = 0; i < dockIds.length; i++) {
            final int value = DOCK_OPACITIES[i];
            dockChoices[i] = findViewById(dockIds[i]);
            dockChoices[i].setOnClickListener(v -> {
                if (dockOpacity == value) return;
                dockOpacity = value;
                choices.edit().putInt(Config.DOCK_OPACITY_KEY, value).apply();
                changed();
                refresh();
            });
        }
        int[] clockIds = {R.id.clockSystem, R.id.clock12, R.id.clock24};
        for (int i = 0; i < clockIds.length; i++) {
            final String value = CLOCK_FORMATS[i];
            clockChoices[i] = findViewById(clockIds[i]);
            clockChoices[i].setOnClickListener(v -> {
                if (value.equals(clockFormat)) return;
                clockFormat = value;
                choices.edit().putString(Config.CLOCK_FORMAT_KEY, value).apply();
                changed();
                refresh();
            });
        }
        // Mirror text alignment without globally opting the launcher into RTL. Numeric rows
        // still need explicit ordering in Android's no-supportsRtl compatibility mode.
        if (getResources().getBoolean(R.bool.rtl_menu_bar))
            findViewById(android.R.id.content).setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        if (getResources().getBoolean(R.bool.rtl_app_grid)) {
            reverseRow(columnChoices);
            reverseRow(rowChoices);
            reverseRow(dockChoices);
            reverseRow(clockChoices);
        }
        wallpaperChoice = findViewById(R.id.wallpaperChoice);
        wallpaperChoice.setOnClickListener(v -> showWallpaperPicker());
        wallpaperAddonSettings = findViewById(R.id.wallpaperAddonSettings);
        animationsChoice = findViewById(R.id.animationsChoice);
        animationsChoice.setOnClickListener(v -> {
            animations = !animations;
            if (!animations) advancedEffects = false;
            choices.edit().putBoolean("animations", animations)
                    .putBoolean("advanced_effects", advancedEffects).apply();
            changed();
            refresh();
        });
        advancedChoice = findViewById(R.id.advancedChoice);
        advancedChoice.setOnClickListener(v -> {
            if (advancedEffects) {
                setAdvanced(false);
            } else {
                new AlertDialog.Builder(this)
                        .setTitle(R.string.advanced_effects)
                        .setMessage(R.string.advanced_effects_warning)
                        .setPositiveButton(R.string.enable, (dialog, which) -> setAdvanced(true))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        });
        openOnStartChoice = findViewById(R.id.openOnStartChoice);
        if (config.openOnStartChoice) {
            openOnStartChoice.setVisibility(View.VISIBLE);
            openOnStartChoice.setOnClickListener(v -> showOpenOnStartPicker());
        }
        continueWatchingChoice = findViewById(R.id.continueWatchingChoice);
        continueWatchingChoice.setOnClickListener(v -> {
            PersonalPulse.setContinueWatching(this, !PersonalPulse.showContinueWatching(this));
            changed();
            refresh();
        });
        dockTitleChoice = findViewById(R.id.dockTitleChoice);
        dockTitleChoice.setOnClickListener(v -> {
            dockTitle = !dockTitle;
            choices.edit().putBoolean(PersonalPulse.KEY_DOCK_TITLE, dockTitle).apply();
            changed();
            refresh();
        });
        pulseScreenChoice = findViewById(R.id.pulseScreenChoice);
        pulseScreenChoice.setOnClickListener(v -> {
            PersonalPulse.setEnabled(this, !PersonalPulse.isEnabled(this));
            changed();
            refresh();
        });
        pulseRegionChoice = findViewById(R.id.pulseRegionChoice);
        pulseRegionChoice.setOnClickListener(v -> showRegionPicker());
        pulseMoviesChoice = findViewById(R.id.pulseMoviesChoice);
        pulseMoviesChoice.setOnClickListener(v -> {
            PersonalPulse.setShowMovies(this, !PersonalPulse.showMovies(this));
            refresh();
        });
        pulseYoutubeChoice = findViewById(R.id.pulseYoutubeChoice);
        pulseYoutubeChoice.setOnClickListener(v -> {
            PersonalPulse.setShowYoutube(this, !PersonalPulse.showYoutube(this));
            refresh();
        });
        pulseMemesChoice = findViewById(R.id.pulseMemesChoice);
        pulseMemesChoice.setOnClickListener(v -> {
            PersonalPulse.setShowMemes(this, !PersonalPulse.showMemes(this));
            refresh();
        });
        pulseMarketsChoice = findViewById(R.id.pulseMarketsChoice);
        pulseMarketsChoice.setOnClickListener(v -> {
            PersonalPulse.setShowMarkets(this, !PersonalPulse.showMarkets(this));
            refresh();
        });
        pulseNewsChoice = findViewById(R.id.pulseNewsChoice);
        pulseNewsChoice.setOnClickListener(v -> {
            PersonalPulse.setShowNews(this, !PersonalPulse.showNews(this));
            refresh();
        });
        followThemeChoice = findViewById(R.id.followThemeChoice);
        followThemeChoice.setOnClickListener(v -> {
            if (!hasOnTvChoices()) return;
            choices.edit().remove("columns").remove(Config.ROWS_BELOW_DOCK_KEY).remove("animations")
                    .remove("advanced_effects").remove(Config.WALLPAPER_CHOICE_KEY)
                    .remove(Config.DOCK_OPACITY_KEY).remove(Config.CLOCK_FORMAT_KEY).remove(OpenOnStart.KEY).commit();
            ProjectivyWallpapers.setSelected(this, null);
            Config current = Config.load(this);
            columns = current.columns;
            rowsBelowDock = current.rowsBelowDock;
            dockOpacity = current.dockOpacity;
            clockFormat = current.clockFormat;
            animations = current.animations;
            advancedEffects = current.animations && current.advancedEffects;
            changed();
            refresh();
        });
        findViewById(R.id.defaultHomeChoice).setOnClickListener(v ->
                open(new Intent(this, HomeSettingsActivity.class)));
        findViewById(R.id.tvSettingsChoice).setOnClickListener(v ->
                open(SystemSettings.intent(this, Settings.ACTION_SETTINGS)));
        refresh();
        if (config.launcherSettingsButton) reorderChoice.requestFocus();
        else columnChoices[Math.max(0, Math.min(columns - 4, 3))].requestFocus();
    }

    private void reverseRow(TextView[] views) {
        LinearLayout row = (LinearLayout) views[0].getParent();
        row.removeAllViews();
        for (int i = views.length - 1; i >= 0; i--) row.addView(views[i]);
    }

    private void showWallpaperPicker() {
        File dir = Config.dir(this);
        List<File> images = new java.util.ArrayList<>(WallpaperRotation.images(
                dir == null ? null : new File(dir, "wallpapers")));
        // A theme with a single wallpaper.jpg offers that picture too (Config maps the choice back to it).
        File single = dir == null ? null : new File(dir, Config.WALLPAPER_NAME);
        if (single != null && single.isFile()) images.add(0, single);
        List<ProjectivyWallpapers.ProviderInfo> providers = ProjectivyWallpapers.listProviders(this);
        int noneIndex = images.size() + providers.size();
        String[] labels = new String[noneIndex + 1];
        for (int i = 0; i < images.size(); i++) labels[i] = images.get(i).getName();
        for (int i = 0; i < providers.size(); i++) {
            labels[images.size() + i] = getString(R.string.wallpaper_addon_choice, providers.get(i).label);
        }
        labels[noneIndex] = getString(R.string.wallpaper_none);
        ProjectivyWallpapers.ProviderInfo activePlugin = ProjectivyWallpapers.selected(this);
        String current = choices.getString(Config.WALLPAPER_CHOICE_KEY, null);
        int checked = -1;
        if (activePlugin != null) {
            for (int i = 0; i < providers.size(); i++) {
                if (providers.get(i).packageName.equals(activePlugin.packageName)
                        && providers.get(i).serviceName.equals(activePlugin.serviceName)) {
                    checked = images.size() + i;
                    break;
                }
            }
        } else {
            checked = "none".equals(current) ? noneIndex : indexOf(images, current);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.wallpaper_label)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == noneIndex) {
                        ProjectivyWallpapers.setSelected(this, null);
                        choices.edit().putString(Config.WALLPAPER_CHOICE_KEY, "none").apply();
                    } else if (which >= images.size()) {
                        ProjectivyWallpapers.ProviderInfo picked = providers.get(which - images.size());
                        ProjectivyWallpapers.setSelected(this, picked);
                        choices.edit().remove(Config.WALLPAPER_CHOICE_KEY).apply();
                        ProjectivyWallpapers.syncIfNeeded(this, true, null);
                    } else {
                        ProjectivyWallpapers.setSelected(this, null);
                        choices.edit().putString(Config.WALLPAPER_CHOICE_KEY,
                                images.get(which).getName()).apply();
                    }
                    changed();
                    Toast.makeText(this, R.string.wallpaper_applied, Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNeutralButton(R.string.wallpaper_theme_default, (dialog, which) -> {
                    ProjectivyWallpapers.setSelected(this, null);
                    choices.edit().remove(Config.WALLPAPER_CHOICE_KEY).apply();
                    changed();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Off, then every app with a TV entry point by name. Saved at once; it is read on the next boot. */
    private void showOpenOnStartPicker() {
        PackageManager pm = getPackageManager();
        List<String[]> apps = new ArrayList<>();
        Intent tv = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(tv, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            boolean seen = false;
            for (String[] a : apps) seen |= a[1].equals(pkg);
            if (!seen) apps.add(new String[]{r.loadLabel(pm).toString(), pkg});
        }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        String[] labels = new String[apps.size() + 1];
        labels[0] = getString(R.string.off);
        String current = choices.getString(OpenOnStart.KEY, "");
        int checked = 0;
        for (int i = 0; i < apps.size(); i++) {
            labels[i + 1] = apps.get(i)[0];
            if (apps.get(i)[1].equals(current)) checked = i + 1;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.open_on_start_label)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) choices.edit().remove(OpenOnStart.KEY).apply();
                    else {
                        OpenOnStart.skipThisBoot(this);
                        choices.edit().putString(OpenOnStart.KEY, apps.get(which - 1)[1]).apply();
                    }
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The picked app's name, its package when it is gone, or Off. */
    private String openOnStartLabel() {
        String pkg = choices.getString(OpenOnStart.KEY, "");
        if (pkg.isEmpty()) return getString(R.string.off);
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private static int indexOf(List<File> images, String name) {
        if (name == null) return -1;
        for (int i = 0; i < images.size(); i++) {
            if (images.get(i).getName().equals(name)) return i;
        }
        return -1;
    }

    /**
     * A choice was saved. Home rebuilds when it next resumes because the change count moved, whether these
     * settings are left with Back or with the remote's Home button (which cancels the activity result).
     */
    private void changed() {
        setResult(RESULT_OK);
        choices.edit().putLong(Config.SETTINGS_REVISION_KEY,
                choices.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
    }

    private void setAdvanced(boolean enabled) {
        advancedEffects = enabled;
        choices.edit().putBoolean("advanced_effects", enabled).apply();
        changed();
        refresh();
    }

    private void refresh() {
        for (int i = 0; i < columnChoices.length; i++) {
            columnChoices[i].setSelected(columns == i + 4);
        }
        for (int i = 0; i < rowChoices.length; i++) {
            rowChoices[i].setSelected(rowsBelowDock == i);
        }
        for (int i = 0; i < dockChoices.length; i++) {
            dockChoices[i].setSelected(dockOpacity == DOCK_OPACITIES[i]);
        }
        for (int i = 0; i < clockChoices.length; i++) {
            clockChoices[i].setSelected(CLOCK_FORMATS[i].equals(clockFormat));
        }
        animationsChoice.setText(getString(R.string.animations_state,
                getString(animations ? R.string.on : R.string.off)));
        advancedChoice.setText(getString(R.string.advanced_effects_state,
                getString(advancedEffects ? R.string.on : R.string.off)));
        advancedChoice.setEnabled(animations);
        advancedChoice.setAlpha(animations ? 1f : 0.5f);
        ProjectivyWallpapers.ProviderInfo activePlugin = ProjectivyWallpapers.selected(this);
        String wallpaperCurrent = choices.getString(Config.WALLPAPER_CHOICE_KEY, null);
        if (activePlugin != null) {
            wallpaperChoice.setText(getString(R.string.wallpaper_state,
                    getString(R.string.wallpaper_addon_choice, activePlugin.label)));
            Intent addonSettings = ProjectivyWallpapers.settingsIntent(this, activePlugin);
            if (addonSettings != null) {
                wallpaperAddonSettings.setText(getString(R.string.wallpaper_addon_configure, activePlugin.label));
                wallpaperAddonSettings.setOnClickListener(v -> open(addonSettings));
                wallpaperAddonSettings.setVisibility(View.VISIBLE);
            } else {
                wallpaperAddonSettings.setVisibility(View.GONE);
            }
        } else {
            wallpaperAddonSettings.setVisibility(View.GONE);
            wallpaperChoice.setText(getString(R.string.wallpaper_state,
                    "none".equals(wallpaperCurrent) ? getString(R.string.wallpaper_none)
                            : wallpaperCurrent != null ? wallpaperCurrent
                            : getString(R.string.wallpaper_theme_default)));
        }
        openOnStartChoice.setText(getString(R.string.open_on_start_state, openOnStartLabel()));
        continueWatchingChoice.setText(getString(R.string.continue_watching_setting,
                getString(PersonalPulse.showContinueWatching(this) ? R.string.state_on : R.string.state_off)));
        dockTitleChoice.setText(getString(R.string.dock_title_setting,
                getString(dockTitle ? R.string.state_on : R.string.state_off)));
        boolean pulseOn = PersonalPulse.isEnabled(this);
        pulseScreenChoice.setText(getString(R.string.pulse_screen_label,
                getString(pulseOn ? R.string.state_on : R.string.state_off)));
        pulseRegionChoice.setText(getString(R.string.pulse_region_label, PersonalPulse.region(this)));
        pulseMoviesChoice.setText(getString(R.string.pulse_mod_movies,
                getString(PersonalPulse.showMovies(this) ? R.string.state_on : R.string.state_off)));
        pulseYoutubeChoice.setText(getString(R.string.pulse_mod_youtube,
                getString(PersonalPulse.showYoutube(this) ? R.string.state_on : R.string.state_off)));
        pulseMemesChoice.setText(getString(R.string.pulse_mod_memes,
                getString(PersonalPulse.showMemes(this) ? R.string.state_on : R.string.state_off)));
        pulseMarketsChoice.setText(getString(R.string.pulse_mod_markets,
                getString(PersonalPulse.showMarkets(this) ? R.string.state_on : R.string.state_off)));
        pulseNewsChoice.setText(getString(R.string.pulse_mod_news,
                getString(PersonalPulse.showNews(this) ? R.string.state_on : R.string.state_off)));
        for (TextView row : new TextView[]{pulseRegionChoice, pulseMoviesChoice, pulseYoutubeChoice,
                pulseMemesChoice, pulseMarketsChoice, pulseNewsChoice}) {
            row.setEnabled(pulseOn);
            row.setAlpha(pulseOn ? 1f : 0.45f);
        }
        followThemeChoice.setSelected(!hasOnTvChoices());
    }

    private void showRegionPicker() {
        String current = PersonalPulse.region(this);
        int checked = 0;
        for (int i = 0; i < PersonalPulse.REGIONS.length; i++) {
            if (PersonalPulse.REGIONS[i].equals(current)) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.pulse_region_label, current))
                .setSingleChoiceItems(PersonalPulse.REGIONS, checked, (dialog, which) -> {
                    PersonalPulse.setRegion(this, PersonalPulse.REGIONS[which]);
                    refresh();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private boolean hasOnTvChoices() {
        return choices.contains("columns") || choices.contains(Config.ROWS_BELOW_DOCK_KEY)
                || choices.contains("animations") || choices.contains("advanced_effects")
                || choices.contains(Config.WALLPAPER_CHOICE_KEY) || choices.contains(ProjectivyWallpapers.KEY_PKG)
                || choices.contains(Config.DOCK_OPACITY_KEY)
                || choices.contains(Config.CLOCK_FORMAT_KEY) || choices.contains(OpenOnStart.KEY);
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_LONG).show();
        }
    }
}
