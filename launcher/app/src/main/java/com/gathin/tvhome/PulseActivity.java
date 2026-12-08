package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lazy-loaded Page 2: Personal Pulse & Watchlist.
 * Fetches personal-feed.json + installed-app PreviewPrograms only when opened.
 */
public final class PulseActivity extends Activity {

    private TextView glanceView;
    private TextView previewView;
    private TextView statusView;
    private RecyclerView shelvesView;
    private View btnRefresh;
    private View btnBack;
    private String region;
    private ShelfAdapter shelfAdapter;
    private final ExecutorService localExec = Executors.newSingleThreadExecutor();
    private PersonalPulse.Feed latestFeed;
    private List<ContinueWatching.AppShelf> latestAppShelves = Collections.emptyList();

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pulse);
        region = PersonalPulse.region(this);
        glanceView = findViewById(R.id.pulseGlance);
        previewView = findViewById(R.id.pulsePreview);
        statusView = findViewById(R.id.pulseStatus);
        shelvesView = findViewById(R.id.pulseShelves);
        btnRefresh = findViewById(R.id.btnPulseRefresh);
        btnBack = findViewById(R.id.btnPulseBack);

        btnRefresh.setOnClickListener(v -> loadAll(true));
        btnBack.setOnClickListener(v -> finish());

        final float density = getResources().getDisplayMetrics().density;
        shelvesView.setLayoutManager(new LinearLayoutManager(this, RecyclerView.VERTICAL, false) {
            @Override
            public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                         @NonNull Rect rect, boolean immediate,
                                                         boolean focusedChildVisible) {
                int top = child.getTop();
                int bottom = child.getBottom();
                int limitTop = getPaddingTop();
                int limitBottom = getHeight() - getPaddingBottom();
                int dy = 0;
                if (top < limitTop) dy = top - limitTop;
                else if (bottom > limitBottom) dy = bottom - limitBottom;
                if (dy == 0) return false;
                if (immediate) parent.scrollBy(0, dy);
                else parent.smoothScrollBy(0, dy);
                return true;
            }
        });
        TopFade.attach(shelvesView, 36f * density);
        shelvesView.setItemAnimator(null);
        shelfAdapter = new ShelfAdapter();
        shelvesView.setAdapter(shelfAdapter);

        loadAll(false);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        localExec.shutdownNow();
    }

    private void loadAll(boolean force) {
        statusView.setText(R.string.pulse_loading);
        statusView.setVisibility(View.VISIBLE);
        if (PersonalPulse.showAppRecs(this)) {
            localExec.execute(() -> {
                List<ContinueWatching.AppShelf> shelves = ContinueWatching.loadAppRecommendationShelves(this, 12);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    latestAppShelves = shelves;
                    if (latestFeed != null) bindAll();
                });
            });
        } else {
            latestAppShelves = Collections.emptyList();
        }
        PersonalPulse.fetch(this, force, (feed, error) -> runOnUiThread(() -> {
            if (isDestroyed()) return;
            latestFeed = feed;
            bindAll();
        }));
    }

    private void bindAll() {
        region = PersonalPulse.region(this);
        StringBuilder glance = new StringBuilder();
        glance.append("Region: ").append(region);
        if (latestFeed != null && PersonalPulse.showMovies(this) && latestFeed.watchlistCount > 0) {
            glance.append(" \u00B7 Watchlist: ").append(latestFeed.watchlistCount);
            if (latestFeed.trendingOverlapCount > 0) {
                glance.append(" (").append(latestFeed.trendingOverlapCount).append(" trending)");
            }
        }
        if (latestFeed != null && !latestFeed.updatedAt.isEmpty()) {
            glance.append(" \u00B7 Updated ").append(latestFeed.updatedAt.replace("T", " ").replace("Z", " UTC"));
        }
        glanceView.setText(glance.toString());

        List<Shelf> shelves = new ArrayList<>();
        if (latestFeed != null && PersonalPulse.showMovies(this) && !latestFeed.movies.isEmpty()) {
            List<CardEntry> cards = new ArrayList<>();
            for (PersonalPulse.MovieItem m : latestFeed.movies) {
                String prov = m.providersFor(region);
                StringBuilder sub = new StringBuilder();
                if (!m.year.isEmpty()) sub.append(m.year);
                if (m.rating > 0) {
                    if (sub.length() > 0) sub.append(" \u00B7 ");
                    sub.append("\u2605 ").append(String.format(Locale.US, "%.1f", m.rating));
                }
                String badge = m.trendingOverlap ? "\u2605 Trending"
                        : m.onWatchlist ? "\u2605 Watchlist"
                        : "Trending";
                List<String> provLogos = m.providerLogosFor(region);
                if (provLogos.isEmpty()) provLogos = m.rentProviderLogosFor(region);
                String img = !m.posterUrl.isEmpty() ? m.posterUrl : m.backdropUrl;
                String preview = m.title + (sub.length() > 0 ? " (" + sub + ")" : "")
                        + (!prov.isEmpty() ? " \u00B7 " + prov : "")
                        + (!m.overview.isEmpty() ? " — " + m.overview : "");
                cards.add(new CardEntry(m.title, sub.toString(), img, badge, prov, provLogos, preview,
                        () -> showMovieDialog(m)));
            }
            shelves.add(new Shelf(getString(R.string.pulse_movies_title, region), true, cards));
        }

        if (PersonalPulse.showAppRecs(this) && !latestAppShelves.isEmpty()) {
            for (ContinueWatching.AppShelf appShelf : latestAppShelves) {
                List<CardEntry> cards = new ArrayList<>();
                for (ContinueWatching.Item item : appShelf.items) {
                    String preview = item.title + (item.subtitle.isEmpty() ? "" : " \u00B7 " + item.subtitle);
                    cards.add(new CardEntry(item.title, item.subtitle, item.posterUri, "", "",
                            Collections.emptyList(), preview, () -> launchIntentUri(item.intentUri)));
                }
                shelves.add(new Shelf("From " + appShelf.appLabel, false, cards));
            }
        }

        if (latestFeed != null && PersonalPulse.showYoutube(this) && !latestFeed.youtube.isEmpty()) {
            List<CardEntry> cards = new ArrayList<>();
            for (PersonalPulse.YoutubeItem y : latestFeed.youtube) {
                String sub = y.channel.isEmpty() ? y.published : y.channel;
                String preview = y.title + (sub.isEmpty() ? "" : " \u00B7 " + sub + " (Plays in SmartTube)");
                cards.add(new CardEntry(y.title, sub, y.thumbnail, "", "",
                        Collections.emptyList(), preview, () -> {
                    if (!PersonalPulse.openInSmartTube(this, y.url)) {
                        Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                    }
                }));
            }
            shelves.add(new Shelf(getString(R.string.pulse_youtube_title), false, cards));
        }

        if (latestFeed != null && PersonalPulse.showMemes(this) && !latestFeed.memes.isEmpty()) {
            List<CardEntry> cards = new ArrayList<>();
            for (PersonalPulse.MemeItem mm : latestFeed.memes) {
                cards.add(new CardEntry(mm.title, mm.subreddit, mm.imageUrl, mm.subreddit, "",
                        Collections.emptyList(), mm.title, () -> showMemeLightbox(mm)));
            }
            shelves.add(new Shelf(getString(R.string.pulse_memes_title), false, cards));
        }

        shelfAdapter.setShelves(shelves);
        if (shelves.isEmpty()) {
            previewView.setVisibility(View.INVISIBLE);
            statusView.setText(R.string.pulse_empty);
            statusView.setVisibility(View.VISIBLE);
            btnRefresh.requestFocus();
        } else {
            statusView.setVisibility(View.GONE);
            shelvesView.post(() -> {
                RecyclerView.ViewHolder vh = shelvesView.findViewHolderForAdapterPosition(0);
                if (vh instanceof ShelfHolder) {
                    RecyclerView row = ((ShelfHolder) vh).list;
                    RecyclerView.ViewHolder cardVh = row.findViewHolderForAdapterPosition(0);
                    if (cardVh != null) cardVh.itemView.requestFocus();
                }
            });
        }
    }

    private void showPreview(String text) {
        if (text == null || text.isEmpty()) {
            previewView.setVisibility(View.INVISIBLE);
        } else {
            previewView.setText(text);
            previewView.setVisibility(View.VISIBLE);
        }
    }

    private void showMovieDialog(PersonalPulse.MovieItem m) {
        Dialog dlg = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_pulse_movie, null);
        View cardClip = view.findViewById(R.id.movieDetailCard);
        final float dp = getResources().getDisplayMetrics().density;
        cardClip.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), 22f * dp);
            }
        });
        cardClip.setClipToOutline(true);

        ImageView backdrop = view.findViewById(R.id.movieDetailBackdrop);
        if (!m.backdropUrl.isEmpty()) PersonalPulse.loadImage(this, m.backdropUrl, backdrop);

        View posterClip = view.findViewById(R.id.movieDetailPosterClip);
        posterClip.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), 14f * dp);
            }
        });
        posterClip.setClipToOutline(true);

        ImageView poster = view.findViewById(R.id.movieDetailPoster);
        String img = !m.posterUrl.isEmpty() ? m.posterUrl : m.backdropUrl;
        PersonalPulse.loadImage(this, img, poster);

        ((TextView) view.findViewById(R.id.movieDetailTitle)).setText(m.title);
        StringBuilder meta = new StringBuilder();
        if (m.rating > 0) meta.append("\u2605 ").append(String.format(Locale.US, "%.1f", m.rating));
        if (!m.year.isEmpty()) {
            if (meta.length() > 0) meta.append("  \u00B7  ");
            meta.append(m.year);
        }
        if (!m.runtime.isEmpty()) {
            if (meta.length() > 0) meta.append("  \u00B7  ");
            meta.append(m.runtime);
        }
        if (!m.genres.isEmpty()) {
            if (meta.length() > 0) meta.append("  \u00B7  ");
            meta.append(m.genres);
        }
        if (meta.length() > 0) meta.append("  \u00B7  ");
        meta.append(m.onWatchlist ? "On Watchlist" : "Trending");
        ((TextView) view.findViewById(R.id.movieDetailMeta)).setText(meta.toString());

        View provRow = view.findViewById(R.id.movieDetailProvidersRow);
        LinearLayout provLogosRow = view.findViewById(R.id.movieDetailProviderLogos);
        TextView provView = view.findViewById(R.id.movieDetailProviders);
        String prov = m.providersFor(region);
        String rentProv = m.rentProvidersFor(region);
        List<String> logoUrls = m.providerLogosFor(region);
        if (!prov.isEmpty()) {
            provView.setText("Streaming (" + region + "): " + prov);
            provView.setTextColor(0xFFFFFFFF);
        } else if (!rentProv.isEmpty()) {
            provView.setText("Rent / Buy (" + region + "): " + rentProv);
            provView.setTextColor(0xD9FFFFFF);
            logoUrls = m.rentProviderLogosFor(region);
        } else {
            provView.setText("Not streaming in " + region);
            provView.setTextColor(0x99FFFFFF);
            logoUrls = Collections.emptyList();
        }
        bindLogoRow(provLogosRow, logoUrls, 24, 6);
        provRow.setVisibility(View.VISIBLE);

        TextView overview = view.findViewById(R.id.movieDetailOverview);
        if (m.overview.isEmpty()) overview.setVisibility(View.GONE);
        else overview.setText(m.overview);

        if (!m.cast.isEmpty()) {
            view.findViewById(R.id.movieDetailCastRow).setVisibility(View.VISIBLE);
            ViewGroup avatars = view.findViewById(R.id.movieDetailCastAvatars);
            StringBuilder names = new StringBuilder();
            int size = Math.round(30 * dp);
            int overlapMargin = Math.round(-6 * dp);
            for (int i = 0; i < m.cast.size(); i++) {
                PersonalPulse.CastMember cm = m.cast.get(i);
                if (names.length() > 0) names.append(" \u00B7 ");
                names.append(cm.name);
                if (!cm.photoUrl.isEmpty()) {
                    ImageView av = new ImageView(this);
                    av.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    av.setBackgroundColor(0xFF222834);
                    av.setOutlineProvider(new ViewOutlineProvider() {
                        @Override
                        public void getOutline(View v, Outline outline) {
                            outline.setOval(0, 0, v.getWidth(), v.getHeight());
                        }
                    });
                    av.setClipToOutline(true);
                    android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(size, size);
                    if (avatars.getChildCount() > 0) lp.setMarginStart(overlapMargin);
                    avatars.addView(av, lp);
                    PersonalPulse.loadImage(this, cm.photoUrl, av);
                }
            }
            ((TextView) view.findViewById(R.id.movieDetailCastNames)).setText(names.toString());
        }

        View watchBtn = view.findViewById(R.id.btnWatchTrailer);
        watchBtn.setOnClickListener(v -> {
            dlg.dismiss();
            String q = Uri.encode(m.title + " " + m.year + " trailer");
            PersonalPulse.openInSmartTube(this, "https://www.youtube.com/results?search_query=" + q);
        });
        view.findViewById(R.id.btnCloseDetail).setOnClickListener(v -> dlg.dismiss());
        view.setOnClickListener(v -> dlg.dismiss());

        dlg.setContentView(view);
        dlg.show();
        watchBtn.requestFocus();
    }

    private void bindLogoRow(LinearLayout row, List<String> urls, int sizeDp, int gapDp) {
        if (row == null) return;
        row.removeAllViews();
        if (urls == null || urls.isEmpty()) {
            row.setVisibility(View.GONE);
            return;
        }
        final float dp = getResources().getDisplayMetrics().density;
        final int size = Math.round(sizeDp * dp);
        final int gap = Math.round(gapDp * dp);
        final float corner = 5f * dp;
        int count = Math.min(3, urls.size());
        for (int i = 0; i < count; i++) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner);
                }
            });
            iv.setClipToOutline(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i > 0) lp.setMarginStart(gap);
            row.addView(iv, lp);
            PersonalPulse.loadImage(this, urls.get(i), iv);
        }
        row.setVisibility(View.VISIBLE);
    }

    private void showMemeLightbox(PersonalPulse.MemeItem mm) {
        Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setBackgroundColor(0xFF000000);
        img.setFocusable(true);
        img.setOnClickListener(v -> dlg.dismiss());
        PersonalPulse.loadImage(this, mm.imageUrl, img);
        dlg.setContentView(img);
        dlg.show();
    }

    private void launchIntentUri(String intentUri) {
        if (intentUri == null || intentUri.isEmpty()) return;
        try {
            Intent intent = Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            finish();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private static final class Shelf {
        final String title;
        final boolean portrait;
        final List<CardEntry> items;

        Shelf(String title, boolean portrait, List<CardEntry> items) {
            this.title = title;
            this.portrait = portrait;
            this.items = items;
        }
    }

    private static final class CardEntry {
        final String title;
        final String subtitle;
        final String imageUrl;
        final String badge;
        final String provider;
        final List<String> providerLogos;
        final String previewText;
        final Runnable onClick;

        CardEntry(String title, String subtitle, String imageUrl, String badge,
                  String provider, List<String> providerLogos, String previewText, Runnable onClick) {
            this.title = title;
            this.subtitle = subtitle;
            this.imageUrl = imageUrl;
            this.badge = badge;
            this.provider = provider;
            this.providerLogos = providerLogos;
            this.previewText = previewText;
            this.onClick = onClick;
        }
    }

    private final class ShelfAdapter extends RecyclerView.Adapter<ShelfHolder> {
        private final List<Shelf> shelves = new ArrayList<>();

        void setShelves(List<Shelf> next) {
            shelves.clear();
            shelves.addAll(next);
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            return shelves.get(position).portrait ? 1 : 0;
        }

        @NonNull
        @Override
        public ShelfHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_pulse_shelf, parent, false);
            return new ShelfHolder(v, viewType == 1);
        }

        @Override
        public void onBindViewHolder(@NonNull ShelfHolder holder, int position) {
            holder.bind(shelves.get(position));
        }

        @Override
        public int getItemCount() {
            return shelves.size();
        }
    }

    private final class ShelfHolder extends RecyclerView.ViewHolder {
        final TextView header;
        final RecyclerView list;
        final View arrowLeft;
        final View arrowRight;
        final CardAdapter adapter;

        ShelfHolder(View v, boolean portrait) {
            super(v);
            float dp = getResources().getDisplayMetrics().density;
            if (portrait) {
                ViewGroup.LayoutParams rootLp = v.getLayoutParams();
                if (rootLp != null) {
                    rootLp.height = Math.round(268 * dp);
                    v.setLayoutParams(rootLp);
                }
                ViewGroup listParent = (ViewGroup) v.findViewById(R.id.pulseRowList).getParent();
                ViewGroup.LayoutParams lp = listParent.getLayoutParams();
                lp.height = Math.round(240 * dp);
                listParent.setLayoutParams(lp);
            }
            header = v.findViewById(R.id.pulseShelfHeader);
            list = v.findViewById(R.id.pulseRowList);
            arrowLeft = v.findViewById(R.id.pulseArrowLeft);
            arrowRight = v.findViewById(R.id.pulseArrowRight);
            for (View arrow : new View[]{arrowLeft, arrowRight}) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.OVAL);
                bg.setColor(0xB3141820);
                bg.setStroke(Math.max(1, Math.round(dp)), 0x26FFFFFF);
                arrow.setBackground(bg);
            }
            list.setLayoutManager(new LinearLayoutManager(PulseActivity.this, LinearLayoutManager.HORIZONTAL, false));
            list.setItemAnimator(null);
            adapter = new CardAdapter(portrait);
            list.setAdapter(adapter);
            list.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                    updateArrows();
                }
            });
        }

        void bind(Shelf shelf) {
            header.setText(shelf.title);
            adapter.setCards(shelf.items);
            list.post(this::updateArrows);
        }

        private void updateArrows() {
            arrowLeft.setVisibility(list.canScrollHorizontally(-1) ? View.VISIBLE : View.INVISIBLE);
            arrowRight.setVisibility(list.canScrollHorizontally(1) ? View.VISIBLE : View.INVISIBLE);
        }
    }

    private final class CardAdapter extends RecyclerView.Adapter<CardHolder> {
        private final boolean portrait;
        private final List<CardEntry> items = new ArrayList<>();

        CardAdapter(boolean portrait) {
            this.portrait = portrait;
        }

        void setCards(List<CardEntry> next) {
            items.clear();
            items.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public CardHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            int layout = portrait ? R.layout.item_pulse_poster : R.layout.item_pulse_card;
            View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
            return new CardHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull CardHolder holder, int position) {
            holder.bind(items.get(position));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private final class CardHolder extends RecyclerView.ViewHolder {
        final View card;
        final View mediaClip;
        final ImageView image;
        final TextView badge;
        final LinearLayout providerLogos;
        final TextView providerBadge;
        final TextView title;
        final TextView subtitle;
        String previewText = "";

        CardHolder(View v) {
            super(v);
            card = v.findViewById(R.id.pulseCard);
            mediaClip = v.findViewById(R.id.pulseMediaClip);
            image = v.findViewById(R.id.pulseImage);
            badge = v.findViewById(R.id.pulseBadge);
            providerLogos = v.findViewById(R.id.pulseProviderLogos);
            providerBadge = v.findViewById(R.id.pulseProviderBadge);
            title = v.findViewById(R.id.pulseCardTitle);
            subtitle = v.findViewById(R.id.pulseCardSubtitle);

            final float dp = v.getResources().getDisplayMetrics().density;
            mediaClip.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), 12f * dp);
                }
            });
            mediaClip.setClipToOutline(true);

            card.setOnFocusChangeListener((view, focused) -> {
                float s = focused ? 1.07f : 1f;
                view.animate().cancel();
                view.animate().scaleX(s).scaleY(s).setDuration(160).start();
                if (focused) showPreview(previewText);
            });
        }

        void bind(CardEntry entry) {
            previewText = entry.previewText;
            title.setText(entry.title);
            subtitle.setText(entry.subtitle);
            subtitle.setVisibility(entry.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            if (entry.badge.isEmpty()) {
                badge.setVisibility(View.GONE);
            } else {
                badge.setText(entry.badge);
                badge.setVisibility(View.VISIBLE);
            }
            if (providerLogos != null && !entry.providerLogos.isEmpty()) {
                bindLogoRow(providerLogos, entry.providerLogos, 20, 4);
                if (providerBadge != null) providerBadge.setVisibility(View.GONE);
            } else {
                if (providerLogos != null) providerLogos.setVisibility(View.GONE);
                if (providerBadge != null) {
                    if (entry.provider.isEmpty()) {
                        providerBadge.setVisibility(View.GONE);
                    } else {
                        providerBadge.setText(entry.provider);
                        providerBadge.setVisibility(View.VISIBLE);
                    }
                }
            }
            PersonalPulse.loadImage(PulseActivity.this, entry.imageUrl, image);
            card.setOnClickListener(v -> entry.onClick.run());
        }
    }
}
