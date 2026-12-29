package com.crtracker.standalone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/** Floating labels with current HP of all units on the arena (read from game memory). */
final class UnitHpOverlay {
    static final class UnitHp {
        long h, owner;
        int cur, max, x, y, team, level;
    }

    private static final int[][] TOWER_POS = {
            {3500, 6500}, {14500, 6500}, {9000, 3000},
            {3500, 25500}, {14500, 25500}, {9000, 29000}
    };

    private final Context ctx;
    private final OverlayMetrics m;
    private HpCanvasView view;
    private final List<HpLabel> items = new ArrayList<>();

    UnitHpOverlay(Context c, OverlayMetrics m) {
        this.ctx = c;
        this.m = m;
    }

    private static boolean isTowerAt(int x, int y, int max) {
        if (max < 2500) return false;
        for (int[] p : TOWER_POS) {
            if (Math.abs(x - p[0]) <= 300 && Math.abs(y - p[1]) <= 300) return true;
        }
        return false;
    }

    /** Adds the HP layer as a child of the service's single overlay window. */
    void attach(FrameLayout root) {
        if (view != null || root == null) return;
        HpCanvasView v = new HpCanvasView(ctx, m);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        root.addView(v, lp);
        view = v;
    }

    void requestRedraw() {
        if (view != null) view.invalidate();
    }

    void update(List<UnitHp> units, boolean flip180) {
        if (!m.hpEnabled) {
            items.clear();
            if (view != null) view.setItems(items);
            return;
        }
        ArrayList<HpLabel> ownItems = new ArrayList<>();
        ArrayList<HpLabel> oppItems = new ArrayList<>();
        // Memory positions use the canonical world frame. When the camera is rotated 180°
        // (in network commands rawY of our unit < 16000), they must be rotated the same way
        // and teams are stored in canonical order too (0 = player with rotated camera, 1 = opponent).
        int localTeam = flip180 ? 0 : 1;
        int w = Math.round(m.dp(58f) * m.hpScale);
        int h = Math.round(m.dp(22f) * m.hpScale);
        float lift = m.dp(52f) * m.hpScale;
        for (UnitHp u : units) {
            if (u == null || u.cur <= 0 || u.max <= 0) continue;
            int ux = u.x, uy = u.y;
            if (flip180) {
                ux = 18000 - ux;
                uy = 32000 - uy;
                if (ux < 0) ux = 0;
                if (ux > 18000) ux = 18000;
                if (uy < 0) uy = 0;
                if (uy > 32000) uy = 32000;
            }
            if (isTowerAt(ux, uy, u.max)) continue;
            boolean own = (u.team == localTeam);
            float sx = m.worldX(ux);
            float sy = m.worldY(uy) - lift;
            int lx = Math.max(0, Math.min(m.screenW - w, Math.round(sx) - w / 2));
            int ly = Math.max(0, Math.min(m.screenH - h, Math.round(sy) - h / 2));
            HpLabel it = new HpLabel(lx, ly, w, h, u.cur, own);
            if (own) ownItems.add(it);
            else oppItems.add(it);
        }
        // Friendly blue labels are drawn first, enemy red labels on top.
        // Optional filter hides all friendly HP labels ("Opponent HP only").
        // Colliding labels are moved to the nearest free slot (never dropped) so clustered
        // units (e.g. Skeleton Army) stay readable and every unit keeps its HP label.
        items.clear();
        items.addAll(HpLabelLayout.layout(ownItems, oppItems, !m.hpEnemyOnly,
                m.screenW, m.screenH));
        if (view != null) view.setItems(items);
    }

    void clear() {
        items.clear();
        if (view != null) view.setItems(items);
    }

    void destroy() {
        items.clear();
        view = null;
    }

    static int mulHpAlpha(int color, float br) {
        if (br < 0f) br = 0f;
        if (br > 1f) br = 1f;
        int a = Math.round(((color >>> 24) & 0xFF) * br);
        if (a < 0) a = 0;
        if (a > 255) a = 255;
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /** Draws a single HP label onto the given canvas (also used by the design preview). */
    static void drawLabelBox(Canvas canvas, OverlayMetrics m, Paint paint, RectF r,
                             float x, float y, float w, float h, int cur, boolean own) {
        drawLabelBox(canvas, m, paint, r, x, y, w, h, String.valueOf(cur), own,
                new Paint.FontMetrics());
    }

    static void drawLabelBox(Canvas canvas, OverlayMetrics m, Paint paint, RectF r,
                             float x, float y, float w, float h, String text, boolean own,
                             Paint.FontMetrics fm) {
        float sc = m.hpScale;
        float br = m.hpBright;
        float pad = m.dp(1.5f) * sc;
        float radius = m.dp(6f) * sc;
        float stroke = m.dp(1.5f) * sc;
        r.set(x + pad, y + pad, x + w - pad, y + h - pad);
        int col = own ? 0xFF66CCFF : 0xFFFF6B7A;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(mulHpAlpha(0xCC101624, br));
        canvas.drawRoundRect(r, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(mulHpAlpha(col, br));
        canvas.drawRoundRect(r, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(mulHpAlpha(col, br));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextAlign(Paint.Align.CENTER);
        float base = text.length() <= 3 ? 11.0f : (text.length() == 4 ? 10.0f : 8.5f);
        paint.setTextSize(m.sp(base * sc));
        paint.getFontMetrics(fm);
        canvas.drawText(text, x + w / 2f,
                y + h / 2f - (fm.ascent + fm.descent) / 2f, paint);
    }

    /** Draws a sample HP label for the design preview (coordinates are full-screen pixels). */
    static void drawSampleLabel(Canvas canvas, OverlayMetrics m, float sx, float sy, int cur, boolean own) {
        float w = m.dp(58f) * m.hpScale;
        float h = m.dp(22f) * m.hpScale;
        float lift = m.dp(52f) * m.hpScale;
        float x = Math.max(0, Math.min(m.screenW - w, sx - w / 2f));
        float y = Math.max(0, Math.min(m.screenH - h, sy - lift - h / 2f));
        drawLabelBox(canvas, m, new Paint(Paint.ANTI_ALIAS_FLAG), new RectF(), x, y, w, h, cur, own);
    }

    static final class HpCanvasView extends View {
        private final OverlayMetrics m;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Paint.FontMetrics fm = new Paint.FontMetrics();
        private final HpLabelSnapshot snapshot = new HpLabelSnapshot();

        HpCanvasView(Context c, OverlayMetrics m) {
            super(c);
            this.m = m;
        }

        void setItems(List<HpLabel> list) {
            // HpLabelSnapshot keeps its own copy and reports only real changes.
            if (snapshot.update(list)) invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            List<HpLabel> shown = snapshot.items();
            for (int i = 0; i < shown.size(); i++) {
                HpLabel it = shown.get(i);
                drawLabelBox(canvas, m, paint, r, it.x, it.y, it.w, it.h, it.text, it.own, fm);
            }
        }
    }
}
