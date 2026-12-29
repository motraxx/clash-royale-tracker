package com.crtracker.standalone;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable content of one HP label (pure Java so it can be unit-tested on the host). */
final class HpLabel {
    final int x, y, w, h, cur;
    final boolean own;
    final String text;

    HpLabel(int x, int y, int w, int h, int cur, boolean own) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        this.cur = cur;
        this.own = own;
        this.text = String.valueOf(cur);
    }
}

/**
 * Owns the snapshot of HP labels currently shown by HpCanvasView.
 * update() copies the incoming list, so later in-place mutation of the source list
 * (as UnitHpOverlay does) cannot silently change what the view believes is drawn.
 */
final class HpLabelSnapshot {
    private List<HpLabel> shown = Collections.emptyList();

    List<HpLabel> items() {
        return shown;
    }

    /** Returns true when the visible content changed and the view must be invalidated. */
    boolean update(List<HpLabel> next) {
        if (next == null) next = Collections.emptyList();
        if (same(shown, next)) return false;
        shown = new ArrayList<>(next);
        return true;
    }

    void clear() {
        shown = Collections.emptyList();
    }

    private static boolean same(List<HpLabel> a, List<HpLabel> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            HpLabel x = a.get(i), y = b.get(i);
            if (x.x != y.x || x.y != y.y || x.w != y.w || x.h != y.h
                    || x.cur != y.cur || x.own != y.own) {
                return false;
            }
        }
        return true;
    }
}
