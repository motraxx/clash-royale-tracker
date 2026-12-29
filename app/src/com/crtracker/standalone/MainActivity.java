package com.crtracker.standalone;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;

public class MainActivity extends Activity implements Runnable, DesignPreviewView.Listener {
    private TextView statusView;
    private TextView detailView;
    private Button toggleButton;
    private boolean overlayPromptShown = false;
    private boolean overlayGrantInProgress = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable designApply = () -> {
        designDirty = false;
        updatePreview();
        notifyServiceReload();
    };

    private OverlayMetrics previewMetrics;
    private DesignPreviewView previewView;
    private Bitmap previewBg;
    private boolean bindingDesign = false;
    private boolean designDirty = false;
    private Button variantButton;
    private Button posButton;
    private Button elixirPosButton;
    private Button elixirStyleButton;
    private Button ghostStyleButton;
    private String[] variantItems;
    private String[] posItems;
    private String[] elixirPosItems;
    private String[] elixirStyleItems;
    private String[] ghostStyleItems;
    private SliderHandle hElixirScale, hElixirBright, hElixirX, hElixirY;
    private SliderHandle hGhostScale, hGhostBright;
    private SliderHandle hDeckScale, hDeckBright, hHpScale, hHpBright, hPosX, hPosY;

    private interface OnValue { void on(float v); }
    private interface OnIndex { void on(int i); }
    private interface IntGetter { int get(); }

    private static final class SliderHandle {
        SeekBar bar;
        TextView value;
    }

    private static final class SeekListener implements SeekBar.OnSeekBarChangeListener {
        private final MainActivity act;
        private final TextView valueView;
        private final float min, max;
        private final OnValue onChange;
        SeekListener(MainActivity act, TextView valueView, float min, float max, OnValue onChange) {
            this.act = act;
            this.valueView = valueView;
            this.min = min;
            this.max = max;
            this.onChange = onChange;
        }
        @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            if (!fromUser) return;
            float v = min + (max - min) * progress / 1000f;
            valueView.setText(Math.round(v) + " %");
            if (!act.bindingDesign) onChange.on(v);
        }
        @Override public void onStartTrackingTouch(SeekBar seekBar) {}
        @Override public void onStopTrackingTouch(SeekBar seekBar) {}
    }

    @Override
    public void run() {
        refresh();
        handler.postDelayed(this, 300);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) requestOverlayPermission();
    }

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLineSpacing(dp(2), 1f);
        return tv;
    }

    private void scheduleDesignApply() {
        designDirty = true;
        handler.removeCallbacks(designApply);
        handler.postDelayed(designApply, 90);
    }

    private void notifyServiceReload() {
        if (!TrackerService.serviceRunning) return;
        try {
            Intent i = new Intent(this, TrackerService.class);
            i.setAction(TrackerService.ACTION_RELOAD);
            startService(i);
        } catch (Exception ignored) {}
    }

    private void updatePreview() {
        if (previewMetrics == null || previewView == null) return;
        previewMetrics.loadDesign(this);
        previewView.invalidate();
    }

    private SliderHandle syncSlider(SliderHandle h, float value, float min, float max) {
        if (h == null) return null;
        int prog = Math.round((value - min) / (max - min) * 1000f);
        if (prog < 0) prog = 0;
        if (prog > 1000) prog = 1000;
        h.bar.setProgress(prog);
        h.value.setText(Math.round(value) + " %");
        return h;
    }

    private SliderHandle addSlider(LinearLayout parent, String label, float min, float max, float current,
                                   OnValue onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(14);
        TextView name = makeText(label, 15, 0xFFE8EDF7, true);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView valueView = makeText(Math.round(current) + " %", 15, 0xFFFFD166, true);
        row.addView(valueView);
        parent.addView(row, rowLp);

        SeekBar sb = new SeekBar(this);
        sb.setMax(1000);
        int prog = Math.round((current - min) / (max - min) * 1000f);
        if (prog < 0) prog = 0;
        if (prog > 1000) prog = 1000;
        sb.setProgress(prog);
        sb.setOnSeekBarChangeListener(new SeekListener(this, valueView, min, max, onChange));
        parent.addView(sb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
        SliderHandle h = new SliderHandle();
        h.bar = sb;
        h.value = valueView;
        return h;
    }

    private Button addCycleButton(LinearLayout parent, String label, String[] items, IntGetter current,
                                  OnIndex onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(14);
        TextView name = makeText(label, 15, 0xFFE8EDF7, true);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Button btn = new Button(this);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTextColor(0xFFFFFFFF);
        btn.setBackgroundColor(0xFF2A3A57);
        int init = current.get();
        if (init < 0 || init >= items.length) init = 0;
        btn.setText(items[init] + "  \u25B8");
        row.addView(btn, new LinearLayout.LayoutParams(0, dp(54), 2.2f));
        parent.addView(row, rowLp);
        btn.setOnClickListener(v -> {
            if (bindingDesign) return;
            int c = current.get();
            if (c < 0 || c >= items.length) c = 0;
            int next = (c + 1) % items.length;
            btn.setText(items[next] + "  \u25B8");
            onChange.on(next);
        });
        return btn;
    }

    private Switch addToggle(LinearLayout parent, String label, String key, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(10);
        TextView name = makeText(label, 15, 0xFFE8EDF7, true);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Switch sw = new Switch(this);
        sw.setChecked(OverlayDesign.getBool(this, key, def));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (bindingDesign) return;
            OverlayDesign.setBool(this, key, isChecked);
            scheduleDesignApply();
        });
        row.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(46)));
        parent.addView(row, rowLp);
        return sw;
    }

    private float nextPreset(float[] presets, float current) {
        for (float p : presets) if (p > current + 0.02f) return p;
        return presets[0];
    }

    private void updateVariantLabel() {
        if (variantButton == null || variantItems == null) return;
        int v = OverlayDesign.getInt(this, OverlayDesign.K_DECK_VARIANT, 0);
        if (v < 0 || v >= variantItems.length) v = 0;
        variantButton.setText(variantItems[v] + "  \u25B8");
    }

    private void updatePositionLabel() {
        if (posButton == null || posItems == null) return;
        int p = OverlayDesign.getInt(this, OverlayDesign.K_DECK_POS, 0);
        if (p < 0 || p >= posItems.length) p = 0;
        posButton.setText(posItems[p] + "  \u25B8");
    }

    private void updateElixirPositionLabel() {
        if (elixirPosButton == null || elixirPosItems == null) return;
        int p = OverlayDesign.getInt(this, OverlayDesign.K_ELIXIR_POS, 0);
        if (p < 0 || p >= elixirPosItems.length) p = 0;
        elixirPosButton.setText(elixirPosItems[p] + "  \u25B8");
    }

    private void updateElixirStyleLabel() {
        if (elixirStyleButton == null || elixirStyleItems == null) return;
        int st = OverlayDesign.getInt(this, OverlayDesign.K_ELIXIR_STYLE, 0);
        if (st < 0 || st >= elixirStyleItems.length) st = 0;
        elixirStyleButton.setText(elixirStyleItems[st] + "  \u25B8");
    }

    private void updateGhostStyleLabel() {
        if (ghostStyleButton == null || ghostStyleItems == null) return;
        int st = OverlayDesign.getInt(this, OverlayDesign.K_GHOST_STYLE, 0);
        if (st < 0 || st >= ghostStyleItems.length) st = 0;
        ghostStyleButton.setText(ghostStyleItems[st] + "  \u25B8");
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0F1420);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(28), 0, dp(24));

        TextView title = makeText("CR Tracker", 34, 0xFFE8EDF7, true);
        title.setPadding(dp(14), 0, dp(14), 0);
        root.addView(title);

        TextView subtitle = makeText("Standalone Clash Royale tracker - runs only on your phone, no PC.", 16, 0xFF8F9DB8, false);
        subtitle.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(4);
        root.addView(subtitle, subLp);

        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackgroundColor(0xFF182033);
        statusCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(18);
        root.addView(statusCard, cardLp);

        TextView statusLabel = makeText("STATUS", 13, 0xFF8F9DB8, true);
        statusCard.addView(statusLabel);

        statusView = makeText("Stopped", 26, 0xFFFF5B6E, true);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(4);
        statusCard.addView(statusView, statusLp);

        detailView = makeText("Press START TRACKER.", 15, 0xFF8F9DB8, false);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = dp(6);
        statusCard.addView(detailView, detailLp);

        toggleButton = new Button(this);
        toggleButton.setText("START TRACKER");
        toggleButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        toggleButton.setTypeface(Typeface.DEFAULT_BOLD);
        toggleButton.setTextColor(0xFFFFFFFF);
        toggleButton.setAllCaps(false);
        toggleButton.setBackgroundColor(0xFF1D9B5A);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
        btnLp.topMargin = dp(16);
        root.addView(toggleButton, btnLp);
        toggleButton.setOnClickListener(v -> onToggle());

        // ---------------- OVERLAY DESIGN ----------------
        LinearLayout designCard = new LinearLayout(this);
        designCard.setOrientation(LinearLayout.VERTICAL);
        designCard.setBackgroundColor(0xFF182033);
        designCard.setPadding(0, dp(16), 0, dp(18));
        LinearLayout.LayoutParams designLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        designLp.topMargin = dp(18);
        root.addView(designCard, designLp);

        LinearLayout designTop = new LinearLayout(this);
        designTop.setOrientation(LinearLayout.VERTICAL);
        designTop.setPadding(dp(14), 0, dp(14), 0);
        designCard.addView(designTop);

        designTop.addView(makeText("OVERLAY DESIGN", 17, 0xFFFFD166, true));
        TextView designHint = makeText(
                "Customize visibility, size and brightness of elixir, deck and HP labels, card variant and panel position. "
                + "Preview updates live on your battle screenshot.",
                14, 0xFF8F9DB8, false);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(6);
        designTop.addView(designHint, hintLp);

        TextView prevLabel = makeText("LIVE PREVIEW", 13, 0xFF8F9DB8, true);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prevLp.topMargin = dp(14);
        designTop.addView(prevLabel, prevLp);

        previewMetrics = OverlayMetrics.forPreview(this);
        try (InputStream in = getAssets().open("preview_battle.jpg")) {
            previewBg = BitmapFactory.decodeStream(in);
        } catch (Exception ignored) {
            previewBg = null;
        }
        previewView = new DesignPreviewView(this, previewMetrics, previewBg);
        previewView.setListener(this);
        LinearLayout.LayoutParams prevViewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prevViewLp.topMargin = dp(6);
        designCard.addView(previewView, prevViewLp);
        LinearLayout designBody = new LinearLayout(this);
        designBody.setOrientation(LinearLayout.VERTICAL);
        designBody.setPadding(dp(14), 0, dp(14), 0);
        designCard.addView(designBody);
        TextView previewTip = makeText(
                "Tap ELIXIR / prediction = style  \u2022  Drag corner dots = resize  \u2022  Drag ELIXIR / cards = move  \u2022  Tap cards = variant  \u2022  Tap HP = size",
                13, 0xFF8F9DB8, false);
        LinearLayout.LayoutParams tipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipLp.topMargin = dp(10);
        designBody.addView(previewTip, tipLp);

        LinearLayout.LayoutParams visLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        visLp.topMargin = dp(20);
        designBody.addView(makeText("VISIBLE ELEMENTS", 14, 0xFFB9D4FF, true), visLp);
        TextView visHint = makeText(
                "Turn individual overlay elements on or off. Hidden elements also disappear from the preview.",
                13, 0xFF8F9DB8, false);
        LinearLayout.LayoutParams visHintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        visHintLp.topMargin = dp(2);
        designBody.addView(visHint, visHintLp);
        addToggle(designBody, "Elixir bar", OverlayDesign.K_ELIXIR_ENABLED,
                OverlayDesign.DEF_ELIXIR_ENABLED);
        addToggle(designBody, "Opponent deck", OverlayDesign.K_DECK_ENABLED,
                OverlayDesign.DEF_DECK_ENABLED);
        addToggle(designBody, "HP labels", OverlayDesign.K_HP_ENABLED,
                OverlayDesign.DEF_HP_ENABLED);
        addToggle(designBody, "Opponent HP only", OverlayDesign.K_HP_ENEMY_ONLY,
                OverlayDesign.DEF_HP_ENEMY_ONLY);
        addToggle(designBody, "Card predictions", OverlayDesign.K_GHOST_ENABLED,
                OverlayDesign.DEF_GHOST_ENABLED);

        LinearLayout.LayoutParams predLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        predLp.topMargin = dp(20);
        designBody.addView(makeText("CARD PREDICTIONS", 14, 0xFFB9D4FF, true), predLp);
        TextView predHint = makeText(
                "Tap the prediction in the preview to change style, and drag a corner dot to resize.",
                13, 0xFF8F9DB8, false);
        LinearLayout.LayoutParams predHintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        predHintLp.topMargin = dp(2);
        designBody.addView(predHint, predHintLp);
        float ghostScale = OverlayDesign.getFloat(this, OverlayDesign.K_GHOST_SCALE,
                OverlayDesign.DEF_GHOST_SCALE) * 100f;
        hGhostScale = addSlider(designBody, "Size", 50f, 200f, ghostScale, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_GHOST_SCALE, v / 100f);
            scheduleDesignApply();
        });
        float ghostBright = OverlayDesign.getFloat(this, OverlayDesign.K_GHOST_BRIGHT,
                OverlayDesign.DEF_GHOST_BRIGHT) * 100f;
        hGhostBright = addSlider(designBody, "Brightness", 35f, 100f, ghostBright, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_GHOST_BRIGHT, v / 100f);
            scheduleDesignApply();
        });
        ghostStyleItems = new String[] {
                "Full marker",
                "Name only",
                "Circle only"
        };
        ghostStyleButton = addCycleButton(designBody, "Prediction style", ghostStyleItems,
                () -> OverlayDesign.getInt(this, OverlayDesign.K_GHOST_STYLE, OverlayDesign.DEF_GHOST_STYLE),
                pos -> {
                    OverlayDesign.setInt(this, OverlayDesign.K_GHOST_STYLE, pos);
                    scheduleDesignApply();
                });

        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.topMargin = dp(22);
        designBody.addView(makeText("ELIXIR", 14, 0xFFB9D4FF, true), secLp);

        float elixirScale = OverlayDesign.getFloat(this, OverlayDesign.K_ELIXIR_SCALE,
                OverlayDesign.DEF_ELIXIR_SCALE) * 100f;
        hElixirScale = addSlider(designBody, "Size", 50f, 200f, elixirScale, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_ELIXIR_SCALE, v / 100f);
            scheduleDesignApply();
        });
        float elixirBright = OverlayDesign.getFloat(this, OverlayDesign.K_ELIXIR_BRIGHT,
                OverlayDesign.DEF_ELIXIR_BRIGHT) * 100f;
        hElixirBright = addSlider(designBody, "Brightness", 35f, 100f, elixirBright, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_ELIXIR_BRIGHT, v / 100f);
            scheduleDesignApply();
        });

        elixirStyleItems = new String[] {
                "Classic",
                "Centered",
                "Neon",
                "Segmented",
                "Number only"
        };
        elixirStyleButton = addCycleButton(designBody, "Elixir style", elixirStyleItems,
                () -> OverlayDesign.getInt(this, OverlayDesign.K_ELIXIR_STYLE, OverlayDesign.DEF_ELIXIR_STYLE),
                pos -> {
                    OverlayDesign.setInt(this, OverlayDesign.K_ELIXIR_STYLE, pos);
                    scheduleDesignApply();
                });

        elixirPosItems = new String[] {
                "Top center",
                "Bottom center",
                "Top left",
                "Top right",
                "Custom position (X/Y below)"
        };
        elixirPosButton = addCycleButton(designBody, "Elixir position", elixirPosItems,
                () -> OverlayDesign.getInt(this, OverlayDesign.K_ELIXIR_POS, OverlayDesign.DEF_ELIXIR_POS),
                pos -> {
                    OverlayDesign.setInt(this, OverlayDesign.K_ELIXIR_POS, pos);
                    scheduleDesignApply();
                });
        float elixirX = OverlayDesign.getFloat(this, OverlayDesign.K_ELIXIR_X,
                OverlayDesign.DEF_ELIXIR_X) * 100f;
        hElixirX = addSlider(designBody, "Elixir custom X", 0f, 100f, elixirX, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_ELIXIR_X, v / 100f);
            if (OverlayDesign.getInt(this, OverlayDesign.K_ELIXIR_POS, 0) != 4) {
                OverlayDesign.setInt(this, OverlayDesign.K_ELIXIR_POS, 4);
                updateElixirPositionLabel();
            }
            scheduleDesignApply();
        });
        float elixirY = OverlayDesign.getFloat(this, OverlayDesign.K_ELIXIR_Y,
                OverlayDesign.DEF_ELIXIR_Y) * 100f;
        hElixirY = addSlider(designBody, "Elixir custom Y", 0f, 100f, elixirY, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_ELIXIR_Y, v / 100f);
            if (OverlayDesign.getInt(this, OverlayDesign.K_ELIXIR_POS, 0) != 4) {
                OverlayDesign.setInt(this, OverlayDesign.K_ELIXIR_POS, 4);
                updateElixirPositionLabel();
            }
            scheduleDesignApply();
        });

        LinearLayout.LayoutParams sec2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sec2Lp.topMargin = dp(22);
        designBody.addView(makeText("OPPONENT DECK", 14, 0xFFB9D4FF, true), sec2Lp);

        float deckScale = OverlayDesign.getFloat(this, OverlayDesign.K_DECK_SCALE,
                OverlayDesign.DEF_DECK_SCALE) * 100f;
        hDeckScale = addSlider(designBody, "Card size", 50f, 200f, deckScale, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_DECK_SCALE, v / 100f);
            scheduleDesignApply();
        });
        float deckBright = OverlayDesign.getFloat(this, OverlayDesign.K_DECK_BRIGHT,
                OverlayDesign.DEF_DECK_BRIGHT) * 100f;
        hDeckBright = addSlider(designBody, "Card brightness", 35f, 100f, deckBright, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_DECK_BRIGHT, v / 100f);
            scheduleDesignApply();
        });

        variantItems = new String[] {
                "2\u00D74 cards (no background)",
                "2\u00D74 cards + panel",
                "1\u00D78 row",
                "Hand only (4 cards)"
        };
        variantButton = addCycleButton(designBody, "Variant", variantItems,
                () -> OverlayDesign.getInt(this, OverlayDesign.K_DECK_VARIANT, OverlayDesign.DEF_DECK_VARIANT),
                pos -> {
                    OverlayDesign.setInt(this, OverlayDesign.K_DECK_VARIANT, pos);
                    scheduleDesignApply();
                });

        posItems = new String[] {
                "Top center",
                "Bottom center",
                "Top left",
                "Top right",
                "Custom position (X/Y below)"
        };
        posButton = addCycleButton(designBody, "Card position", posItems,
                () -> OverlayDesign.getInt(this, OverlayDesign.K_DECK_POS, OverlayDesign.DEF_DECK_POS),
                pos -> {
                    OverlayDesign.setInt(this, OverlayDesign.K_DECK_POS, pos);
                    scheduleDesignApply();
                });

        float customX = OverlayDesign.getFloat(this, OverlayDesign.K_DECK_X,
                OverlayDesign.DEF_DECK_X) * 100f;
        hPosX = addSlider(designBody, "Card custom X", 0f, 100f, customX, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_DECK_X, v / 100f);
            if (OverlayDesign.getInt(this, OverlayDesign.K_DECK_POS, 0) != 4) {
                OverlayDesign.setInt(this, OverlayDesign.K_DECK_POS, 4);
                updatePositionLabel();
            }
            scheduleDesignApply();
        });
        float customY = OverlayDesign.getFloat(this, OverlayDesign.K_DECK_Y,
                OverlayDesign.DEF_DECK_Y) * 100f;
        hPosY = addSlider(designBody, "Card custom Y", 0f, 100f, customY, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_DECK_Y, v / 100f);
            if (OverlayDesign.getInt(this, OverlayDesign.K_DECK_POS, 0) != 4) {
                OverlayDesign.setInt(this, OverlayDesign.K_DECK_POS, 4);
                updatePositionLabel();
            }
            scheduleDesignApply();
        });

        LinearLayout.LayoutParams sec3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sec3Lp.topMargin = dp(22);
        designBody.addView(makeText("HP LABELS", 14, 0xFFB9D4FF, true), sec3Lp);

        float hpScale = OverlayDesign.getFloat(this, OverlayDesign.K_HP_SCALE,
                OverlayDesign.DEF_HP_SCALE) * 100f;
        hHpScale = addSlider(designBody, "Size", 50f, 200f, hpScale, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_HP_SCALE, v / 100f);
            scheduleDesignApply();
        });
        float hpBright = OverlayDesign.getFloat(this, OverlayDesign.K_HP_BRIGHT,
                OverlayDesign.DEF_HP_BRIGHT) * 100f;
        hHpBright = addSlider(designBody, "Brightness", 35f, 100f, hpBright, v -> {
            OverlayDesign.setFloat(this, OverlayDesign.K_HP_BRIGHT, v / 100f);
            scheduleDesignApply();
        });
        Button reset = new Button(this);
        reset.setText("RESET TO DEFAULT DESIGN");
        reset.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        reset.setTypeface(Typeface.DEFAULT_BOLD);
        reset.setTextColor(0xFFFFFFFF);
        reset.setAllCaps(false);
        reset.setBackgroundColor(0xFF3A4663);
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        resetLp.topMargin = dp(20);
        designBody.addView(reset, resetLp);
        reset.setOnClickListener(v -> {
            OverlayDesign.reset(this);
            notifyServiceReload();
            recreate();
        });

        TextView info = makeText(
                "How it works:\n" +
                "1. Launch Clash Royale (main menu is enough).\n" +
                "2. Tap START TRACKER and allow root in Magisk.\n" +
                "3. Switch to the game and play - the overlay shows opponent elixir, deck, card prediction and unit HP.\n\n" +
                "Tracker needs root (packet capture + memory reading) and overlay permission. It runs as a foreground service; " +
                "after a phone restart it starts automatically and finds the memory addresses again dynamically.",
                15, 0xFFB8C4DA, false);
        info.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(22);
        root.addView(info, infoLp);

        scroll.addView(root);
        setContentView(scroll);
    }

    @Override public void onDeckClick() {
        int v = (OverlayDesign.getInt(this, OverlayDesign.K_DECK_VARIANT, 0) + 1) % 4;
        OverlayDesign.setInt(this, OverlayDesign.K_DECK_VARIANT, v);
        updateVariantLabel();
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    @Override public void onDeckMoved(float cx, float cy) {
        OverlayDesign.setFloat(this, OverlayDesign.K_DECK_X, cx);
        OverlayDesign.setFloat(this, OverlayDesign.K_DECK_Y, cy);
        OverlayDesign.setInt(this, OverlayDesign.K_DECK_POS, 4);
        updatePositionLabel();
        syncSlider(hPosX, cx * 100f, 0f, 100f);
        syncSlider(hPosY, cy * 100f, 0f, 100f);
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    @Override public void onDeckResize(float scale) {
        OverlayDesign.setFloat(this, OverlayDesign.K_DECK_SCALE, scale);
        syncSlider(hDeckScale, scale * 100f, 50f, 200f);
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    @Override public void onElixirResize(float scale) {
        OverlayDesign.setFloat(this, OverlayDesign.K_ELIXIR_SCALE, scale);
        syncSlider(hElixirScale, scale * 100f, 50f, 200f);
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    @Override public void onElixirMoved(float cx, float cy) {
        OverlayDesign.setFloat(this, OverlayDesign.K_ELIXIR_X, cx);
        OverlayDesign.setFloat(this, OverlayDesign.K_ELIXIR_Y, cy);
        OverlayDesign.setInt(this, OverlayDesign.K_ELIXIR_POS, 4);
        updateElixirPositionLabel();
        syncSlider(hElixirX, cx * 100f, 0f, 100f);
        syncSlider(hElixirY, cy * 100f, 0f, 100f);
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    @Override public void onElixirClick() {
        int st = (OverlayDesign.getInt(this, OverlayDesign.K_ELIXIR_STYLE, 0) + 1) % 5;
        OverlayDesign.setInt(this, OverlayDesign.K_ELIXIR_STYLE, st);
        updateElixirStyleLabel();
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    @Override public void onHpClick() {
        float[] presets = {0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
        float cur = OverlayDesign.getFloat(this, OverlayDesign.K_HP_SCALE, 1.0f);
        float nv = nextPreset(presets, cur);
        OverlayDesign.setFloat(this, OverlayDesign.K_HP_SCALE, nv);
        syncSlider(hHpScale, nv * 100f, 50f, 200f);
        scheduleDesignApply();
    }

    @Override public void onGhostClick() {
        int st = (OverlayDesign.getInt(this, OverlayDesign.K_GHOST_STYLE, 0) + 1) % 3;
        OverlayDesign.setInt(this, OverlayDesign.K_GHOST_STYLE, st);
        updateGhostStyleLabel();
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    @Override public void onGhostResize(float scale) {
        OverlayDesign.setFloat(this, OverlayDesign.K_GHOST_SCALE, scale);
        syncSlider(hGhostScale, scale * 100f, 50f, 200f);
        previewMetrics.loadDesign(this);
        previewView.invalidate();
        scheduleDesignApply();
    }

    /**
     * On a rooted phone the app can grant its own overlay app-op via su.
     * Magisk asks for root once; if that fails we fall back to the system settings screen.
     */
    private void requestOverlayPermission() {
        if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) return;
        if (overlayGrantInProgress) return;
        overlayGrantInProgress = true;
        if (!overlayPromptShown) {
            overlayPromptShown = true;
            Toast.makeText(this, "Requesting root to enable overlay permission…", Toast.LENGTH_LONG).show();
        }
        Thread t = new Thread(() -> {
            try {
                Root.su("appops set " + getPackageName()
                        + " SYSTEM_ALERT_WINDOW allow", 30000);
            } catch (Exception ignored) {
            }
            for (int i = 0; i < 5 && !Settings.canDrawOverlays(this); i++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { break; }
            }
            final boolean granted = Settings.canDrawOverlays(this);
            runOnUiThread(() -> {
                overlayGrantInProgress = false;
                if (isFinishing() || isDestroyed()) return;
                if (granted) {
                    autoStartIfPossible();
                    refresh();
                } else {
                    openOverlaySettings();
                }
            });
        }, "cr-overlay-grant");
        t.setDaemon(true);
        t.start();
    }

    private void openOverlaySettings() {
        Toast.makeText(this, "Allow display over other apps to show the overlay", Toast.LENGTH_LONG).show();
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private void onToggle() {
        if (TrackerService.serviceRunning) {
            Intent i = new Intent(this, TrackerService.class);
            i.setAction(TrackerService.ACTION_STOP);
            startService(i);
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            if (overlayGrantInProgress) {
                Toast.makeText(this, "Still waiting for root… opening overlay settings.", Toast.LENGTH_SHORT).show();
                openOverlaySettings();
            } else {
                requestOverlayPermission();
            }
            return;
        }
        Intent i = new Intent(this, TrackerService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        refresh();
    }

    private void refresh() {
        boolean running = TrackerService.serviceRunning;
        toggleButton.setText(running ? "STOP TRACKER" : "START TRACKER");
        toggleButton.setBackgroundColor(running ? 0xFFC8324A : 0xFF1D9B5A);
        statusView.setText(TrackerService.statusLine);
        detailView.setText(TrackerService.detailLine);
        if ("Error".equals(TrackerService.statusLine)) {
            statusView.setTextColor(0xFFFF5B6E);
        } else if (running) {
            statusView.setTextColor(0xFFFFD166);
        } else {
            statusView.setTextColor(0xFF8F9DB8);
        }
    }

    private void autoStartIfPossible() {
        if (TrackerService.serviceRunning) return;
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) return;
        Intent i = new Intent(this, TrackerService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        autoStartIfPossible();
        updatePreview();
        handler.post(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(this);
        handler.removeCallbacks(designApply);
        if (designDirty) designApply.run();
    }
}
