package com.crtracker.standalone;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Collision-avoiding HP label placement (pure Java, host-testable).
 * Every requested label is kept: boxes that would overlap an already placed box are moved
 * to the nearest free grid slot instead of being dropped. Enemy labels get placement
 * priority over friendly labels. Labels still stay inside the screen bounds.
 */
final class HpLabelLayout {
    static final int GAP = 2;
    private static final int SEARCH_RINGS = 8;

    private HpLabelLayout() {}

    static List<HpLabel> layout(List<HpLabel> own, List<HpLabel> enemy,
                                boolean includeOwn, int screenW, int screenH) {
        List<HpLabel> placed = new ArrayList<>();
        List<HpLabel> keptEnemy = new ArrayList<>();
        for (HpLabel l : sorted(enemy)) {
            if (l == null) continue;
            HpLabel p = placeOne(l, placed, screenW, screenH);
            placed.add(p);
            keptEnemy.add(p);
        }
        List<HpLabel> keptOwn = new ArrayList<>();
        if (includeOwn) {
            for (HpLabel l : sorted(own)) {
                if (l == null) continue;
                HpLabel p = placeOne(l, placed, screenW, screenH);
                placed.add(p);
                keptOwn.add(p);
            }
        }
        // Draw friendly first, enemy on top (same visual ordering as before).
        List<HpLabel> out = new ArrayList<>(keptOwn.size() + keptEnemy.size());
        out.addAll(keptOwn);
        out.addAll(keptEnemy);
        return out;
    }

    private static List<HpLabel> sorted(List<HpLabel> list) {
        List<HpLabel> copy = new ArrayList<>();
        if (list != null) for (HpLabel l : list) if (l != null) copy.add(l);
        copy.sort(Comparator.comparingInt((HpLabel l) -> l.y)
                .thenComparingInt(l -> l.x)
                .thenComparingInt(l -> l.cur));
        return copy;
    }

    private static HpLabel placeOne(HpLabel original, List<HpLabel> placed, int screenW, int screenH) {
        if (!overlapsAny(original, placed)) return original;
        int stepX = original.w + GAP;
        int stepY = original.h + GAP;
        boolean bounded = screenW > 0 && screenH > 0;
        int maxX = bounded ? Math.max(0, screenW - original.w) : Integer.MAX_VALUE;
        int maxY = bounded ? Math.max(0, screenH - original.h) : Integer.MAX_VALUE;
        int baseX = clamp(original.x, 0, maxX);
        int baseY = clamp(original.y, 0, maxY);
        HpLabel best = null;
        long bestDist = Long.MAX_VALUE;
        for (int ring = 1; ring <= SEARCH_RINGS && best == null; ring++) {
            for (int dy = -ring; dy <= ring; dy++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != ring) continue;
                    int x = baseX + dx * stepX;
                    int y = baseY + dy * stepY;
                    if (bounded && (x < 0 || y < 0 || x > maxX || y > maxY)) continue;
                    long dist = (long) dx * dx * stepX * stepX + (long) dy * dy * stepY * stepY;
                    if (dist >= bestDist) continue;
                    HpLabel cand = new HpLabel(x, y, original.w, original.h, original.cur, original.own);
                    if (overlapsAny(cand, placed)) continue;
                    best = cand;
                    bestDist = dist;
                }
            }
        }
        // Extremely crowded screen: keep the label at its original slot rather than hide it.
        return best != null ? best : original;
    }

    private static int clamp(int v, int lo, int hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static boolean overlapsAny(HpLabel a, List<HpLabel> placed) {
        int al = a.x - GAP, at = a.y - GAP, ar = a.x + a.w + GAP, ab = a.y + a.h + GAP;
        for (int i = 0; i < placed.size(); i++) {
            HpLabel b = placed.get(i);
            if (al < b.x + b.w && ar > b.x && at < b.y + b.h && ab > b.y) return true;
        }
        return false;
    }
}
