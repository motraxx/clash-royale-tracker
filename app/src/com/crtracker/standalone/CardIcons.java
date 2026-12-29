package com.crtracker.standalone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Cache of card icons (assets/cards/*.webp) and full character images (assets/chars/*.webp). */
final class CardIcons {
    private static final Map<Integer, Bitmap> cardCache = new HashMap<>();
    private static final Map<Integer, Bitmap> evoCache = new HashMap<>();
    private static final Map<Integer, Bitmap> heroCache = new HashMap<>();
    private static final Map<Integer, Bitmap> charCache = new HashMap<>();
    private static boolean preloadStarted = false;

    private CardIcons() {}

    static Bitmap get(Context ctx, int cardId) {
        synchronized (cardCache) {
            if (cardCache.containsKey(cardId)) return cardCache.get(cardId);
        }
        Bitmap bmp = decodeAsset(ctx, "cards/" + CardsData.key(cardId) + ".webp", cardId, false);
        synchronized (cardCache) {
            cardCache.put(cardId, bmp);
        }
        return bmp;
    }

    /** Card icon in the given form (1 = Evolution, 2 = Hero), falling back to the base icon. */
    static Bitmap getFormCard(Context ctx, int cardId, int form) {
        if (form == 1 || form == 2) {
            Map<Integer, Bitmap> cache = (form == 1) ? evoCache : heroCache;
            synchronized (cache) {
                if (cache.containsKey(cardId)) {
                    Bitmap b = cache.get(cardId);
                    return b != null ? b : get(ctx, cardId);
                }
            }
            String key = CardsData.key(cardId);
            Bitmap b = null;
            if (key != null) {
                String dir = (form == 1) ? "evocards/" : "herocards/";
                try (InputStream in = ctx.getAssets().open(dir + key + ".webp")) {
                    b = BitmapFactory.decodeStream(in);
                } catch (Exception ignored) {
                }
            }
            synchronized (cache) {
                cache.put(cardId, b);
            }
            return b != null ? b : get(ctx, cardId);
        }
        return get(ctx, cardId);
    }

    /** Full character/building image (no background); null if none exists for the card. */
    static Bitmap getCharacter(Context ctx, int cardId) {
        synchronized (charCache) {
            if (charCache.containsKey(cardId)) return charCache.get(cardId);
        }
        Bitmap bmp = decodeAsset(ctx, "chars/" + CardsData.key(cardId) + ".webp", cardId, true);
        synchronized (charCache) {
            charCache.put(cardId, bmp);
        }
        return bmp;
    }

    private static Bitmap decodeAsset(Context ctx, String path, int cardId, boolean character) {
        String key = CardsData.key(cardId);
        if (key == null) return null;
        try (InputStream in = ctx.getAssets().open(path)) {
            return BitmapFactory.decodeStream(in);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Preloads card icons and character images in the background so they are not decoded on the UI thread during battle. */
    static synchronized void preloadAll(final Context ctx) {
        if (preloadStarted) return;
        preloadStarted = true;
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            Context app = ctx.getApplicationContext();
            for (Integer id : CardsData.NAMES.keySet()) {
                synchronized (cardCache) {
                    if (!cardCache.containsKey(id)) {
                        cardCache.put(id, decodeAsset(app, "cards/" + CardsData.key(id) + ".webp", id, false));
                    }
                }
                for (int form = 1; form <= 2; form++) {
                    Map<Integer, Bitmap> fc = (form == 1) ? evoCache : heroCache;
                    synchronized (fc) {
                        if (fc.containsKey(id)) continue;
                    }
                    String dir = (form == 1) ? "evocards/" : "herocards/";
                    Bitmap fb = null;
                    try (InputStream in = app.getAssets().open(dir + CardsData.key(id) + ".webp")) {
                        fb = BitmapFactory.decodeStream(in);
                    } catch (Exception ignored) {
                    }
                    if (fb != null) {
                        synchronized (fc) {
                            fc.put(id, fb);
                        }
                    }
                }
                synchronized (charCache) {
                    if (charCache.containsKey(id)) continue;
                }
                Bitmap ch = decodeAsset(app, "chars/" + CardsData.key(id) + ".webp", id, true);
                if (ch != null) {
                    synchronized (charCache) {
                        charCache.put(id, ch);
                    }
                }
            }
        }, "cr-card-preload");
        t.setDaemon(true);
        t.start();
    }
}
