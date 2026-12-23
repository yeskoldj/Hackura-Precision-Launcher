package com.ysk.hackuracast;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Takes the place of the video beside Android Auto while the car moves: a still cover, the title and three large buttons. */
final class CoverCard extends FrameLayout {
    interface Keys { void press(int keyCode); }

    private static final int MAX_ART_BYTES = 3 * 1024 * 1024;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ImageView backdrop, art;
    private final TextView title, by;
    private final Glyph play, next, prev;
    private String artUrls = "";

    CoverCard(Context c, int columns, float unit, final Keys keys) {
        super(c);
        setClickable(true); // nothing under the card gets the touch
        setBackgroundColor(0xFF15171C);
        setElevation(40 * unit); // above the floating Menu button
        boolean wide = columns >= 900;
        backdrop = new ImageView(c);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setColorFilter(0x99101216);
        addView(backdrop, new LayoutParams(-1, -1));

        LinearLayout box = new LinearLayout(c);
        box.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int edge = Math.round((wide ? 48 : 32) * unit);
        box.setPadding(edge, edge, edge, edge);
        addView(box, new LayoutParams(-1, -1));

        int artW = Math.round((wide ? 560 : columns - 64) * unit);
        final float round = 22 * unit;
        art = new ImageView(c);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(0x22FFFFFF);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), round); }
        });
        art.setClipToOutline(true);
        box.addView(art, new LinearLayout.LayoutParams(artW, artW * 9 / 16));

        LinearLayout side = new LinearLayout(c);
        side.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(wide ? 0 : -1, -2, wide ? 1f : 0f);
        if (wide) sp.leftMargin = edge; else sp.topMargin = Math.round(36 * unit);
        box.addView(side, sp);
        title = text(c, 32 * unit, Color.WHITE, 2);
        title.setTypeface(null, Typeface.BOLD);
        side.addView(title, new LinearLayout.LayoutParams(-1, -2));
        by = text(c, 24 * unit, 0xB3FFFFFF, 1);
        side.addView(by, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = Math.round(44 * unit);
        side.addView(row, rp);
        prev = button(row, Glyph.PREV, 96, unit, KeyEvent.KEYCODE_MEDIA_PREVIOUS, keys);
        play = button(row, Glyph.PAUSE, 120, unit, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, keys);
        next = button(row, Glyph.NEXT, 96, unit, KeyEvent.KEYCODE_MEDIA_NEXT, keys);
    }

    private static TextView text(Context c, float px, int color, int lines) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setTextColor(color);
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private Glyph button(LinearLayout row, int kind, int width, float unit, final int key, final Keys keys) {
        final Glyph g = new Glyph(getContext(), kind);
        boolean main = kind == Glyph.PAUSE;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(48 * unit);
        bg.setColor(main ? Color.WHITE : 0x33FFFFFF);
        g.setBackground(bg);
        g.paint.setColor(main ? 0xFF111111 : Color.WHITE);
        g.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { keys.press(key); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.round(width * unit), Math.round(96 * unit));
        lp.leftMargin = lp.rightMargin = Math.round(17 * unit);
        row.addView(g, lp);
        return g;
    }

    /** urls: covers to try in order, separated by spaces. */
    void show(String name, String author, boolean playing, boolean canSkip, final String urls) {
        title.setText(name);
        by.setText(author);
        by.setVisibility(author.isEmpty() ? GONE : VISIBLE);
        play.kind(playing ? Glyph.PAUSE : Glyph.PLAY);
        next.setVisibility(canSkip ? VISIBLE : GONE);
        prev.setVisibility(canSkip ? VISIBLE : GONE);
        if (urls.isEmpty() || urls.equals(artUrls)) return;
        artUrls = urls;
        new Thread(new Runnable() { @Override public void run() {
            Bitmap found = null;
            for (String u : urls.split(" ")) if ((found = load(u)) != null) break;
            final Bitmap b = found;
            if (b != null) ui.post(new Runnable() { @Override public void run() { if (urls.equals(artUrls)) setArt(b); } });
        } }, "HackuraCast-Cover").start();
    }

    /** Used until the cover arrives, or when the page has none. */
    void still(Bitmap frame) { if (art.getDrawable() == null) setArt(frame); }

    private void setArt(Bitmap b) {
        art.setImageBitmap(b);
        // Shrinking to a few pixels and letting the view stretch it is a blur that costs nothing.
        backdrop.setImageBitmap(Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, 64, 36, true), 12, 7, true));
    }

    private static Bitmap load(String url) {
        if (!url.startsWith("https://")) return null;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] part = new byte[16384];
            for (int n; (n = in.read(part)) > 0; ) { out.write(part, 0, n); if (out.size() > MAX_ART_BYTES) return null; }
            byte[] all = out.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(all, 0, all.length, o);
            o.inJustDecodeBounds = false;
            o.inSampleSize = 1;
            while (o.outWidth / o.inSampleSize > 1400) o.inSampleSize *= 2;
            return BitmapFactory.decodeByteArray(all, 0, all.length, o);
        } catch (Exception e) { return null; }
        finally { if (c != null) c.disconnect(); }
    }

    private static final class Glyph extends View {
        static final int PREV = 0, PLAY = 1, PAUSE = 2, NEXT = 3;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int kind;
        Glyph(Context c, int kind) { super(c); this.kind = kind; }
        void kind(int k) { if (k != kind) { kind = k; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float s = getHeight() * .2f;
            c.translate(getWidth() / 2f, getHeight() / 2f);
            if (kind == PREV) c.scale(-1, 1);
            if (kind == PAUSE) {
                c.drawRect(-s * .8f, -s, -s * .25f, s, paint);
                c.drawRect(s * .25f, -s, s * .8f, s, paint);
                return;
            }
            Path p = new Path();
            p.moveTo(-s * .8f, -s); p.lineTo(kind == PLAY ? s : s * .6f, 0); p.lineTo(-s * .8f, s); p.close();
            c.drawPath(p, paint);
            if (kind != PLAY) c.drawRect(s * .6f, -s, s * .95f, s, paint);
        }
    }
}
