package com.crtracker.standalone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Shared dimensions and coordinate mapping for the overlay renderer. */
final class OverlayMetrics {
    static final float FIELD_LEFT_FRAC = 0.0213f;
    static final float FIELD_WIDTH_FRAC = 0.9537f;
    static final float FIELD_TOP_FRAC = 0.1577f;
    static final float FIELD_HEIGHT_FRAC = 0.5838f;

    static final float WIDGET_CENTER_X_FRAC = 0.5f;
    static final float WIDGET_CENTER_Y_FRAC = 0.722f;
    static final float WIDGET_WIDTH_FRAC = 0.28f;
    static final float WIDGET_HEIGHT_DP = 42f;

    static final float DECK_TOP_FRAC = 0.135f;
    static final float DECK_MAX_WIDTH_FRAC = 0.60f;
    static final float DECK_ICON_W_DP = 50f;
    static final float DECK_GAP_DP = 4f;
    static final float DECK_PANEL_PAD_DP = 6f;
    static final float DECK_HEADER_H_DP = 24f;
    static final float DECK_HEADER_GAP_DP = 5f;
    static final float DECK_ROW_GAP_DP = 4f;
    static final float CARD_ASPECT = 1.2f;
    static final float GHOST_ICON_W_DP = 44f;

    int screenW, screenH;
    float density;
    int pad;

    // user design (loaded from OverlayDesign)
    float elixirScale = 1f, elixirBright = 1f;
    float deckScale = 1f, deckBright = 1f;
    float hpScale = 1f, hpBright = 1f;
    volatile boolean hpEnemyOnly = true;
    volatile boolean elixirEnabled = true, deckEnabled = true, hpEnabled = true, ghostEnabled = true;
    int ghostStyle = 0;
    float ghostBright = 1f, ghostScale = 1f;
    int deckVariant = 0, deckPos = 0;
    float deckCx = 0.5f, deckCy = 0.22f;
    int elixirStyle = 0;
    int elixirPos = 0;
    float elixirCx = 0.5f, elixirCy = 0.17f;

    OverlayMetrics(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        int[] size = realScreenSize(c);
        screenW = size[0];
        screenH = size[1];
        pad = Math.max(2, Math.round(dp(4f)));
        loadDesign(c);
    }

    private OverlayMetrics(Context c, int w, int h, float den) {
        density = den;
        screenW = w;
        screenH = h;
        pad = Math.max(2, Math.round(dp(4f)));
        loadDesign(c);
    }

    /**
     * Virtual preview metrics: canvas width is always 1080, height follows the real display
     * aspect ratio, and density is scaled by real screen width. Every element therefore
     * occupies the same horizontal and vertical screen fraction as on the real device.
     */
    static OverlayMetrics forPreview(Context c) {
        float den = c.getResources().getDisplayMetrics().density;
        int[] real = realScreenSize(c);
        int vh = ResolutionScale.previewHeight(real[0], real[1]);
        return new OverlayMetrics(c, ResolutionScale.PREVIEW_WIDTH, vh,
                ResolutionScale.previewDensity(den, real[0]));
    }

    /** Re-reads real display geometry/density after rotation, resize, density or font scale changes. */
    void reloadDisplay(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        int[] size = realScreenSize(c);
        screenW = size[0];
        screenH = size[1];
        pad = Math.max(2, Math.round(dp(4f)));
        loadDesign(c);
    }

    private static int[] realScreenSize(Context c) {
        int w = 0, h = 0;
        try {
            Display d = null;
            if (Build.VERSION.SDK_INT >= 30) {
                try { d = c.getDisplay(); } catch (Exception ignored) {}
            }
            if (d == null) {
                WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) d = wm.getDefaultDisplay();
            }
            if (d != null) {
                Point p = new Point();
                d.getRealSize(p);
                if (p.x > 0 && p.y > 0) { w = p.x; h = p.y; }
            }
        } catch (Exception ignored) {}
        if (w <= 0 || h <= 0) {
            try {
                w = c.getResources().getDisplayMetrics().widthPixels;
                h = c.getResources().getDisplayMetrics().heightPixels;
            } catch (Exception ignored) {}
        }
        if (w <= 0 || h <= 0) {
            w = ResolutionScale.PREVIEW_WIDTH;
            h = ResolutionScale.PREVIEW_HEIGHT;
        }
        return new int[]{w, h};
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    void loadDesign(Context c) {
        elixirScale = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_ELIXIR_SCALE,
                OverlayDesign.DEF_ELIXIR_SCALE), 0.5f, 2.0f);
        elixirBright = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_ELIXIR_BRIGHT,
                OverlayDesign.DEF_ELIXIR_BRIGHT), 0.35f, 1.0f);
        deckScale = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_DECK_SCALE,
                OverlayDesign.DEF_DECK_SCALE), 0.5f, 2.0f);
        deckBright = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_DECK_BRIGHT,
                OverlayDesign.DEF_DECK_BRIGHT), 0.35f, 1.0f);
        hpScale = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_HP_SCALE,
                OverlayDesign.DEF_HP_SCALE), 0.5f, 2.0f);
        hpBright = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_HP_BRIGHT,
                OverlayDesign.DEF_HP_BRIGHT), 0.35f, 1.0f);
        elixirEnabled = OverlayDesign.getBool(c, OverlayDesign.K_ELIXIR_ENABLED, OverlayDesign.DEF_ELIXIR_ENABLED);
        deckEnabled = OverlayDesign.getBool(c, OverlayDesign.K_DECK_ENABLED, OverlayDesign.DEF_DECK_ENABLED);
        hpEnabled = OverlayDesign.getBool(c, OverlayDesign.K_HP_ENABLED, OverlayDesign.DEF_HP_ENABLED);
        hpEnemyOnly = OverlayDesign.getBool(c, OverlayDesign.K_HP_ENEMY_ONLY, OverlayDesign.DEF_HP_ENEMY_ONLY);
        ghostEnabled = OverlayDesign.getBool(c, OverlayDesign.K_GHOST_ENABLED, OverlayDesign.DEF_GHOST_ENABLED);
        ghostStyle = OverlayDesign.getInt(c, OverlayDesign.K_GHOST_STYLE, OverlayDesign.DEF_GHOST_STYLE);
        if (ghostStyle < 0 || ghostStyle > 2) ghostStyle = 0;
        ghostBright = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_GHOST_BRIGHT,
                OverlayDesign.DEF_GHOST_BRIGHT), 0.35f, 1.0f);
        ghostScale = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_GHOST_SCALE,
                OverlayDesign.DEF_GHOST_SCALE), 0.5f, 2.0f);
        deckVariant = OverlayDesign.getInt(c, OverlayDesign.K_DECK_VARIANT,
                OverlayDesign.DEF_DECK_VARIANT);
        if (deckVariant < 0 || deckVariant > 3) deckVariant = 0;
        deckPos = OverlayDesign.getInt(c, OverlayDesign.K_DECK_POS,
                OverlayDesign.DEF_DECK_POS);
        float cx;
        float cy;
        switch (deckPos) {
            case 1: cx = 0.50f; cy = 0.68f; break;
            case 2: cx = 0.34f; cy = 0.17f; break;
            case 3: cx = 0.66f; cy = 0.17f; break;
            case 4:
                cx = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_DECK_X,
                        OverlayDesign.DEF_DECK_X), 0f, 1f);
                cy = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_DECK_Y,
                        OverlayDesign.DEF_DECK_Y), 0f, 1f);
                break;
            default: cx = 0.50f; cy = 0.22f; deckPos = 0; break;
        }
        deckCx = cx;
        deckCy = cy;

        elixirStyle = OverlayDesign.getInt(c, OverlayDesign.K_ELIXIR_STYLE, OverlayDesign.DEF_ELIXIR_STYLE);
        if (elixirStyle < 0 || elixirStyle > 4) elixirStyle = 0;
        elixirPos = OverlayDesign.getInt(c, OverlayDesign.K_ELIXIR_POS, OverlayDesign.DEF_ELIXIR_POS);
        float ex, ey;
        switch (elixirPos) {
            case 1: ex = 0.50f; ey = 0.74f; break;
            case 2: ex = 0.24f; ey = 0.12f; break;
            case 3: ex = 0.76f; ey = 0.12f; break;
            case 4:
                ex = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_ELIXIR_X,
                        OverlayDesign.DEF_ELIXIR_X), 0f, 1f);
                ey = clamp(OverlayDesign.getFloat(c, OverlayDesign.K_ELIXIR_Y,
                        OverlayDesign.DEF_ELIXIR_Y), 0f, 1f);
                break;
            default: ex = 0.50f; ey = 0.17f; elixirPos = 0; break;
        }
        elixirCx = ex;
        elixirCy = ey;
    }

    float dp(float v) { return v * density; }
    // Overlay text uses fixed dp so large system font scales cannot clip fixed-size badges/pills.
    float sp(float v) { return ResolutionScale.overlayTextSize(v, density); }

    float worldX(int worldX) {
        return screenW * FIELD_LEFT_FRAC + (worldX / 18000f) * screenW * FIELD_WIDTH_FRAC;
    }
    float worldY(int worldY) {
        return screenH * FIELD_TOP_FRAC + (worldY / 32000f) * screenH * FIELD_HEIGHT_FRAC;
    }

    // ---- widget window ----
    int widgetBoxW() { return (int) Math.ceil(screenW * WIDGET_WIDTH_FRAC); }
    int widgetBoxH() { return (int) Math.ceil(dp(WIDGET_HEIGHT_DP)); }
    int widgetWinW() { return widgetBoxW() + 2 * pad; }
    int widgetWinH() { return widgetBoxH() + 2 * pad; }
    int widgetWinX() {
        float cx = screenW * WIDGET_CENTER_X_FRAC;
        return Math.round(cx - widgetBoxW() / 2f) - pad;
    }
    int widgetWinY() {
        float cy = screenH * WIDGET_CENTER_Y_FRAC;
        return Math.round(cy - widgetBoxH() / 2f) - pad;
    }

    // ---- deck layout (variable variants: 2x4 without/with panel, 1x8 row, hand only 1x4) ----
    int deckCols() { return deckVariant == 2 ? 8 : 4; }
    int deckRows() { return (deckVariant == 0 || deckVariant == 1) ? 2 : 1; }
    int deckDrawCount() { return deckCols() * deckRows(); }
    float deckGap() { return dp(deckVariant == 2 ? 2.5f : 4f); }
    float deckIconBaseDp() { return deckVariant == 2 ? 44f : (deckVariant == 3 ? 56f : 50f); }
    float deckIconW() {
        // Keep the whole deck window (including panel and window padding) on screen
        // even on narrow phones or with the maximum size scale.
        return ResolutionScale.fitDeckIconWidth(dp(deckIconBaseDp()) * deckScale,
                screenW, pad, deckPanelPad(), deckGap(), deckCols());
    }
    float deckIconH() { return deckIconW() * CARD_ASPECT; }
    float deckTotalW() { return deckCols() * deckIconW() + (deckCols() - 1) * deckGap(); }
    float deckPanelPad() { return dp(DECK_PANEL_PAD_DP); }
    float deckRowGap() { return dp(DECK_ROW_GAP_DP); }
    int deckPanelW() { return (int) Math.ceil(deckTotalW() + 2f * deckPanelPad()); }
    int deckPanelH() {
        return (int) Math.ceil(2f * deckPanelPad()
                + deckRows() * deckIconH() + (deckRows() - 1) * deckRowGap());
    }
    // ---- standalone elixir bar (own position, size and brightness) ----
    static final float ELIXIR_BAR_W_DP = 130f;
    static final float ELIXIR_BAR_H_DP = 24f;
    float elixirBarW() {
        return ResolutionScale.fitElixirBarWidth(dp(ELIXIR_BAR_W_DP) * elixirScale, screenW, pad);
    }
    float elixirBarH() { return dp(ELIXIR_BAR_H_DP) * elixirScale; }
    int elixirWinW() { return (int) Math.ceil(elixirBarW()) + 2 * pad; }
    int elixirWinH() { return (int) Math.ceil(elixirBarH()) + 2 * pad; }
    int elixirWinX() {
        int left = Math.round(screenW * elixirCx - elixirBarW() / 2f);
        int max = Math.max(0, screenW - (int) Math.ceil(elixirBarW()));
        if (left < 0) left = 0;
        if (left > max) left = max;
        return left - pad;
    }
    int elixirWinY() {
        int top = Math.round(screenH * elixirCy - elixirBarH() / 2f);
        int max = Math.max(0, screenH - (int) Math.ceil(elixirBarH()));
        if (top < 0) top = 0;
        if (top > max) top = max;
        return top - pad;
    }
    int deckWinW() { return deckPanelW() + 2 * pad; }
    int deckWinH() { return deckPanelH() + 2 * pad; }
    int deckWinX() {
        int left = Math.round(screenW * deckCx - deckPanelW() / 2f);
        int max = Math.max(0, screenW - deckPanelW());
        if (left < 0) left = 0;
        if (left > max) left = max;
        return left - pad;
    }
    int deckWinY() {
        int top = Math.round(screenH * deckCy - deckPanelH() / 2f);
        int max = Math.max(0, screenH - deckPanelH());
        if (top < 0) top = 0;
        if (top > max) top = max;
        return top - pad;
    }
}

/** Small overlay panel with the opponent elixir indicator. */
final class ElixirWidgetView extends View {
    private final OverlayMetrics m;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private boolean active = false;
    private String text = "--";
    private static final int COL_BG = 0xFF0F1420;
    private static final int COL_MUTED = 0xFF8F9DB8;
    private static final int COL_RED = 0xFFFF5B6E;

    ElixirWidgetView(Context c, OverlayMetrics m) {
        super(c);
        this.m = m;
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    void setState(TrackerState st) {
        boolean a = st != null && st.active;
        String t = a ? String.format(Locale.US, "%.1f", st.oppElixir) : "--";
        if (a == active && t.equals(text)) return;
        active = a;
        text = t;
        invalidate();
    }

    void clear() {
        if (!active && "--".equals(text)) return;
        active = false; text = "--"; invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = m.pad, top = m.pad;
        float right = left + m.widgetBoxW(), bottom = top + m.widgetBoxH();
        double elixir = active ? Double.parseDouble(text.replace(',', '.')) : 0.0;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(COL_BG);
        r.set(left, top, right, bottom);
        canvas.drawRoundRect(r, m.dp(10), m.dp(10), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(m.dp(1.5f));
        paint.setColor(0xCCFF5B6E);
        canvas.drawRoundRect(r, m.dp(10), m.dp(10), paint);

        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(m.sp(10.2f));
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(COL_RED);
        canvas.drawText("ELIXIR OPP", left + m.dp(10), top + m.dp(17.5f), paint);

        paint.setTextAlign(Paint.Align.RIGHT);
        paint.setTextSize(m.sp(21.5f));
        paint.setColor(active ? COL_RED : COL_MUTED);
        canvas.drawText(text, right - m.dp(10), top + m.dp(24.5f), paint);

        float barLeft = left + m.dp(10), barRight = right - m.dp(10);
        float barTop = top + m.dp(31.5f), barH = m.dp(7.0f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF0B1020);
        r.set(barLeft, barTop, barRight, barTop + barH);
        canvas.drawRoundRect(r, m.dp(3.5f), m.dp(3.5f), paint);
        float ratio = (float) Math.max(0.0, Math.min(1.0, elixir / 10.0));
        if (active && ratio > 0f) {
            paint.setColor(COL_RED);
            r.set(barLeft, barTop, barLeft + (barRight - barLeft) * ratio, barTop + barH);
            canvas.drawRoundRect(r, m.dp(3.5f), m.dp(3.5f), paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(m.dp(0.8f));
        paint.setColor(0x552B3854);
        r.set(barLeft, barTop, barRight, barTop + barH);
        canvas.drawRoundRect(r, m.dp(3.5f), m.dp(3.5f), paint);
        paint.setStrokeWidth(m.dp(1.0f));
        for (int i = 1; i < 10; i++) {
            float tx = barLeft + (barRight - barLeft) * i / 10f;
            canvas.drawLine(tx, barTop, tx, barTop + barH, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }
}

/** Opponent deck overlay panel: cards (multiple variants, size, brightness and position). */
final class OppDeckView extends View {
    private final OverlayMetrics m;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final int[] ids = new int[8];
    private final int[] styles = new int[8];
    private final int[] costs = new int[8];
    private final String[] costTexts = new String[8];
    private final Bitmap[] icons = new Bitmap[8];
    private final RectF clipR = new RectF();
    private final Paint.FontMetrics fm = new Paint.FontMetrics();
    private boolean active = false;
    private String lastSig = null;

    OppDeckView(Context c, OverlayMetrics m) {
        super(c);
        this.m = m;
        setVisibility(INVISIBLE);
    }

    static int mulAlpha(int color, float f) {
        if (f < 0f) f = 0f;
        if (f > 1f) f = 1f;
        int a = Math.round(((color >>> 24) & 0xFF) * f);
        if (a < 0) a = 0;
        if (a > 255) a = 255;
        return (a << 24) | (color & 0x00FFFFFF);
    }

    void setState(TrackerState st) {
        boolean a = st != null && st.active && m.deckEnabled;
        if (!a) {
            if (active) {
                active = false;
                lastSig = null;
                setVisibility(INVISIBLE);
            }
            return;
        }
        StringBuilder sb = new StringBuilder("on|");
        if (st.oppDeck != null) {
            for (int i = 0; i < st.oppDeck.size(); i++) {
                sb.append(',').append(st.oppDeck.get(i));
                if (st.oppDeckForms != null && i < st.oppDeckForms.size())
                    sb.append('x').append(st.oppDeckForms.get(i));
            }
        }
        sb.append('|');
        if (st.oppQueue != null) for (Integer id : st.oppQueue) sb.append(',').append(id);
        String sig = sb.toString();
        if (active && sig.equals(lastSig)) return;
        boolean wasVisible = active;
        active = true;
        lastSig = sig;
        rebuild(st);
        if (!wasVisible || getVisibility() != VISIBLE) setVisibility(VISIBLE);
        invalidate();
    }

    void clear() {
        active = false;
        lastSig = null;
        setVisibility(INVISIBLE);
    }

    private void rebuild(TrackerState st) {
        for (int i = 0; i < 8; i++) {
            ids[i] = -1; styles[i] = 1; costs[i] = -1; costTexts[i] = null; icons[i] = null;
        }
        List<Integer> deck = st.oppDeck != null ? st.oppDeck : java.util.Collections.<Integer>emptyList();
        List<Integer> forms = st.oppDeckForms;
        List<Integer> queue = st.oppQueue != null ? st.oppQueue : java.util.Collections.<Integer>emptyList();
        Map<Integer, Integer> formById = new HashMap<>();
        if (forms != null) {
            for (int i = 0; i < deck.size() && i < forms.size(); i++) {
                if (deck.get(i) != null) formById.put(deck.get(i), forms.get(i) != null ? forms.get(i) : 0);
            }
        }
        Set<Integer> inQueue = new HashSet<>();
        for (Integer id : queue) if (id != null) inQueue.add(id);
        List<Integer> hand = new ArrayList<>(), cooldown = new ArrayList<>();
        for (Integer id : deck) {
            if (id == null) continue;
            if (inQueue.contains(id)) cooldown.add(id); else hand.add(id);
        }
        int idx = 0;
        for (Integer id : hand) {
            if (idx >= 4) break;
            int form = formById.containsKey(id) ? formById.get(id) : 0;
            ids[idx] = id; styles[idx] = 0;
            icons[idx] = CardIcons.getFormCard(getContext(), id, form);
            Integer c = CardsData.cost(id);
            costs[idx] = c != null ? c : -1;
            costTexts[idx] = c != null ? String.valueOf(c) : null;
            idx++;
        }
        while (idx < 4) { ids[idx] = -1; styles[idx] = 1; idx++; }
        for (Integer id : cooldown) {
            if (idx >= 8) break;
            int form = formById.containsKey(id) ? formById.get(id) : 0;
            ids[idx] = id; styles[idx] = 2;
            icons[idx] = CardIcons.getFormCard(getContext(), id, form);
            Integer c = CardsData.cost(id);
            costs[idx] = c != null ? c : -1;
            costTexts[idx] = c != null ? String.valueOf(c) : null;
            idx++;
        }
        while (idx < 8) { ids[idx] = -1; styles[idx] = 1; idx++; }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!active) return;
        float gap = m.deckGap(), iconW = m.deckIconW(), iconH = m.deckIconH();
        float totalW = m.deckTotalW();
        float pad = m.deckPanelPad();
        float panelL = m.pad, panelT = m.pad;
        float panelR = panelL + m.deckPanelW(), panelB = panelT + m.deckPanelH();
        float left = panelL + pad, top = panelT + pad;
        float rad = m.dp(12f);
        float db = m.deckBright;

        // variant 1 = cards with a large semi-transparent panel background
        if (m.deckVariant == 1) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(mulAlpha(0x80151D31, db));
            r.set(panelL, panelT, panelR, panelB);
            canvas.drawRoundRect(r, rad, rad, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(m.dp(2.0f));
            paint.setColor(mulAlpha(0xCCDCE8FF, db));
            canvas.drawRoundRect(r, rad, rad, paint);
        }

        float cardsTop = top;
        float rowGap = m.deckRowGap();
        float cardRad = m.dp(6f);
        int cols = m.deckCols();
        int count = m.deckDrawCount();
        float cs = Math.max(0.55f, Math.min(1.9f, iconW / m.dp(m.deckIconBaseDp())));

        for (int i = 0; i < count; i++) {
            int row = i / cols, col = i % cols;
            float l = left + col * (iconW + gap);
            float t = cardsTop + row * (iconH + rowGap);
            float rr = l + iconW, b = t + iconH;
            int style = styles[i];
            Bitmap bmp = icons[i];
            if (style == 1 || ids[i] < 0 || bmp == null) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(mulAlpha(0xCCFFFFFF, db));
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(m.sp(20.0f * cs));
                paint.setShadowLayer(m.dp(2.5f), 0f, m.dp(1f), mulAlpha(0xCC000000, db));
                paint.getFontMetrics(fm);
                canvas.drawText("?", (l + rr) / 2f, (t + b) / 2f - (fm.ascent + fm.descent) / 2f, paint);
                paint.clearShadowLayer();
                continue;
            }
            boolean inHand = (style == 0);
            clipR.set(l + m.dp(1f), t + m.dp(1f), rr - m.dp(1f), b - m.dp(1f));
            clip.reset();
            clip.addRoundRect(clipR, cardRad - m.dp(0.5f), cardRad - m.dp(0.5f), Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.round((inHand ? 255 : 125) * db));
            r.set(l + m.dp(1f), t + m.dp(1f), rr - m.dp(1f), b - m.dp(1f));
            canvas.drawBitmap(bmp, null, r, paint);
            paint.setAlpha(255);
            canvas.restore();
            int cost = costs[i];
            if (cost >= 0) {
                float br = m.dp(7.2f) * cs;
                float cx = l + m.dp(10.5f) * cs, cy = b - m.dp(10.5f) * cs;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(mulAlpha(0xCC8F45FF, db));
                canvas.drawCircle(cx, cy, br, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(m.dp(1.1f) * cs);
                paint.setColor(mulAlpha(0xCCF4EAFF, db));
                canvas.drawCircle(cx, cy, br, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(mulAlpha(0xE6FFFFFF, db));
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(m.sp(8.6f * cs));
                paint.getFontMetrics(fm);
                String ct = costTexts[i] != null ? costTexts[i] : String.valueOf(cost);
                canvas.drawText(ct, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }
}

/** Standalone overlay elixir bar - a separate element with its own position. */
final class ElixirBarView extends View {
    private static final Paint BAR_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF BAR_RECT = new RectF();
    private static final Path BAR_CLIP = new Path();
    private final OverlayMetrics m;
    private boolean active = false;
    private String elixirText = "--";
    private float elixirRatio = 0f;
    private int elixirTenths = Integer.MIN_VALUE;

    ElixirBarView(Context c, OverlayMetrics m) {
        super(c);
        this.m = m;
        setVisibility(INVISIBLE);
    }

    void setState(TrackerState st) {
        boolean a = st != null && st.active && m.elixirEnabled;
        if (!a) {
            if (active) {
                active = false;
                setVisibility(INVISIBLE);
            }
            return;
        }
        int tenths = (int) Math.round(st.oppElixir * 10.0);
        float ratio = (float) Math.max(0.0, Math.min(1.0, st.oppElixir / 10.0));
        if (active && tenths == elixirTenths && ratio == elixirRatio) return;
        boolean wasVisible = active;
        active = true;
        elixirTenths = tenths;
        elixirText = String.format(Locale.US, "%.1f", tenths / 10.0);
        elixirRatio = ratio;
        if (!wasVisible || getVisibility() != VISIBLE) setVisibility(VISIBLE);
        invalidate();
    }

    void clear() {
        active = false;
        elixirTenths = Integer.MIN_VALUE;
        setVisibility(INVISIBLE);
    }

    static void drawBar(Canvas canvas, OverlayMetrics m, float left, float top,
                        String elixirText, float elixirRatio, float bright) {
        Paint paint = BAR_PAINT;
        RectF r = BAR_RECT;
        Path clip = BAR_CLIP;
        float sc = m.elixirScale;
        float br = bright;
        float w = m.elixirBarW();
        float h = m.elixirBarH();
        float rad = h / 2f;
        int style = m.elixirStyle;
        float ratio = Math.max(0f, Math.min(1f, elixirRatio));
        paint.setStyle(Paint.Style.FILL);
        if (style == 0) {
            // Classic: purple pill, label on the left, value on the right, continuous fill
            paint.setColor(OppDeckView.mulAlpha(0xA62A174E, br));
            r.set(left, top, left + w, top + h);
            canvas.drawRoundRect(r, rad, rad, paint);
            float fillW = Math.max(h, w * ratio);
            clip.reset();
            clip.addRoundRect(r, rad, rad, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            paint.setColor(OppDeckView.mulAlpha(0xB88D44FF, br));
            canvas.drawRect(left, top, left + fillW, top + h, paint);
            paint.setColor(OppDeckView.mulAlpha(0x26FFFFFF, br));
            canvas.drawRect(left, top, left + w, top + h * 0.45f, paint);
            canvas.restore();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(m.dp(1.6f));
            paint.setColor(OppDeckView.mulAlpha(0xDDF4EAFF, br));
            r.set(left, top, left + w, top + h);
            canvas.drawRoundRect(r, rad, rad, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(m.sp(8.4f * sc));
            paint.setColor(OppDeckView.mulAlpha(0xE6F2E8FF, br));
            Paint.FontMetrics fm = paint.getFontMetrics();
            float cy = top + h / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText("ELIXIR", left + m.dp(9f * sc), cy, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            paint.setTextSize(m.sp(15.0f * sc));
            paint.setColor(OppDeckView.mulAlpha(0xFFFFFFFF, br));
            fm = paint.getFontMetrics();
            cy = top + h / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(elixirText, left + w - m.dp(10f * sc), cy, paint);
        } else if (style == 1) {
            // Centered: large number in the center, no label, strong gradient
            paint.setColor(OppDeckView.mulAlpha(0xC02A174E, br));
            r.set(left, top, left + w, top + h);
            canvas.drawRoundRect(r, rad, rad, paint);
            float fillW = Math.max(h, w * ratio);
            clip.reset();
            clip.addRoundRect(r, rad, rad, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            paint.setColor(OppDeckView.mulAlpha(0xDD8D44FF, br));
            canvas.drawRect(left, top, left + fillW, top + h, paint);
            paint.setColor(OppDeckView.mulAlpha(0x33FFFFFF, br));
            canvas.drawRect(left, top, left + w, top + h * 0.45f, paint);
            canvas.restore();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(m.dp(1.8f));
            paint.setColor(OppDeckView.mulAlpha(0xFFF4EAFF, br));
            r.set(left, top, left + w, top + h);
            canvas.drawRoundRect(r, rad, rad, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(m.sp(16.0f * sc));
            paint.setColor(OppDeckView.mulAlpha(0xFFFFFFFF, br));
            Paint.FontMetrics fm = paint.getFontMetrics();
            canvas.drawText(elixirText, left + w / 2f,
                    top + h / 2f - (fm.ascent + fm.descent) / 2f, paint);
        } else if (style == 2) {
            // Neon: dark pill with a neon outline and a thin bar at the bottom
            paint.setColor(OppDeckView.mulAlpha(0xEE0A0F1E, br));
            r.set(left, top, left + w, top + h);
            canvas.drawRoundRect(r, rad, rad, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(m.dp(5.0f));
            paint.setColor(OppDeckView.mulAlpha(0x558D44FF, br));
            canvas.drawRoundRect(r, rad, rad, paint);
            paint.setStrokeWidth(m.dp(2.0f));
            paint.setColor(OppDeckView.mulAlpha(0xFFC084FF, br));
            canvas.drawRoundRect(r, rad, rad, paint);
            // bottom progress line
            float barL = left + m.dp(10f * sc), barR = left + w - m.dp(10f * sc);
            float barH = Math.max(m.dp(3f), h * 0.12f);
            float barT = top + h - m.dp(6f * sc) - barH;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(OppDeckView.mulAlpha(0xFF1C2740, br));
            r.set(barL, barT, barR, barT + barH);
            canvas.drawRoundRect(r, barH / 2f, barH / 2f, paint);
            paint.setColor(OppDeckView.mulAlpha(0xFFB06CFF, br));
            r.set(barL, barT, barL + (barR - barL) * ratio, barT + barH);
            canvas.drawRoundRect(r, barH / 2f, barH / 2f, paint);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(m.sp(8.0f * sc));
            paint.setColor(OppDeckView.mulAlpha(0xFFB9A6FF, br));
            Paint.FontMetrics fm = paint.getFontMetrics();
            float cy = top + (h - barH - m.dp(5f * sc)) / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText("ELIXIR", left + m.dp(11f * sc), cy, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            paint.setTextSize(m.sp(15.5f * sc));
            paint.setColor(OppDeckView.mulAlpha(0xFFF4EEFF, br));
            fm = paint.getFontMetrics();
            cy = top + (h - barH - m.dp(5f * sc)) / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(elixirText, left + w - m.dp(11f * sc), cy, paint);
        } else if (style == 3) {
            // Segmented: dark pill, 10 blocks according to elixir, large number on the left
            paint.setColor(OppDeckView.mulAlpha(0xDD10182C, br));
            r.set(left, top, left + w, top + h);
            canvas.drawRoundRect(r, rad, rad, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(m.dp(1.6f));
            paint.setColor(OppDeckView.mulAlpha(0xCCDCE8FF, br));
            canvas.drawRoundRect(r, rad, rad, paint);
            int blocks = 10;
            float padX = m.dp(9f * sc), gapX = m.dp(2f * sc);
            float bw = (w - 2f * padX - (blocks - 1) * gapX) / blocks;
            float bh = Math.max(m.dp(3f), h * 0.16f);
            float by = top + h - m.dp(6f * sc) - bh;
            paint.setStyle(Paint.Style.FILL);
            int filled = Math.round(ratio * blocks);
            for (int i = 0; i < blocks; i++) {
                float bx = left + padX + i * (bw + gapX);
                paint.setColor(i < filled ? OppDeckView.mulAlpha(0xFF9B5CFF, br)
                        : OppDeckView.mulAlpha(0x553A4663, br));
                r.set(bx, by, bx + bw, by + bh);
                canvas.drawRoundRect(r, m.dp(1.5f), m.dp(1.5f), paint);
            }
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(m.sp(17.0f * sc));
            paint.setColor(OppDeckView.mulAlpha(0xFFFFFFFF, br));
            Paint.FontMetrics fm = paint.getFontMetrics();
            float cy = top + (h - bh - m.dp(4f * sc)) / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(elixirText, left + m.dp(11f * sc), cy, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            paint.setTextSize(m.sp(8.0f * sc));
            paint.setColor(OppDeckView.mulAlpha(0xFFB9C9E8, br));
            fm = paint.getFontMetrics();
            cy = top + (h - bh - m.dp(4f * sc)) / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText("ELIXIR", left + w - m.dp(11f * sc), cy, paint);
        } else {
            // Number only: just a large number with no background or bar
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(m.sp(19.0f * sc));
            paint.setShadowLayer(m.dp(4f), 0f, m.dp(1.5f), OppDeckView.mulAlpha(0xEE000000, br));
            paint.setColor(OppDeckView.mulAlpha(0xFFFFFFFF, br));
            Paint.FontMetrics fm = paint.getFontMetrics();
            canvas.drawText(elixirText, left + w / 2f,
                    top + h / 2f - (fm.ascent + fm.descent) / 2f, paint);
            paint.clearShadowLayer();
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!active) return;
        drawBar(canvas, m, m.pad, m.pad, elixirText, elixirRatio, m.elixirBright);
    }
}

/** One persistent fullscreen layer for all prediction ghosts (no window add/remove during battle). */
final class GhostOverlayView extends View implements Runnable {
    private final OverlayMetrics m;
    private List<GhostView> ghosts = new ArrayList<>();
    private boolean running = false;

    GhostOverlayView(Context c, OverlayMetrics m) {
        super(c);
        this.m = m;
    }

    void setGhosts(List<GhostView> list) {
        if (list == null || list.isEmpty()) {
            if (ghosts.isEmpty()) return;
            ghosts = new ArrayList<>();
            if (running) {
                running = false;
                removeCallbacks(this);
            }
            invalidate();
            return;
        }
        ghosts = new ArrayList<>(list);
        if (!running) {
            running = true;
            postDelayed(this, GhostView.ANIM_INTERVAL);
        }
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        running = false;
        removeCallbacks(this);
    }

    @Override public void run() {
        if (!running) return;
        if (ghosts.isEmpty()) {
            running = false;
            return;
        }
        // Invalidate only the union of ghost bounds instead of the whole full-screen layer.
        int l = Integer.MAX_VALUE, t = Integer.MAX_VALUE;
        int r = Integer.MIN_VALUE, b = Integer.MIN_VALUE;
        for (int i = 0; i < ghosts.size(); i++) {
            GhostView gv = ghosts.get(i);
            if (gv.winX < l) l = gv.winX;
            if (gv.winY < t) t = gv.winY;
            if (gv.winX + gv.winW > r) r = gv.winX + gv.winW;
            if (gv.winY + gv.winH > b) b = gv.winY + gv.winH;
        }
        if (l < r && t < b) invalidate(l, t, r, b);
        else invalidate();
        postDelayed(this, GhostView.ANIM_INTERVAL);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        for (int i = 0; i < ghosts.size(); i++) {
            GhostView gv = ghosts.get(i);
            canvas.save();
            canvas.translate(gv.winX, gv.winY);
            gv.onDraw(canvas);
            canvas.restore();
        }
    }
}

/** Single prediction ghost marker (zone + character/icon). */
final class GhostView extends View implements Runnable {
    interface Listener { void onGhostFinished(GhostView v); }
    static final long ANIM_INTERVAL = 33;

    private final OverlayMetrics m;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final PorterDuffColorFilter blackF = new PorterDuffColorFilter(0xE6000000, PorterDuff.Mode.SRC_IN);
    private final PorterDuffColorFilter evoF = new PorterDuffColorFilter(0xD09B5CFF, PorterDuff.Mode.SRC_IN);
    private final PorterDuffColorFilter heroF = new PorterDuffColorFilter(0xD0FFC233, PorterDuff.Mode.SRC_IN);
    private final RectF r = new RectF();
    private final RectF charRect = new RectF();
    private final Paint.FontMetrics fm = new Paint.FontMetrics();
    private final Path path = new Path();

    final String key;
    final int winX, winY, winW, winH;
    private final float sx, sy, radius;
    private final int cost, form;
    private final String costText, cardName;
    private final boolean isSpell, drewChar;
    private final Bitmap icon, charBmp;
    private final float charW, charH, charLeft, charTop;
    private final float iconLeft, iconTop, iconW, iconH;
    private final double remaining;
    private final long startUptime;
    private final Listener listener;
    private boolean active = true;

    GhostView(Context c, OverlayMetrics m, String key, TrackerEvent e, double remaining, Listener listener) {
        super(c);
        this.m = m; this.key = key; this.remaining = remaining; this.listener = listener;
        this.startUptime = SystemClock.uptimeMillis();
        form = e.form;
        isSpell = "Spell".equalsIgnoreCase(e.type);
        int cst = e.cost != null ? e.cost : -1;
        cost = cst;
        costText = cst >= 0 ? String.valueOf(cst) : "";
        String nm = e.name;
        if (nm == null || nm.isEmpty()) nm = CardsData.name(e.cardId);
        cardName = nm;
        radius = m.dp(ghostRadiusDp(e.type, cardName, e.cardId, cst));
        iconW = m.dp(OverlayMetrics.GHOST_ICON_W_DP);
        iconH = iconW * OverlayMetrics.CARD_ASPECT;
        Bitmap ic = CardIcons.getFormCard(c, e.cardId, form);
        Bitmap ch = isSpell ? null : CardIcons.getCharacter(c, e.cardId);
        if (ch != null && ch.getWidth() > 0 && ch.getHeight() > 0) {
            float maxDim = Math.max(m.dp(56f), Math.min(m.dp(132f), radius * 4.6f));
            float scale = maxDim / (float) Math.max(ch.getWidth(), ch.getHeight());
            charW = ch.getWidth() * scale; charH = ch.getHeight() * scale;
            charLeft = -charW / 2f;
            float bottom = radius * 0.55f;
            charTop = bottom - charH;
            drewChar = true;
        } else {
            charW = charH = 0; charLeft = charTop = 0; drewChar = false;
        }
        charBmp = drewChar ? ch : null;
        icon = ic;
        float sxS = m.worldX(e.x), syS = m.worldY(e.y);
        if (!drewChar) {
            iconLeft = -iconW / 2f;
            float tmpTop = radius + m.dp(4f);
            if (syS + tmpTop + iconH > m.screenH - m.dp(6f)) tmpTop = -radius - m.dp(4f) - iconH;
            iconTop = tmpTop;
        } else { iconLeft = iconTop = 0; }

        // compute the bounds around the spawn point
        float rr = radius * 1.15f + m.dp(4f);
        float minX = -rr, maxX = rr, minY = -rr, maxY = rr;
        if (form == 1 || form == 2 || form == 3) {
            float bw = m.dp(form == 1 ? 25f : 32f) / 2f + m.dp(4f);
            minX = Math.min(minX, -bw); maxX = Math.max(maxX, bw);
            minY = Math.min(minY, -radius - m.dp(22f));
            maxY = Math.max(maxY, -radius + m.dp(2f));
        }
        if (drewChar) {
            float pad = m.dp(8f);
            minX = Math.min(minX, charLeft - pad);
            maxX = Math.max(maxX, charLeft + charW + pad);
            minY = Math.min(minY, charTop - pad);
            maxY = Math.max(maxY, radius * 0.55f + radius * 0.82f + m.dp(12f));
        } else {
            float pad = m.dp(8f);
            minX = Math.min(minX, iconLeft - pad);
            maxX = Math.max(maxX, iconLeft + iconW + pad);
            minY = Math.min(minY, iconTop - pad);
            maxY = Math.max(maxY, iconTop + iconH + pad);
        }
        // Note style draws the card name clamped to the screen edges: include generous
        // label extents so dirty-rect invalidation never clips text.
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(m.sp(10.5f));
        String label = cardName != null && !cardName.isEmpty() ? cardName : "?";
        float nameW = paint.measureText(label) + m.dp(24f);
        minX = Math.min(minX, -nameW);
        maxX = Math.max(maxX, nameW);
        float labelH = m.dp(18f);
        minY = Math.min(minY, -radius - labelH - m.dp(10f));
        maxY = Math.max(maxY, radius + labelH + m.dp(10f));

        float gs = m.ghostScale;
        int pad = m.pad + (int) Math.ceil(m.dp(2f));
        int w = (int) Math.ceil((maxX - minX) * gs) + 2 * pad;
        int h = (int) Math.ceil((maxY - minY) * gs) + 2 * pad;
        w = Math.min(w, m.screenW); h = Math.min(h, m.screenH);
        int wx = (int) Math.floor(sxS + minX * gs) - pad;
        int wy = (int) Math.floor(syS + minY * gs) - pad;
        wx = Math.max(0, Math.min(m.screenW - w, wx));
        wy = Math.max(0, Math.min(m.screenH - h, wy));
        winX = wx; winY = wy; winW = w; winH = h;
        sx = sxS - winX; sy = syS - winY;
        shadowPaint.setColorFilter(blackF);
    }

    void start() { postDelayed(this, ANIM_INTERVAL); }
    void stop() { active = false; removeCallbacks(this); }

    @Override public void run() {
        if (!active) return;
        long now = SystemClock.uptimeMillis();
        double rem = remaining - (now - startUptime) / 1000.0;
        if (rem <= 0.0) {
            active = false;
            if (listener != null) listener.onGhostFinished(this);
            return;
        }
        invalidate();
        postDelayed(this, ANIM_INTERVAL);
    }

    private void drawCostBadge(Canvas canvas, float cx, float cy, int baseAlpha) {
        if (cost < 0) return;
        float cr = m.dp(8.2f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(baseAlpha, 168, 64, 255));
        canvas.drawCircle(cx, cy, cr, paint);
        paint.setColor(Color.argb(baseAlpha, 255, 255, 255));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(m.sp(10.0f));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.getFontMetrics(fm);
        canvas.drawText(costText, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
    }

    private void drawFormBadge(Canvas canvas, int baseAlpha) {
        if (form != 1 && form != 2 && form != 3) return;
        boolean evo = form == 1;
        String txt = evo ? "EVO" : "HERO";
        float bw = m.dp(evo ? 25f : 32f), bh = m.dp(13f);
        float cx = sx, cy = sy - radius - m.dp(14f);
        if (cy - bh / 2f < m.dp(3f)) cy = sy + radius + m.dp(14f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(evo ? Color.argb(baseAlpha, 155, 92, 255) : Color.argb(baseAlpha, 255, 170, 35));
        r.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f);
        canvas.drawRoundRect(r, m.dp(4), m.dp(4), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(m.dp(1.2f));
        paint.setColor(Color.argb(baseAlpha, 255, 255, 255));
        canvas.drawRoundRect(r, m.dp(4), m.dp(4), paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(baseAlpha, 255, 255, 255));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(m.sp(7.2f));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.getFontMetrics(fm);
        canvas.drawText(txt, cx, cy - (fm.ascent + fm.descent) / 2f, paint);
    }

    private int alphaFor(float fade) {
        return Math.max(0, Math.min(240, Math.round(240f * fade * m.ghostBright)));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!active) return;
        long now = SystemClock.uptimeMillis();
        double rem = remaining - (now - startUptime) / 1000.0;
        if (rem <= 0.0) return;
        double progress = Math.max(0.0, Math.min(1.0, rem / BattleTracker.GHOST_DURATION));
        float fade = (float) Math.min(1.0, rem / 0.16);
        drawGhost(canvas, (float) progress, alphaFor(fade));
    }

    /** Draws a static preview version of this ghost (used by the design editor). */
    void drawPreview(Canvas canvas, float progress) {
        drawGhost(canvas, progress, alphaFor(1f));
    }

    private void drawNameLabel(Canvas canvas, int baseAlpha) {
        String label = cardName != null && !cardName.isEmpty() ? cardName : "?";
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(m.sp(10.5f));
        paint.setTextAlign(Paint.Align.LEFT);
        float tw = paint.measureText(label);
        float labelH = m.dp(18f);
        float screenSx = winX + sx;
        float minCx = m.dp(8f) + tw / 2f + m.dp(6f);
        float maxCx = m.screenW - m.dp(8f) - tw / 2f - m.dp(6f);
        float cx = Math.max(minCx, Math.min(maxCx, screenSx)) - winX;
        float ly = sy + radius + m.dp(4f);
        if (winY + ly + labelH > m.screenH - m.dp(8f)) ly = sy - radius - m.dp(4f) - labelH;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (baseAlpha * 0.86f), 15, 20, 32));
        r.set(cx - tw / 2f - m.dp(6f), ly, cx + tw / 2f + m.dp(6f), ly + labelH);
        canvas.drawRoundRect(r, m.dp(4), m.dp(4), paint);
        paint.setColor(Color.argb(baseAlpha, 255, 245, 245));
        paint.getFontMetrics(fm);
        float baseline = ly + (labelH - fm.ascent - fm.descent) / 2f;
        canvas.drawText(label, cx - tw / 2f, baseline, paint);
    }

    private void drawGhost(Canvas canvas, float progress, int baseAlpha) {
        float gs = m.ghostScale;
        if (gs != 1f) {
            canvas.save();
            canvas.translate(sx, sy);
            canvas.scale(gs, gs);
            canvas.translate(-sx, -sy);
        }
        drawGhostInner(canvas, progress, baseAlpha);
        if (gs != 1f) canvas.restore();
    }

    private void drawGhostInner(Canvas canvas, float progress, int baseAlpha) {
        int style = m.ghostStyle;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (baseAlpha * 0.20), 255, 70, 95));
        canvas.drawCircle(sx, sy, radius * 1.12f, paint);
        paint.setColor(Color.argb((int) (baseAlpha * 0.30), 255, 91, 110));
        canvas.drawCircle(sx, sy, radius, paint);

        if (style == 0 && drewChar) {
            boolean evo = form == 1;
            boolean hero = form == 2 || form == 3;
            float halo = m.dp(evo || hero ? 3.2f : 2.4f);
            float cl = sx + charLeft, ct = sy + charTop;
            shadowPaint.setColorFilter(evo ? evoF : (hero ? heroF : blackF));
            charRect.set(cl, ct, cl + charW, ct + charH);
            shadowPaint.setAlpha(Math.max(0, Math.min(255, (int) (baseAlpha * (evo || hero ? 0.85f : 0.62f)))));
            r.set(charRect.left - halo, charRect.top - halo, charRect.right + halo, charRect.bottom + halo);
            canvas.drawBitmap(charBmp, null, r, shadowPaint);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.max(0, Math.min(255, (int) (baseAlpha * 0.88f))));
            canvas.drawBitmap(charBmp, null, charRect, paint);
            paint.setAlpha(255);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(m.dp(2.1f));
        paint.setColor(Color.argb(baseAlpha, 255, 120, 135));
        canvas.drawCircle(sx, sy, radius, paint);
        paint.setStrokeWidth(m.dp(2.9f));
        paint.setColor(Color.argb(baseAlpha, 255, 230, 235));
        r.set(sx - radius, sy - radius, sx + radius, sy + radius);
        canvas.drawArc(r, -90f, (float) (360.0 * progress), false, paint);
        paint.setStrokeWidth(m.dp(1.0f));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (baseAlpha * 0.75), 255, 235, 235));
        canvas.drawCircle(sx, sy, m.dp(2.4f), paint);

        if (style == 1) {
            drawNameLabel(canvas, baseAlpha);
            return;
        }
        if (style == 2) {
            return;
        }

        drawFormBadge(canvas, baseAlpha);

        if (drewChar) {
            drawCostBadge(canvas, sx + radius * 0.82f, sy + radius * 0.82f, baseAlpha);
            return;
        }

        float il = sx + iconLeft, it = sy + iconTop;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (baseAlpha * 0.82), 15, 20, 32));
        r.set(il - m.dp(3), it - m.dp(3), il + iconW + m.dp(3), it + iconH + m.dp(3));
        canvas.drawRoundRect(r, m.dp(5), m.dp(5), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(m.dp(2.4f));
        paint.setColor(Color.argb(baseAlpha, 255, 220, 120));
        canvas.drawRoundRect(r, m.dp(6), m.dp(6), paint);
        if (icon != null) {
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(baseAlpha);
            r.set(il, it, il + iconW, it + iconH);
            canvas.drawBitmap(icon, null, r, paint);
            paint.setAlpha(255);
        } else {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(baseAlpha, 43, 56, 84));
            r.set(il, it, il + iconW, it + iconH);
            canvas.drawRoundRect(r, m.dp(4), m.dp(4), paint);
        }
        drawCostBadge(canvas, il + iconW - m.dp(2f), it + iconH - m.dp(2f), baseAlpha);
    }

    static float ghostRadiusDp(String type, String name, int cardId, int cost) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if ("Spell".equalsIgnoreCase(type)) {
            if (n.contains("arrows")) return 26f;
            if (n.contains("rocket") || n.contains("lightning")) return 18f;
            if (n.contains("fireball") || n.contains("poison") || n.contains("earthquake")
                    || n.contains("freeze") || n.contains("rage") || n.contains("clone")
                    || n.contains("tornado")) return 22f;
            if (n.contains("zap") || n.contains("snowball")) return 15f;
            if (n.contains("log") || n.contains("barrel")) return 18f;
            if (n.contains("curse") || n.contains("void")) return 19f;
            return 20f;
        }
        if ("Building".equalsIgnoreCase(type)) {
            if (n.contains("cannon") || n.contains("tesla") || n.contains("mortar")
                    || n.contains("bomb tower") || n.contains("inferno") || n.contains("x-bow")
                    || n.contains("hut") || n.contains("furnace") || n.contains("collector")
                    || n.contains("tombstone") || n.contains("cage")) return 16f;
            return 18f;
        }
        if (n.contains("skeleton") || n.contains("goblin") || n.contains("bat")
                || n.contains("spear") || n.contains("princess") || n.contains("firecracker")
                || n.contains("spirit") || n.contains("soul") || n.contains("snow")
                || n.contains("wall breaker") || n.contains("bomber")) return 11.5f;
        if (n.contains("giant") || n.contains("golem") || n.contains("pekka")
                || n.contains("mega knight") || n.contains("lava hound")
                || n.contains("electro titan") || n.contains("royal recruit")
                || n.contains("goblin machine") || n.contains("mighty miner")
                || n.contains("golemite")) return 21.5f;
        if (n.contains("prince") || n.contains("knight") || n.contains("valkyrie")
                || n.contains("musketeer") || n.contains("witch") || n.contains("wizard")
                || n.contains("dragon") || n.contains("executioner") || n.contains("bowler")
                || n.contains("hunter") || n.contains("bandit") || n.contains("ghost")
                || n.contains("ram rider") || n.contains("skeleton king")
                || n.contains("golden knight") || n.contains("little prince")) return 16.5f;
        if (n.contains("archer") || n.contains("minion") || n.contains("guard")
                || n.contains("slinger") || n.contains("barbarian")) return 13f;
        if (cost >= 6) return 20f;
        if (cost >= 4) return 16f;
        if (cost <= 1) return 11f;
        if (cost == 2) return 12.5f;
        return 14f;
    }
}
