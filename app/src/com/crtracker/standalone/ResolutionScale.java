package com.crtracker.standalone;

/**
 * Resolution-independent scaling helpers for the design preview and overlay text.
 * Pure Java so behavior across phone/tablet sizes is covered by host tests.
 */
final class ResolutionScale {
    static final int PREVIEW_WIDTH = 1080;
    static final int PREVIEW_HEIGHT = 2340;

    private ResolutionScale() {}

    /** Density for the 1080-wide preview canvas that preserves width-proportional dp sizes. */
    static float previewDensity(float realDensity, int realScreenWidth) {
        if (realDensity <= 0f) realDensity = 1f;
        if (realScreenWidth <= 0) return realDensity;
        return realDensity * PREVIEW_WIDTH / (float) realScreenWidth;
    }

    /**
     * Preview canvas height matching the real display aspect ratio.
     * Keeps vertical dp geometry (pill height, HP lift, panel height) proportional too.
     */
    static int previewHeight(int realScreenWidth, int realScreenHeight) {
        if (realScreenWidth <= 0 || realScreenHeight <= 0) return PREVIEW_HEIGHT;
        long h = Math.round((double) PREVIEW_WIDTH * (double) realScreenHeight / (double) realScreenWidth);
        if (h < 1) h = 1;
        if (h > 8192) h = 8192;
        return (int) h;
    }

    /** Overlay text uses fixed dp sizing, independent of the system accessibility font scale. */
    static float overlayTextSize(float size, float density) {
        if (density <= 0f) density = 1f;
        return size * density;
    }

    /** Clamp elixir bar width so window width ceil(barW)+2*pad fits the screen. */
    static float fitElixirBarWidth(float preferred, int screenW, int pad) {
        float max = Math.max(1f, screenW - 2f * pad - 2f);
        return Math.min(preferred, max);
    }

    /** Clamp deck icon width so the complete deck window (panel + window padding) fits the screen. */
    static float fitDeckIconWidth(float preferred, int screenW, int pad,
                                  float panelPad, float gap, int cols) {
        if (cols < 1) cols = 1;
        float usable = screenW - 2f * pad - 2f * panelPad - (cols - 1) * gap - 2f;
        float maxW = Math.max(1f, usable / cols);
        return Math.min(preferred, maxW);
    }
}
