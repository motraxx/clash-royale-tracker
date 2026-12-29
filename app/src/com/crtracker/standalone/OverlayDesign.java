package com.crtracker.standalone;

import android.content.Context;
import android.content.SharedPreferences;

/** User overlay appearance settings (elixir, deck and HP labels). */
final class OverlayDesign {
    static final String PREFS = "cr_overlay_design";

    static final String K_ELIXIR_SCALE = "elixir_scale";
    static final String K_ELIXIR_BRIGHT = "elixir_bright";
    static final String K_DECK_SCALE = "deck_scale";
    static final String K_DECK_BRIGHT = "deck_bright";
    static final String K_DECK_VARIANT = "deck_variant";
    static final String K_DECK_POS = "deck_pos";
    static final String K_DECK_X = "deck_x";
    static final String K_DECK_Y = "deck_y";
    static final String K_ELIXIR_STYLE = "elixir_style";
    static final String K_ELIXIR_POS = "elixir_pos";
    static final String K_ELIXIR_X = "elixir_x";
    static final String K_ELIXIR_Y = "elixir_y";
    static final String K_HP_SCALE = "hp_scale";
    static final String K_HP_BRIGHT = "hp_bright";
    static final String K_HP_ENEMY_ONLY = "hp_enemy_only";
    static final String K_ELIXIR_ENABLED = "elixir_enabled";
    static final String K_DECK_ENABLED = "deck_enabled";
    static final String K_HP_ENABLED = "hp_enabled";
    static final String K_GHOST_ENABLED = "ghost_enabled";
    static final String K_GHOST_STYLE = "ghost_style";
    static final String K_GHOST_BRIGHT = "ghost_bright";
    static final String K_GHOST_SCALE = "ghost_scale";

    static final float DEF_ELIXIR_SCALE = 1.0f;
    static final float DEF_ELIXIR_BRIGHT = 1.0f;
    static final float DEF_DECK_SCALE = 1.0f;
    static final float DEF_DECK_BRIGHT = 1.0f;
    static final int DEF_DECK_VARIANT = 0;
    static final int DEF_DECK_POS = 0;
    static final float DEF_DECK_X = 0.50f;
    static final float DEF_DECK_Y = 0.22f;
    static final int DEF_ELIXIR_STYLE = 0;
    static final int DEF_ELIXIR_POS = 0;
    static final float DEF_ELIXIR_X = 0.50f;
    static final float DEF_ELIXIR_Y = 0.17f;
    static final float DEF_HP_SCALE = 1.0f;
    static final float DEF_HP_BRIGHT = 1.0f;
    static final boolean DEF_HP_ENEMY_ONLY = true;
    static final boolean DEF_ELIXIR_ENABLED = true;
    static final boolean DEF_DECK_ENABLED = true;
    static final boolean DEF_HP_ENABLED = true;
    static final boolean DEF_GHOST_ENABLED = true;
    static final int DEF_GHOST_STYLE = 0;
    static final float DEF_GHOST_BRIGHT = 1.0f;
    static final float DEF_GHOST_SCALE = 1.0f;

    private OverlayDesign() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static float getFloat(Context c, String k, float def) {
        try { return prefs(c).getFloat(k, def); } catch (Exception e) { return def; }
    }

    static int getInt(Context c, String k, int def) {
        try { return prefs(c).getInt(k, def); } catch (Exception e) { return def; }
    }

    static void setFloat(Context c, String k, float v) {
        prefs(c).edit().putFloat(k, v).apply();
    }

    static void setInt(Context c, String k, int v) {
        prefs(c).edit().putInt(k, v).apply();
    }

    static boolean getBool(Context c, String k, boolean def) {
        try { return prefs(c).getBoolean(k, def); } catch (Exception e) { return def; }
    }

    static void setBool(Context c, String k, boolean v) {
        prefs(c).edit().putBoolean(k, v).apply();
    }

    static void reset(Context c) {
        prefs(c).edit().clear().apply();
    }
}
