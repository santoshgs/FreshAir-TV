package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Outline;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** Horizontal poster row for Continue watching items, embedded after the dock inside AppAdapter. */
final class ContinueRowAdapter extends RecyclerView.Adapter<ContinueRowAdapter.CardHolder> {

    interface RowNavigation {
        void onContinueFocused(int index);
        boolean onContinueVerticalKey(int index, int keyCode);
    }

    private final Context context;
    private final RowNavigation nav;
    private final boolean animations;
    private final List<ContinueWatching.Item> items = new ArrayList<>();

    ContinueRowAdapter(Context context, RowNavigation nav, boolean animations) {
        this.context = context;
        this.nav = nav;
        this.animations = animations;
    }

    void setItems(List<ContinueWatching.Item> fresh) {
        items.clear();
        if (fresh != null) items.addAll(fresh);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public CardHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_continue_card, parent, false);
        return new CardHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull CardHolder h, int position) {
        ContinueWatching.Item item = items.get(position);
        h.title.setText(item.title);
        h.subtitle.setText(item.subtitle);
        h.subtitle.setVisibility(item.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
        ContinueWatching.loadPoster(context, item, h.poster, h.fallbackIcon);
        if (item.progress > 0f) {
            h.progressTrack.setVisibility(View.VISIBLE);
            int maxW = Math.round(212f * context.getResources().getDisplayMetrics().density);
            ViewGroup.LayoutParams lp = h.progressFill.getLayoutParams();
            lp.width = Math.max(4, Math.round(maxW * item.progress));
            h.progressFill.setLayoutParams(lp);
        } else {
            h.progressTrack.setVisibility(View.GONE);
        }
        h.card.setOnClickListener(v -> {
            if (!ContinueWatching.launch(context, item)) {
                Toast.makeText(context, context.getString(R.string.cant_open, item.title), Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    final class CardHolder extends RecyclerView.ViewHolder {
        final View card;
        final ImageView poster;
        final ImageView fallbackIcon;
        final View progressTrack;
        final View progressFill;
        final TextView title;
        final TextView subtitle;

        CardHolder(View itemView) {
            super(itemView);
            card = itemView.findViewById(R.id.cwCard);
            View clip = itemView.findViewById(R.id.cwMediaClip);
            poster = itemView.findViewById(R.id.cwPoster);
            fallbackIcon = itemView.findViewById(R.id.cwFallbackIcon);
            progressTrack = itemView.findViewById(R.id.cwProgressTrack);
            progressFill = itemView.findViewById(R.id.cwProgressFill);
            title = itemView.findViewById(R.id.cwTitle);
            subtitle = itemView.findViewById(R.id.cwSubtitle);

            final float radius = 12f * itemView.getResources().getDisplayMetrics().density;
            clip.setClipToOutline(true);
            clip.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });

            card.setOnFocusChangeListener((v, focused) -> {
                float s = focused && animations ? 1.07f : 1f;
                v.animate().cancel();
                if (animations) {
                    v.animate().scaleX(s).scaleY(s).setDuration(150).start();
                } else {
                    v.setScaleX(s);
                    v.setScaleY(s);
                }
                int pos = getBindingAdapterPosition();
                if (focused && nav != null && pos != RecyclerView.NO_POSITION) {
                    nav.onContinueFocused(pos);
                }
            });

            card.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                int pos = getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return pos == 0;
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return pos >= items.size() - 1;
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (nav != null && nav.onContinueVerticalKey(pos, keyCode)) {
                        v.playSoundEffect(keyCode == KeyEvent.KEYCODE_DPAD_UP
                                ? SoundEffectConstants.NAVIGATION_UP : SoundEffectConstants.NAVIGATION_DOWN);
                        return true;
                    }
                }
                return false;
            });
        }
    }
}
