package com.crtracker.standalone;

final class ResolutionScaleTest {
    private ResolutionScaleTest() {}

    static void run(TestSupport t) {
        int[][] sizes = {
                {1080, 2340},
                {720, 1600},
                {1440, 3200},
                {1600, 2560},  // Pixel Tablet portrait
                {1200, 1920},  // Galaxy Tab A8 portrait
                {1812, 2176},  // foldable inner
                {2560, 1600},  // tablet landscape
                {2340, 1080},  // phone landscape
                {320, 480}     // tiny legacy device
        };
        float[] densities = {2.625f, 2.0f, 3.5f, 2.0f, 1.875f, 2.625f, 2.0f, 2.625f, 1.0f};
        for (int i = 0; i < sizes.length; i++) {
            int w = sizes[i][0], h = sizes[i][1];
            float d = densities[i];
            float vd = ResolutionScale.previewDensity(d, w);
            // Horizontal dp fraction is identical in preview and on the real screen.
            double realFrac = 130.0 * d / w;
            double previewFrac = 130.0 * vd / ResolutionScale.PREVIEW_WIDTH;
            t.near(realFrac, previewFrac, 1e-7, "preview width fraction " + w + "x" + h);

            // Vertical fraction matches when the preview height follows the real aspect ratio.
            int vh = ResolutionScale.previewHeight(w, h);
            double realVFrac = 24.0 * d / h;
            double previewVFrac = 24.0 * vd / vh;
            t.near(realVFrac, previewVFrac, 2e-4, "preview height fraction " + w + "x" + h);

            // Overlay text uses fixed dp density, not system fontScale.
            t.near(15.0 * d, ResolutionScale.overlayTextSize(15f, d), 1e-6, "text size density " + w + "x" + h);
        }

        // Fit/clamping invariants across phone/tablet sizes, scales and deck variants.
        float[] scales = {0.5f, 1.0f, 1.5f, 2.0f};
        for (int i = 0; i < sizes.length; i++) {
            int w = sizes[i][0], h = sizes[i][1];
            float d = densities[i];
            float padF = 4f * d;
            int pad = Math.max(2, Math.round(padF));
            float panelPad = 6f * d;
            for (float scale : scales) {
                float barPref = 130f * d * scale;
                float barW = ResolutionScale.fitElixirBarWidth(barPref, w, pad);
                t.check(barW > 0f, "elixir bar width positive " + w + "x" + h);
                t.check(Math.ceil(barW) + 2 * pad <= w, "elixir window fits " + w + "x" + h + " scale " + scale);
                for (int variant = 0; variant < 4; variant++) {
                    int cols = variant == 2 ? 8 : 4;
                    float gap = (variant == 2 ? 2.5f : 4f) * d;
                    float base = variant == 2 ? 44f : (variant == 3 ? 56f : 50f);
                    float pref = base * d * scale;
                    float icon = ResolutionScale.fitDeckIconWidth(pref, w, pad, panelPad, gap, cols);
                    t.check(icon > 0f, "deck icon positive " + w + "x" + h);
                    double total = cols * icon + (cols - 1) * gap + 2.0 * panelPad;
                    double windowW = Math.ceil(total) + 2.0 * pad;
                    t.check(windowW <= w + 1e-6,
                            "deck window fits " + w + "x" + h + " variant " + variant + " scale " + scale
                                    + " (" + windowW + " > " + w + ")");
                }
            }
        }

        t.near(2.625f, ResolutionScale.previewDensity(2.625f, 1080), 1e-7, "1080 target density unchanged");
        t.near(3.0f, ResolutionScale.previewDensity(3.0f, 0), 1e-7, "zero width fallback");
        t.near(3.0f, ResolutionScale.previewDensity(3.0f, -100), 1e-7, "negative width fallback");
        t.eq(1080, ResolutionScale.PREVIEW_WIDTH, "preview width");
        t.eq(2340, ResolutionScale.PREVIEW_HEIGHT, "preview height fallback");
        t.eq(1728, ResolutionScale.previewHeight(1600, 2560), "tablet preview height");
        t.eq(1440, ResolutionScale.previewHeight(1200, 1600), "tablet preview height 2");
        t.eq(1297, ResolutionScale.previewHeight(1812, 2176), "fold preview height");
        t.eq(498, ResolutionScale.previewHeight(2340, 1080), "landscape preview height");
        t.eq(2340, ResolutionScale.previewHeight(0, 0), "invalid fallback");
    }
}
