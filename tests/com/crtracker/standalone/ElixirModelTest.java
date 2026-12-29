package com.crtracker.standalone;

final class ElixirModelTest {
    private ElixirModelTest() {}

    static void run(TestSupport t) {
        ElixirModel m = new ElixirModel();
        t.near(6.0, m.value, 1e-12, "initial elixir");
        m.update(1.4);
        t.near(6.5, m.value, 1e-9, "normal regen 1.4s");
        m.spend(1.4, 4);
        t.near(2.5, m.value, 1e-9, "spend clamps");
        m.spend(1.4, 100);
        t.near(0.0, m.value, 1e-12, "spend floors at zero");

        // Maximum cap during long normal regen.
        ElixirModel cap = new ElixirModel();
        cap.update(117.0);
        t.near(10.0, cap.value, 1e-12, "reaches max during normal");

        // Normal -> double elixir boundary at 120s.
        ElixirModel b = new ElixirModel();
        b.value = 0.0; b.lastT = 119.0;
        b.update(121.0);
        t.near(1.0 / 2.8 + 1.0 / 1.4, b.value, 1e-9, "normal then double rate across 120s");

        // Double -> triple boundary at 180s.
        ElixirModel c = new ElixirModel();
        c.value = 0.0; c.lastT = 179.0;
        c.update(181.0);
        t.near(1.0 / 1.4 + 1.0 / 0.9333333333333333, c.value, 1e-9, "double then triple rate across 180s");

        // Backwards timestamp must not increase elixir; next forward step continues from rebased time.
        ElixirModel d = new ElixirModel();
        d.update(10.0);
        double v = d.value;
        d.update(5.0);
        t.near(v, d.value, 1e-12, "backwards update keeps value");
        d.update(6.0);
        t.near(v + 1.0 / 2.8, d.value, 1e-9, "clock moved back rebases lastT");

        // Reset.
        d.reset();
        t.near(6.0, d.value, 1e-12, "reset value");
        t.near(0.0, d.lastT, 1e-12, "reset lastT");
    }
}
