package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lazy-loaded Page 2: Personal Pulse & Watchlist.
 * Fetches personal-feed.json only when opened, caches in memory/SharedPreferences,
 * and renders only the modules enabled in LauncherSettingsActivity.
 */
public final class PulseActivity extends Activity {

    private TextView glanceView;
    private TextView statusView;
    private RecyclerView shelvesView;
    private View btnRefresh;
    private View btnBack;
    private String region;
    private ShelfAdapter shelfAdapter;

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
        statusView = findViewById(R.id.pulseStatus);
        shelvesView = findViewById(R.id.pulseShelves);
        btnRefresh = findViewById(R.id.btnPulseRefresh);
        btnBack = findViewById(R.id.btnPulseBack);

        btnRefresh.setOnClickListener(v -> loadFeed(true));
        btnBack.setOnClickListener(v -> finish());

        shelvesView.setLayoutManager(new LinearLayoutManager(this, RecyclerView.VERTICAL, false));
        shelvesView.setItemAnimator(null);
        shelfAdapter = new ShelfAdapter();
        shelvesView.setAdapter(shelfAdapter);

        loadFeed(false);
    }

    private void loadFeed(boolean force) {
        statusView.setText(R.string.pulse_loading);
        statusView.setVisibility(View.VISIBLE);
        PersonalPulse.fetch(this, force, (feed, error) -> runOnUiThread(() -> {
            if (isDestroyed()) return;
            if (feed == null) {
                statusView.setText(R.string.pulse_empty);
                statusView.setVisibility(View.VISIBLE);
                glanceView.setText(getString(R.string.pulse_region_label, region));
                return;
            }
            bindFeed(feed);
        }));
    }

    private void bindFeed(PersonalPulse.Feed feed) {
        region = PersonalPulse.region(this);
        StringBuilder glance = new StringBuilder();
        glance.append("Region: ").append(region);
        if (PersonalPulse.showMovies(this) && feed.watchlistCount > 0) {
            glance.append(" \u00B7 Watchlist: ").append(feed.watchlistCount);
            if (feed.trendingOverlapCount > 0) {
                glance.append(" (").append(feed.trendingOverlapCount).append(" trending)");
            }
        }
        if (PersonalPulse.showMarkets(this) && !feed.markets.isEmpty()) {
            for (PersonalPulse.MarketItem m : feed.markets) {
                String sign = m.changePct >= 0 ? "+" : "";
                glance.append(" \u00B7 ").append(m.label).append(" ")
                        .append(String.format(Locale.US, "%s%.1f%%", sign, m.changePct));
            }
        }
        if (!feed.updatedAt.isEmpty()) {
            glance.append(" \u00B7 ").append(feed.updatedAt.replace("T", " ").replace("Z", " UTC"));
        }
        glanceView.setText(glance.toString());

        List<Shelf> shelves = new ArrayList<>();
        if (PersonalPulse.showMovies(this) && !feed.movies.isEmpty()) {
            List<CardEntry> cards = new ArrayList<>();
            for (PersonalPulse.MovieItem m : feed.movies) {
                String prov = m.providersFor(region);
                StringBuilder sub = new StringBuilder();
                if (!m.year.isEmpty()) sub.append(m.year);
                if (m.rating > 0) {
                    if (sub.length() > 0) sub.append(" \u00B7 ");
                    sub.append(String.format(Locale.US, "%.1f", m.rating));
                }
                if (!prov.isEmpty()) {
                    if (sub.length() > 0) sub.append(" \u00B7 ");
                    sub.append(prov);
                }
                String badge = m.trendingOverlap ? "Trending \u00B7 Watchlist"
                        : m.onWatchlist ? getString(R.string.pulse_on_watchlist) : "";
                String img = !m.backdropUrl.isEmpty() ? m.backdropUrl : m.posterUrl;
                cards.add(new CardEntry(m.title, sub.toString(), img, badge, () -> showMovieDialog(m)));
            }
            shelves.add(new Shelf(getString(R.string.pulse_movies_title, region), cards));
        }

        if (PersonalPulse.showYoutube(this) && !feed.youtube.isEmpty()) {
            List<CardEntry> cards = new ArrayList<>();
            for (PersonalPulse.YoutubeItem y : feed.youtube) {
                String sub = y.channel.isEmpty() ? y.published : y.channel;
                cards.add(new CardEntry(y.title, sub, y.thumbnail, "",
                        () -> {
                            if (!PersonalPulse.openInSmartTube(this, y.url)) {
                                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                            }
                        }));
            }
            shelves.add(new Shelf(getString(R.string.pulse_youtube_title), cards));
        }

        if (PersonalPulse.showNews(this) && !feed.news.isEmpty()) {
            List<CardEntry> cards = new ArrayList<>();
            for (PersonalPulse.NewsItem n : feed.news) {
                String sub = n.published.isEmpty() ? n.source : n.source + " \u00B7 " + n.published;
                cards.add(new CardEntry(n.title, sub, "", n.source, () -> showNewsDialog(n)));
            }
            shelves.add(new Shelf(getString(R.string.pulse_news_title), cards));
        }

        if (PersonalPulse.showMemes(this) && !feed.memes.isEmpty()) {
            List<CardEntry> cards = new ArrayList<>();
            for (PersonalPulse.MemeItem mm : feed.memes) {
                cards.add(new CardEntry(mm.title, mm.subreddit, mm.imageUrl, mm.subreddit,
                        () -> showMemeDialog(mm)));
            }
            shelves.add(new Shelf(getString(R.string.pulse_memes_title), cards));
        }

        shelfAdapter.setShelves(shelves);
        if (shelves.isEmpty()) {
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

    private void showMovieDialog(PersonalPulse.MovieItem m) {
        String prov = m.providersFor(region);
        StringBuilder msg = new StringBuilder();
        if (!m.year.isEmpty()) msg.append(m.year);
        if (m.rating > 0) msg.append(" \u00B7 ★ ").append(String.format(Locale.US, "%.1f", m.rating));
        if (m.onWatchlist) msg.append(" \u00B7 On Watchlist");
        if (!prov.isEmpty()) msg.append("\nStreaming (").append(region).append("): ").append(prov);
        if (!m.overview.isEmpty()) msg.append("\n\n").append(m.overview);

        new AlertDialog.Builder(this)
                .setTitle(m.title)
                .setMessage(msg.toString())
                .setPositiveButton(R.string.pulse_watch_trailer, (d, w) -> {
                    String q = Uri.encode(m.title + " " + m.year + " trailer");
                    PersonalPulse.openInSmartTube(this, "https://www.youtube.com/results?search_query=" + q);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showNewsDialog(PersonalPulse.NewsItem n) {
        new AlertDialog.Builder(this)
                .setTitle(n.source)
                .setMessage(n.title + (n.published.isEmpty() ? "" : "\n\n" + n.published))
                .setPositiveButton(R.string.library_open, (d, w) -> openUrl(n.url))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showMemeDialog(PersonalPulse.MemeItem mm) {
        new AlertDialog.Builder(this)
                .setTitle(mm.subreddit)
                .setMessage(mm.title)
                .setPositiveButton(R.string.library_open, (d, w) -> openUrl(mm.permalink))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openUrl(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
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
        final List<CardEntry> items;

        Shelf(String title, List<CardEntry> items) {
            this.title = title;
            this.items = items;
        }
    }

    private static final class CardEntry {
        final String title;
        final String subtitle;
        final String imageUrl;
        final String badge;
        final Runnable onClick;

        CardEntry(String title, String subtitle, String imageUrl, String badge, Runnable onClick) {
            this.title = title;
            this.subtitle = subtitle;
            this.imageUrl = imageUrl;
            this.badge = badge;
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

        @NonNull
        @Override
        public ShelfHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_pulse_shelf, parent, false);
            return new ShelfHolder(v);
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

        ShelfHolder(View v) {
            super(v);
            header = v.findViewById(R.id.pulseShelfHeader);
            list = v.findViewById(R.id.pulseRowList);
            arrowLeft = v.findViewById(R.id.pulseArrowLeft);
            arrowRight = v.findViewById(R.id.pulseArrowRight);
            float dp = getResources().getDisplayMetrics().density;
            for (View arrow : new View[]{arrowLeft, arrowRight}) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.OVAL);
                bg.setColor(0xB3141820);
                bg.setStroke(Math.max(1, Math.round(dp)), 0x26FFFFFF);
                arrow.setBackground(bg);
            }
            list.setLayoutManager(new LinearLayoutManager(PulseActivity.this, LinearLayoutManager.HORIZONTAL, false));
            list.setItemAnimator(null);
            adapter = new CardAdapter();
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
        private final List<CardEntry> items = new ArrayList<>();

        void setCards(List<CardEntry> next) {
            items.clear();
            items.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public CardHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_pulse_card, parent, false);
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
        final TextView title;
        final TextView subtitle;

        CardHolder(View v) {
            super(v);
            card = v.findViewById(R.id.pulseCard);
            mediaClip = v.findViewById(R.id.pulseMediaClip);
            image = v.findViewById(R.id.pulseImage);
            badge = v.findViewById(R.id.pulseBadge);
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
            });
        }

        void bind(CardEntry entry) {
            title.setText(entry.title);
            subtitle.setText(entry.subtitle);
            subtitle.setVisibility(entry.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            if (entry.badge.isEmpty()) {
                badge.setVisibility(View.GONE);
            } else {
                badge.setText(entry.badge);
                badge.setVisibility(View.VISIBLE);
            }
            PersonalPulse.loadImage(PulseActivity.this, entry.imageUrl, image);
            card.setOnClickListener(v -> entry.onClick.run());
        }
    }
}
