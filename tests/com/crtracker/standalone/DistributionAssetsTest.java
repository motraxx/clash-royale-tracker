package com.crtracker.standalone;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Verifies the APK assets bundle everything needed on a rooted+Magisk phone. */
final class DistributionAssetsTest {
    private DistributionAssetsTest() {}

    private static byte[] read(File f, int max) throws Exception {
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            int n = (int) Math.min(max, raf.length());
            byte[] b = new byte[n];
            raf.readFully(b);
            return b;
        }
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8)
                | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }

    private static boolean isStaticAarch64Elf(File f) throws Exception {
        byte[] b = read(f, 64);
        if (b.length < 64) return false;
        if (b[0] != 0x7f || b[1] != 'E' || b[2] != 'L' || b[3] != 'F') return false;
        if (b[4] != 2 || b[5] != 1) return false; // 64-bit, little endian
        int eType = le16(b, 16);
        int eMachine = le16(b, 18);
        long ePhoff = le32(b, 32) & 0xFFFFFFFFL;
        int ePhentsize = le16(b, 54);
        int ePhnum = le16(b, 56);
        if (eType != 2 && eType != 3) return false; // EXEC or DYN (PIE)
        if (eMachine != 183) return false; // EM_AARCH64
        if (ePhentsize < 56 || ePhnum <= 0 || ePhoff <= 0) return false;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            if (raf.length() < ePhoff + (long) ePhentsize * ePhnum) return false;
            for (int i = 0; i < ePhnum; i++) {
                byte[] p = new byte[4];
                raf.seek(ePhoff + (long) i * ePhentsize);
                raf.readFully(p);
                if (le32(p, 0) == 3) return false; // PT_INTERP => dynamically linked
            }
        }
        return true;
    }

    static void run(TestSupport t) {
        try {
            runChecked(t);
        } catch (Exception e) {
            t.check(false, "DistributionAssetsTest exception: " + e);
        }
    }

    private static void runChecked(TestSupport t) throws Exception {
        String repo = System.getProperty("cr.repo");
        t.check(repo != null && !repo.isEmpty(), "cr.repo system property set");
        if (repo == null) return;
        Path assets = Paths.get(repo, "app", "assets");
        String[] binaries = {"crpeek", "crunits", "crcapture"};
        for (String name : binaries) {
            File f = assets.resolve(name).toFile();
            t.check(f.isFile(), "bundled helper present: " + name);
            t.check(f.length() > 0, "bundled helper non-empty: " + name);
            t.check(f.canExecute(), "bundled helper executable: " + name);
            t.check(isStaticAarch64Elf(f), "bundled helper is static AArch64 ELF: " + name);
        }
        File capture = assets.resolve("crcapture").toFile();
        t.check(capture.length() < 256 * 1024, "bundled capture helper is small: " + capture.length());
        File nativeSrc = Paths.get(repo, "native", "crcapture.c").toFile();
        t.check(nativeSrc.isFile(), "native/crcapture.c source present");
        String srcText = Files.readString(nativeSrc.toPath(), StandardCharsets.UTF_8);
        t.check(srcText.contains("AF_PACKET") && srcText.contains("9339"),
                "capture helper uses AF_PACKET and filters port 9339");
        t.check(srcText.contains("htons(ETH_P_ALL)"),
                "capture helper binds ETH_P_ALL so outgoing client packets are captured too");
        t.check(!srcText.contains("socket(AF_PACKET, SOCK_DGRAM, htons(ETH_P_IP))"),
                "capture helper must not use protocol-specific ETH_P_IP (drops outgoing packets)");
        File manifest = Paths.get(repo, "app", "AndroidManifest.xml").toFile();
        String manifestText = Files.readString(manifest.toPath(), StandardCharsets.UTF_8);
        t.check(manifestText.contains("SYSTEM_ALERT_WINDOW"), "manifest declares overlay permission");
        t.check(manifestText.contains("versionName=\"1.0.3\""), "release version is 1.0.3");
        t.check(manifestText.contains("versionCode=\"103\""), "release versionCode is 103");
        File service = Paths.get(repo, "app", "src", "com", "crtracker", "standalone",
                "TrackerService.java").toFile();
        String serviceText = Files.readString(service.toPath(), StandardCharsets.UTF_8);
        t.check(serviceText.contains("REMOTE_CAPTURE") && serviceText.contains("crt_capture"),
                "service installs/uses bundled capture helper");
        t.check(!serviceText.contains("\"/system/bin/tcpdump\""),
                "service no longer hard-depends on /system/bin/tcpdump");
        t.check(!serviceText.contains("/system/bin/nice"),
                "service no longer requires /system/bin/nice");
        t.check(serviceText.contains("Unsupported device") && serviceText.contains("SUPPORTED_64_BIT_ABIS"),
                "service reports unsupported CPU architecture instead of retrying forever");
        t.check(serviceText.contains("onConfigurationChanged"),
                "service refreshes overlay geometry on display configuration changes");
        File activity = Paths.get(repo, "app", "src", "com", "crtracker", "standalone",
                "MainActivity.java").toFile();
        String activityText = Files.readString(activity.toPath(), StandardCharsets.UTF_8);
        t.check(activityText.contains("SYSTEM_ALERT_WINDOW allow"),
                "activity can self-grant overlay permission via root");
        File design = Paths.get(repo, "app", "src", "com", "crtracker", "standalone",
                "OverlayDesign.java").toFile();
        String designText = Files.readString(design.toPath(), StandardCharsets.UTF_8);
        t.check(designText.contains("DEF_HP_ENEMY_ONLY = true"),
                "opponent-only HP is enabled by default");
        t.check(activityText.indexOf("\"Opponent HP only\"") < activityText.indexOf("\"HP LABELS\""),
                "opponent-only HP toggle is placed above the HP sliders");
    }
}
