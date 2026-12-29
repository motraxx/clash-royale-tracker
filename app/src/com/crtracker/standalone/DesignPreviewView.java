package com.crtracker.standalone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Interactive design preview over a real battle screenshot. */
final class DesignPreviewView extends View {
    interface Listener {
        void onDeckClick();
        void onDeckMoved(float cx, float cy);
        void onDeckResize(float scale);
        void onElixirMoved(float cx, float cy);
        void onElixirResize(float scale);
        void onElixirClick();
        void onHpClick();
        void onGhostClick();
        void onGhostResize(float scale);
    }

    // Sample HP labels above characters from the screenshot (1080x2340 coordinates)
    private static final int[] SAMPLE_HP = {1316, 81, 81, 1840};
    private static final boolean[] SAMPLE_OWN = {false, false, false, true};
    private static final float[][] SAMPLE_POS = {
            {255f, 720f}, {235f, 870f}, {335f, 925f}, {355f, 1310f}
    };
    private static final int SAMPLE_GHOST_CARD_ID = 28000008; // Zap
    private static final int SAMPLE_GHOST_X = 13200;
    private static final int SAMPLE_GHOST_Y = 12500;

    private final OverlayMetrics m;
    private final Bitmap bg;
    private final TrackerState sample = sampleState();
    private final OppDeckView deck;
    private final GhostView sampleGhost;
    private final RectF[] hpRects = new RectF[4];
    private final float[] handleX = new float[12];
    private final float[] handleY = new float[12];
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bgRect = new RectF();
    private final Rect srcRect = new Rect();
    private Listener listener;

    private float dispScale = 1f, offX = 0f, offY = 0f;
    private float panelL, panelT, panelW, panelH;
    private float elixirL, elixirT, elixirW, elixirH;

    private int touchMode = 0; // 0 none, 1 deck drag/tap, 3 hp tap, 4 elixir drag/tap, 5 elixir resize, 6 deck resize, 7 ghost tap, 8 ghost resize
    private int activePointerId = -1;
    private float downFx, downFy, startCx, startCy;
    private float resizeCenterX, resizeCenterY, resizeStartScale, resizeStartDist;
    private boolean moved;

    DesignPreviewView(Context c, OverlayMetrics m, Bitmap bg) {
        super(c);
        this.m = m;
        this.bg = bg;
        for (int i = 0; i < hpRects.length; i++) hpRects[i] = new RectF();
        for (int i = 0; i < handleX.length; i++) { handleX[i] = -100000f; handleY[i] = -100000f; }
        deck = new OppDeckView(c, m);
        deck.setState(sample);
        TrackerEvent ge = new TrackerEvent();
        ge.side = "opp";
        ge.cardId = SAMPLE_GHOST_CARD_ID;
        ge.name = "Zap";
        ge.type = "Spell";
        ge.cost = 2;
        ge.form = 0;
        ge.x = SAMPLE_GHOST_X;
        ge.y = SAMPLE_GHOST_Y;
        sampleGhost = new GhostView(c, m, "preview-ghost", ge, BattleTracker.GHOST_DURATION, null);
    }

    void setListener(Listener l) {
        this.listener = l;
    }

    private static TrackerState sampleState() {
        TrackerState st = new TrackerState();
        st.active = true;
        st.oppElixir = 6.4;
        int[] cards = {
                26000003, 26000017, 26000021, 26000000,
                26000012, 26000015, 26000064, 28000000
        };
        for (int id : cards) {
            st.oppDeck.add(id);
            st.oppDeckForms.add(0);
        }
        for (int i = 4; i < 8; i++) st.oppQueue.add(cards[i]);
        return st;
    }

    private float toFullX(float x) { return (x - offX) / dispScale; }
    private float toFullY(float y) { return (y - offY) / dispScale; }

    private void updateTransform(int vw, int vh) {
        float fullW = Math.max(1, m.screenW), fullH = Math.max(1, m.screenH);
        dispScale = Math.min(vw / fullW, vh / fullH);
        offX = (vw - fullW * dispScale) / 2f;
        offY = (vh - fullH * dispScale) / 2f;
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) updateTransform(w, h);
    }

    private void cancelTouch() {
        touchMode = 0;
        moved = false;
        activePointerId = -1;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        if (w <= 0) w = getResources().getDisplayMetrics().widthPixels;
        int vw = Math.max(1, m.screenW);
        int vh = Math.max(1, m.screenH);
        int h = Math.round(w * vh / (float) vw);
        setMeasuredDimension(w, h);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0) return;
        canvas.drawColor(0xFF0B1020);
        float fullW = m.screenW, fullH = m.screenH;
        updateTransform(vw, vh);

        canvas.save();
        canvas.translate(offX, offY);
        canvas.scale(dispScale, dispScale);
        canvas.clipRect(0f, 0f, fullW, fullH);
        if (bg != null && bg.getWidth() > 0 && bg.getHeight() > 0) {
            float bgW = bg.getWidth(), bgH = bg.getHeight();
            float dstAspect = fullW / fullH;
            float srcAspect = bgW / bgH;
            if (dstAspect < srcAspect) {
                // Destination is narrower/taller: center-crop screenshot horizontally.
                int sw = Math.max(1, Math.round(bgH * dstAspect));
                int left = (bg.getWidth() - sw) / 2;
                srcRect.set(left, 0, left + sw, bg.getHeight());
            } else {
                // Destination is wider/shorter: center-crop screenshot vertically.
                int sh = Math.max(1, Math.round(bgW / dstAspect));
                int top = (bg.getHeight() - sh) / 2;
                srcRect.set(0, top, bg.getWidth(), top + sh);
            }
            bgRect.set(0f, 0f, fullW, fullH);
            canvas.drawBitmap(bg, srcRect, bgRect, null);
        } else {
            srcRect.set(0, 0, 1080, 2340);
        }

        // Hidden elements are not drawn and have no touch targets.
        for (int i = 0; i < handleX.length; i++) {
            handleX[i] = -100000f;
            handleY[i] = -100000f;
        }

        if (m.deckEnabled) {
            // opponent deck panel (cards, same renderer as the real overlay)
            deck.setState(sample);
            canvas.save();
            canvas.translate(m.deckWinX(), m.deckWinY());
            deck.onDraw(canvas);
            canvas.restore();
        }

        if (m.elixirEnabled) {
            // standalone elixir bar (same renderer as the real overlay)
            canvas.save();
            canvas.translate(m.elixirWinX(), m.elixirWinY());
            ElixirBarView.drawBar(canvas, m, m.pad, m.pad, "6.4", 0.64f, m.elixirBright);
            canvas.restore();
        }

        if (m.ghostEnabled && sampleGhost != null) {
            // sample card prediction (Zap) using the real prediction renderer
            canvas.save();
            canvas.translate(sampleGhost.winX, sampleGhost.winY);
            sampleGhost.drawPreview(canvas, 0.68f);
            canvas.restore();
        }

        if (m.hpEnabled) {
            // sample HP labels above characters
            float hs = m.hpScale;
            float w = m.dp(58f) * hs;
            float h = m.dp(22f) * hs;
            float lift = m.dp(52f) * hs;
            float bgW = (bg != null && bg.getWidth() > 0) ? bg.getWidth() : 1080f;
            float bgH = (bg != null && bg.getHeight() > 0) ? bg.getHeight() : 2340f;
            for (int i = 0; i < SAMPLE_POS.length; i++) {
                if (m.hpEnemyOnly && SAMPLE_OWN[i]) {
                    hpRects[i].setEmpty();
                    continue;
                }
                // Sample coordinates are in the 1080x2340 screenshot; map through the
                // center-crop transform into the aspect-matched virtual preview canvas.
                float bgX = SAMPLE_POS[i][0] * (bgW / 1080f);
                float bgY = SAMPLE_POS[i][1] * (bgH / 2340f);
                float sx = (bgX - srcRect.left) * fullW / Math.max(1, srcRect.width());
                float sy = (bgY - srcRect.top) * fullH / Math.max(1, srcRect.height());
                sx = Math.max(0f, Math.min(fullW, sx));
                sy = Math.max(0f, Math.min(fullH, sy));
                float lx = Math.max(0, Math.min(m.screenW - w, sx - w / 2f));
                float ly = Math.max(0, Math.min(m.screenH - h, sy - lift - h / 2f));
                hpRects[i].set(lx, ly, lx + w, ly + h);
                UnitHpOverlay.drawSampleLabel(canvas, m, sx, sy, SAMPLE_HP[i], SAMPLE_OWN[i]);
            }
        } else {
            for (RectF rect : hpRects) rect.setEmpty();
        }

        // corner handles for enabled elements
        if (m.ghostEnabled) {
            float gcx = m.worldX(SAMPLE_GHOST_X);
            float gcy = m.worldY(SAMPLE_GHOST_Y);
            float gb = m.dp(15f) * m.ghostScale * 1.35f + m.dp(4f);
            handleX[8] = gcx - gb; handleY[8] = gcy - gb;
            handleX[9] = gcx + gb; handleY[9] = gcy - gb;
            handleX[10] = gcx - gb; handleY[10] = gcy + gb;
            handleX[11] = gcx + gb; handleY[11] = gcy + gb;
        }
        if (m.elixirEnabled) {
            elixirL = m.elixirWinX() + m.pad;
            elixirT = m.elixirWinY() + m.pad;
            elixirW = m.elixirBarW();
            elixirH = m.elixirBarH();
            handleX[0] = elixirL; handleY[0] = elixirT;
            handleX[1] = elixirL + elixirW; handleY[1] = elixirT;
            handleX[2] = elixirL; handleY[2] = elixirT + elixirH;
            handleX[3] = elixirL + elixirW; handleY[3] = elixirT + elixirH;
        }
        if (m.deckEnabled) {
            panelL = m.deckWinX() + m.pad;
            panelT = m.deckWinY() + m.pad;
            panelW = m.deckPanelW();
            panelH = m.deckPanelH();
            handleX[4] = panelL; handleY[4] = panelT;
            handleX[5] = panelL + panelW; handleY[5] = panelT;
            handleX[6] = panelL; handleY[6] = panelT + panelH;
            handleX[7] = panelL + panelW; handleY[7] = panelT + panelH;
        }
        float hr = m.dp(5.2f);
        float hs2 = m.dp(1.4f);
        for (int i = 0; i < handleX.length; i++) {
            if (handleX[i] < -50000f) continue;
            handlePaint.setStyle(Paint.Style.FILL);
            handlePaint.setColor(0xF2FFFFFF);
            canvas.drawCircle(handleX[i], handleY[i], hr, handlePaint);
            handlePaint.setStyle(Paint.Style.STROKE);
            handlePaint.setStrokeWidth(hs2);
            handlePaint.setColor(i < 4 ? 0xFF7A3CFF : (i < 8 ? 0xFF2A6DB5 : 0xFFE86A3C));
            canvas.drawCircle(handleX[i], handleY[i], hr, handlePaint);
        }
        canvas.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            activePointerId = ev.getPointerId(0);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            // Multi-touch gesture: cancel the current drag instead of teleporting via another pointer.
            cancelTouch();
            return true;
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            if (ev.getPointerId(ev.getActionIndex()) == activePointerId) cancelTouch();
            return true;
        }
        int pointerIndex = ev.findPointerIndex(activePointerId);
        if (pointerIndex < 0) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) cancelTouch();
            return action == MotionEvent.ACTION_DOWN;
        }
        if (getWidth() > 0 && getHeight() > 0 && dispScale <= 0f) updateTransform(getWidth(), getHeight());
        if (dispScale <= 0f) return false;
        float fx = toFullX(ev.getX(pointerIndex)), fy = toFullY(ev.getY(pointerIndex));
        float dragThreshold = m.dp(10f);
        float resizeThreshold = m.dp(4f);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                float hitR = m.dp(12f);
                for (int i = 0; i < handleX.length; i++) {
                    if (handleX[i] > -50000f && Math.hypot(fx - handleX[i], fy - handleY[i]) <= hitR) {
                        boolean isElixir = i < 4;
                        boolean isDeck = i >= 4 && i < 8;
                        touchMode = isElixir ? 5 : (isDeck ? 6 : 8);
                        downFx = fx; downFy = fy;
                        resizeStartScale = isElixir ? m.elixirScale : (isDeck ? m.deckScale : m.ghostScale);
                        if (isElixir) {
                            resizeCenterX = m.elixirCx * m.screenW;
                            resizeCenterY = m.elixirCy * m.screenH;
                        } else if (isDeck) {
                            resizeCenterX = m.deckCx * m.screenW;
                            resizeCenterY = m.deckCy * m.screenH;
                        } else {
                            resizeCenterX = m.worldX(SAMPLE_GHOST_X);
                            resizeCenterY = m.worldY(SAMPLE_GHOST_Y);
                        }
                        resizeStartDist = Math.max(1f, (float) Math.hypot(fx - resizeCenterX, fy - resizeCenterY));
                        moved = false;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                }
                // Touch priority follows visual stacking: HP labels on top, then ghost, elixir, deck.
                for (int i = 0; i < hpRects.length; i++) {
                    if (m.hpEnabled && hpRects[i].contains(fx, fy)) {
                        touchMode = 3;
                        downFx = fx; downFy = fy;
                        moved = false;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                }
                if (m.ghostEnabled && sampleGhost != null) {
                    float gx = m.worldX(SAMPLE_GHOST_X), gy = m.worldY(SAMPLE_GHOST_Y);
                    float gs = m.ghostScale;
                    if (fx >= gx - m.dp(62f) * gs && fx <= gx + m.dp(62f) * gs
                            && fy >= gy - m.dp(42f) * gs && fy <= gy + m.dp(95f) * gs) {
                        touchMode = 7;
                        downFx = fx; downFy = fy;
                        moved = false;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                }
                if (m.elixirEnabled && fx >= elixirL && fx <= elixirL + elixirW && fy >= elixirT && fy <= elixirT + elixirH) {
                    touchMode = 4;
                    downFx = fx; downFy = fy;
                    startCx = m.elixirCx; startCy = m.elixirCy;
                    moved = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                if (m.deckEnabled && fx >= panelL && fx <= panelL + panelW && fy >= panelT && fy <= panelT + panelH) {
                    touchMode = 1;
                    downFx = fx; downFy = fy;
                    startCx = m.deckCx; startCy = m.deckCy;
                    moved = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                activePointerId = -1;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (touchMode == 1) {
                    float ddx = fx - downFx, ddy = fy - downFy;
                    if (!moved && Math.hypot(ddx, ddy) > dragThreshold) moved = true;
                    if (moved && listener != null) {
                        float ncx = OverlayMetrics.clamp(startCx + ddx / m.screenW, 0f, 1f);
                        float ncy = OverlayMetrics.clamp(startCy + ddy / m.screenH, 0f, 1f);
                        listener.onDeckMoved(ncx, ncy);
                    }
                    return true;
                }
                if (touchMode == 4) {
                    float ddx = fx - downFx, ddy = fy - downFy;
                    if (!moved && Math.hypot(ddx, ddy) > dragThreshold) moved = true;
                    if (moved && listener != null) {
                        float ncx = OverlayMetrics.clamp(startCx + ddx / m.screenW, 0f, 1f);
                        float ncy = OverlayMetrics.clamp(startCy + ddy / m.screenH, 0f, 1f);
                        listener.onElixirMoved(ncx, ncy);
                    }
                    return true;
                }
                if (touchMode == 5 || touchMode == 6 || touchMode == 8) {
                    if (!moved && Math.hypot(fx - downFx, fy - downFy) > resizeThreshold) moved = true;
                    if (moved && listener != null) {
                        float dist = (float) Math.hypot(fx - resizeCenterX, fy - resizeCenterY);
                        float ns = OverlayMetrics.clamp(resizeStartScale * (dist / resizeStartDist), 0.5f, 2.0f);
                        if (touchMode == 5) listener.onElixirResize(ns);
                        else if (touchMode == 6) listener.onDeckResize(ns);
                        else listener.onGhostResize(ns);
                    }
                    return true;
                }
                if (touchMode == 3) {
                    if (Math.hypot(fx - downFx, fy - downFy) > dragThreshold) moved = true;
                    return true;
                }
                if (touchMode == 7) {
                    // Prediction position is fixed to where the card was played; only tapping changes its style.
                    if (Math.hypot(fx - downFx, fy - downFy) > dragThreshold) moved = true;
                    return true;
                }
                return true;
            case MotionEvent.ACTION_UP:
                boolean handled = touchMode != 0;
                if (!moved) {
                    if (touchMode == 1 && listener != null) listener.onDeckClick();
                    else if (touchMode == 4 && listener != null) listener.onElixirClick();
                    else if (touchMode == 3 && listener != null) listener.onHpClick();
                    else if (touchMode == 7 && listener != null) listener.onGhostClick();
                }
                cancelTouch();
                return handled;
            case MotionEvent.ACTION_CANCEL:
                cancelTouch();
                return true;
        }
        return super.onTouchEvent(ev);
    }
}
