package com.crtracker.standalone;

import java.util.ArrayList;
import java.util.List;

final class HpLabelLayoutTest {
    private HpLabelLayoutTest() {}

    private static boolean overlaps(HpLabel a, HpLabel b) {
        return a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
    }

    private static void checkNoOverlaps(TestSupport t, List<HpLabel> labels, String msg) {
        for (int i = 0; i < labels.size(); i++) {
            for (int j = i + 1; j < labels.size(); j++) {
                t.check(!overlaps(labels.get(i), labels.get(j)), msg + " overlap " + i + "/" + j);
            }
        }
    }

    private static void checkInBounds(TestSupport t, List<HpLabel> labels, int w, int h, String msg) {
        for (HpLabel l : labels) {
            t.check(l.x >= 0 && l.y >= 0 && l.x + l.w <= w && l.y + l.h <= h,
                    msg + " in bounds: (" + l.x + "," + l.y + ") " + l.w + "x" + l.h);
        }
    }

    static void run(TestSupport t) {
        // Enemy keeps its original slot; overlapping own label is moved, not removed.
        List<HpLabel> own = new ArrayList<>();
        List<HpLabel> enemy = new ArrayList<>();
        own.add(new HpLabel(100, 100, 120, 45, 130, true));
        enemy.add(new HpLabel(105, 102, 120, 45, 486, false));
        List<HpLabel> out = HpLabelLayout.layout(own, enemy, true, 1080, 2340);
        t.eq(2, out.size(), "both overlapping labels are kept");
        checkNoOverlaps(t, out, "enemy/own overlap");
        HpLabel keptEnemy = out.get(1);
        t.check(!keptEnemy.own && keptEnemy.cur == 486, "enemy label kept with priority");
        t.eq(105, keptEnemy.x, "enemy keeps original x");
        t.eq(102, keptEnemy.y, "enemy keeps original y");
        t.check(out.get(0).own, "own label moved to separate slot");

        // Non-overlapping labels stay exactly where they were.
        own.clear(); enemy.clear();
        own.add(new HpLabel(100, 100, 120, 45, 130, true));
        enemy.add(new HpLabel(400, 100, 120, 45, 486, false));
        out = HpLabelLayout.layout(own, enemy, true, 1080, 2340);
        t.eq(2, out.size(), "non-overlapping labels both kept");
        t.check(out.get(0).own && !out.get(1).own, "own drawn first then enemy");
        t.eq(100, out.get(0).x, "own unchanged x");
        t.eq(400, out.get(1).x, "enemy unchanged x");

        // Dense Skeleton Army cluster: every single label survives and none overlap.
        own.clear(); enemy.clear();
        for (int i = 0; i < 15; i++) {
            int x = 100 + (i % 5) * 30;
            int y = 300 + (i / 5) * 25;
            own.add(new HpLabel(x, y, 120, 45, 130 + i, true));
        }
        out = HpLabelLayout.layout(own, enemy, true, 1080, 2340);
        t.eq(15, out.size(), "all 15 clustered labels kept (none disappears)");
        checkNoOverlaps(t, out, "dense cluster");
        checkInBounds(t, out, 1080, 2340, "dense cluster");
        java.util.Set<Integer> values = new java.util.HashSet<>();
        for (HpLabel l : out) values.add(l.cur);
        t.eq(15, values.size(), "all distinct HP values preserved");

        // Two clusters keep all four labels without overlaps.
        own.clear();
        own.add(new HpLabel(50, 50, 120, 45, 100, true));
        own.add(new HpLabel(70, 55, 120, 45, 101, true));
        own.add(new HpLabel(600, 50, 120, 45, 200, true));
        own.add(new HpLabel(620, 55, 120, 45, 201, true));
        out = HpLabelLayout.layout(own, enemy, true, 1080, 2340);
        t.eq(4, out.size(), "all four labels from two clusters kept");
        checkNoOverlaps(t, out, "two clusters");

        // Labels near screen edges remain inside the screen after displacement.
        own.clear();
        for (int i = 0; i < 5; i++) own.add(new HpLabel(0, 0, 120, 45, 500 + i, true));
        out = HpLabelLayout.layout(own, enemy, true, 1080, 2340);
        t.eq(5, out.size(), "edge cluster keeps all labels");
        checkNoOverlaps(t, out, "edge cluster");
        checkInBounds(t, out, 1080, 2340, "edge cluster");

        // Extremely crowded tiny screen still keeps every label (never hides any).
        own.clear();
        for (int i = 0; i < 8; i++) own.add(new HpLabel(0, 0, 120, 45, 600 + i, true));
        out = HpLabelLayout.layout(own, enemy, true, 60, 40);
        t.eq(8, out.size(), "crowded tiny screen never drops labels");

        // "Opponent HP only" intentionally filters friendly labels.
        own.clear(); enemy.clear();
        own.add(new HpLabel(50, 50, 120, 45, 150, true));
        enemy.add(new HpLabel(400, 50, 120, 45, 486, false));
        List<HpLabel> both = HpLabelLayout.layout(own, enemy, true, 1080, 2340);
        List<HpLabel> enemyOnly = HpLabelLayout.layout(own, enemy, false, 1080, 2340);
        t.eq(2, both.size(), "including own keeps both labels");
        t.eq(1, enemyOnly.size(), "opponent-only drops friendly label");
        t.check(!enemyOnly.get(0).own && enemyOnly.get(0).cur == 486, "opponent label kept");

        // Null/empty safety.
        t.eq(0, HpLabelLayout.layout(null, null, true, 1080, 2340).size(), "null safe");
        t.eq(0, HpLabelLayout.layout(new ArrayList<>(), new ArrayList<>(), true, 1080, 2340).size(),
                "empty safe");
    }
}
