package com.crtracker.standalone;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Regression checks for the game content update with Hero Zappies and Evo Sparky. */
final class GameVersionSupportTest {
    private GameVersionSupportTest() {}

    static void run(TestSupport t) {
        try {
            runChecked(t);
        } catch (Exception e) {
            t.check(false, "GameVersionSupportTest exception: " + e);
        }
    }

    private static void runChecked(TestSupport t) throws Exception {
        String repo = System.getProperty("cr.repo");
        t.check(repo != null && !repo.isEmpty(), "cr.repo system property set");
        if (repo == null) return;

        Path root = Paths.get(repo);
        String cards = Files.readString(root.resolve("app/data/cards.json"), StandardCharsets.UTF_8);
        t.check(cardBlock(cards, "sparky").contains("\"id\": 26000033"), "Sparky card id present");
        t.check(cardBlock(cards, "sparky").contains("\"elixir\": 6"), "Sparky cost is 6");
        t.check(cardBlock(cards, "sparky").contains("\"type\": \"Troop\""), "Sparky is a Troop");
        t.check(cardBlock(cards, "zappies").contains("\"id\": 26000052"), "Zappies card id present");
        t.check(cardBlock(cards, "zappies").contains("\"elixir\": 4"), "Zappies cost is 4");
        t.check(cardBlock(cards, "zappies").contains("\"type\": \"Troop\""), "Zappies is a Troop");

        String[] requiredAssets = {
                "app/assets/cards/sparky.webp",
                "app/assets/cards/zappies.webp",
                "app/assets/chars/sparky.webp",
                "app/assets/chars/zappies.webp",
                "app/assets/evocards/sparky.webp",
                "app/assets/herocards/zappies.webp"
        };
        for (String rel : requiredAssets) {
            Path p = root.resolve(rel);
            t.check(Files.isRegularFile(p) && Files.size(p) > 1024,
                    "form artwork present and non-empty: " + rel);
        }

        String tracker = Files.readString(root.resolve(
                "app/src/com/crtracker/standalone/BattleTracker.java"), StandardCharsets.UTF_8);
        t.check(tracker.contains("int form = item & 0x0F;"),
                "descriptor form bits are parsed for Evolution/Hero forms");
        t.check(tracker.contains("if (form == 3) form = 2;"),
                "combined form bitfield maps to Hero artwork");
        String icons = Files.readString(root.resolve(
                "app/src/com/crtracker/standalone/CardIcons.java"), StandardCharsets.UTF_8);
        t.check(icons.contains("evocards/") && icons.contains("herocards/"),
                "card icon loader resolves Evolution and Hero artwork");
        String service = Files.readString(root.resolve(
                "app/src/com/crtracker/standalone/TrackerService.java"), StandardCharsets.UTF_8);
        t.check(service.contains("VTABLE_OFFSET = 0x1C03AB0L"),
                "cipher vtable offset matches current libg.so");
        t.check(service.contains("HEALTH_VTABLE_OFFSET = 0x1BE9D50L"),
                "health vtable offset matches current libg.so");
    }

    private static String cardBlock(String json, String key) {
        String needle = "\"key\": \"" + key + "\"";
        int start = json.indexOf(needle);
        if (start < 0) return "";
        int end = json.indexOf("\n  }", start);
        return end < 0 ? json.substring(start) : json.substring(start, end);
    }
}
