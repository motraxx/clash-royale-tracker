package com.crtracker.standalone;

import java.util.ArrayList;
import java.util.List;

final class HpLabelSnapshotTest {
    private HpLabelSnapshotTest() {}

    static void run(TestSupport t) {
        HpLabelSnapshot snap = new HpLabelSnapshot();
        t.eq(0, snap.items().size(), "starts empty");
        List<HpLabel> source = new ArrayList<>();
        source.add(new HpLabel(10, 20, 100, 40, 1234, true));
        t.check(snap.update(source), "first update invalidates");
        t.eq(1, snap.items().size(), "snapshot has one label");
        t.eq(1234, snap.items().get(0).cur, "snapshot label value");
        t.check("1234".equals(snap.items().get(0).text), "snapshot text cached");

        // Old aliasing bug: source mutated in place and shared reference changed view state
        // or compare itself equal and skipped invalidation. Snapshot must stay isolated.
        source.clear();
        source.add(new HpLabel(30, 40, 100, 40, 980, false));
        t.eq(1234, snap.items().get(0).cur, "snapshot isolated from source mutation");
        t.eq(10, snap.items().get(0).x, "snapshot x isolated");

        t.check(snap.update(source), "changed content invalidates");
        t.eq(980, snap.items().get(0).cur, "updated hp");
        t.check(!snap.items().get(0).own, "updated side");
        t.eq(30, snap.items().get(0).x, "updated x");

        List<HpLabel> same = new ArrayList<>();
        same.add(new HpLabel(30, 40, 100, 40, 980, false));
        t.check(!snap.update(same), "identical content does not invalidate");

        // Every field participates in change detection.
        same.set(0, new HpLabel(31, 40, 100, 40, 980, false));
        t.check(snap.update(same), "x change invalidates");
        same.set(0, new HpLabel(31, 41, 100, 40, 980, false));
        t.check(snap.update(same), "y change invalidates");
        same.set(0, new HpLabel(31, 41, 101, 40, 980, false));
        t.check(snap.update(same), "w change invalidates");
        same.set(0, new HpLabel(31, 41, 101, 41, 980, false));
        t.check(snap.update(same), "h change invalidates");
        same.set(0, new HpLabel(31, 41, 101, 41, 981, false));
        t.check(snap.update(same), "cur change invalidates");
        same.set(0, new HpLabel(31, 41, 101, 41, 981, true));
        t.check(snap.update(same), "own change invalidates");

        // Empty list clears the snapshot and invalidates once.
        t.check(snap.update(new ArrayList<>()), "empty change invalidates");
        t.eq(0, snap.items().size(), "snapshot empty after clear");
        t.check(!snap.update(null), "empty to null is not a visual change");
        t.check(!snap.update(new ArrayList<>()), "empty to empty is not a visual change");
    }
}
