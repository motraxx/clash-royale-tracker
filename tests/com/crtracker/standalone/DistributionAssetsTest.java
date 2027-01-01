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

    private static boolean isStaticElf(File f, int expectedClass, int expectedMachine) throws Exception {
        byte[] b = read(f, 64);
        if (b.length < 64) return false;
        if (b[0] != 0x7f || b[1] != 'E' || b[2] != 'L' || b[3] != 'F') return false;
        if ((b[4] & 0xFF) != expectedClass || b[5] != 1) return false; // ELF class, little endian
        int eType = le16(b, 16);
        int eMachine = le16(b, 18);
        long ePhoff;
        int ePhentsize;
        int ePhnum;
        if (expectedClass == 2) {
            ePhoff = le32(b, 32) & 0xFFFFFFFFL;
            ePhentsize = le16(b, 54);
            ePhnum = le16(b, 56);
        } else {
            ePhoff = le32(b, 28) & 0xFFFFFFFFL;
            ePhentsize = le16(b, 42);
            ePhnum = le16(b, 44);
        }
        if (eType != 2 && eType != 3) return false; // EXEC or DYN (PIE)
        if (eMachine != expectedMachine) return false;
        if (ePhentsize < (expectedClass == 2 ? 56 : 32) || ePhnum <= 0 || ePhoff <= 0) return false;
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

    private static boolean isStaticAarch64Elf(File f) throws Exception {
        return isStaticElf(f, 2, 183); // ELF64, EM_AARCH64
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
        String[][] abis = {
                {"arm64-v8a", "2", "183"},   // ELF64 EM_AARCH64
                {"armeabi-v7a", "1", "40"},  // ELF32 EM_ARM
                {"x86_64", "2", "62"},       // ELF64 EM_X86_64
                {"x86", "1", "3"},           // ELF32 EM_386
        };
        for (String[] abiSpec : abis) {
            String abi = abiSpec[0];
            int elfClass = Integer.parseInt(abiSpec[1]);
            int machine = Integer.parseInt(abiSpec[2]);
            Path dir = assets.resolve("helpers").resolve(abi);
            for (String name : binaries) {
                String label = abi + "/" + name;
                File f = dir.resolve(name).toFile();
                t.check(f.isFile(), "bundled helper present: " + label);
                if (!f.isFile()) continue;
                t.check(f.length() > 0, "bundled helper non-empty: " + label);
                t.check(f.canExecute(), "bundled helper executable: " + label);
                t.check(isStaticElf(f, elfClass, machine), "bundled helper is static ELF: " + label);
                t.check(f.length() < 256 * 1024, "bundled helper is compact: " + label + " (" + f.length() + " B)");
            }
        }
        for (String name : binaries) {
            t.check(!Files.exists(assets.resolve(name)), "helper is not duplicated at assets root: " + name);
        }
        t.check(isStaticAarch64Elf(assets.resolve("helpers/arm64-v8a/crcapture").toFile()),
                "arm64-v8a capture helper is static AArch64 ELF");
        File nativeSrc = Paths.get(repo, "native", "crcapture.c").toFile();
        t.check(nativeSrc.isFile(), "native/crcapture.c source present");
        File peekSrc = Paths.get(repo, "native", "crpeek.c").toFile();
        String peekText = Files.readString(peekSrc.toPath(), StandardCharsets.UTF_8);
        t.check(peekText.contains("process_vm_readv"), "crpeek uses read-only process_vm_readv");
        File unitsSrc = Paths.get(repo, "native", "crunits.c").toFile();
        String unitsText = Files.readString(unitsSrc.toPath(), StandardCharsets.UTF_8);
        t.check(unitsText.contains("process_vm_readv") && unitsText.contains("printf(\"U "),
                "crunits scans game memory and prints U records");
        File helperBuild = Paths.get(repo, "scripts", "build_helpers.sh").toFile();
        String helperBuildText = Files.readString(helperBuild.toPath(), StandardCharsets.UTF_8);
        t.check(helperBuildText.contains("aarch64-linux-musl")
                        && helperBuildText.contains("arm-linux-musleabihf")
                        && helperBuildText.contains("x86_64-linux-musl")
                        && helperBuildText.contains("x86-linux-musl"),
                "helper build script cross-compiles all four Android ABIs");
        File buildScript = Paths.get(repo, "scripts", "build.sh").toFile();
        String buildScriptText = Files.readString(buildScript.toPath(), StandardCharsets.UTF_8);
        t.check(buildScriptText.contains("cr_standalone.apk")
                        && !buildScriptText.contains("cr_standalone-")
                        && buildScriptText.contains("arm64-v8a")
                        && buildScriptText.contains("armeabi-v7a")
                        && buildScriptText.contains("x86_64")
                        && buildScriptText.contains("x86"),
                "build script produces one universal APK and validates every bundled ABI");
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
        t.check(serviceText.contains("Unsupported device") && serviceText.contains("SUPPORTED_ABIS")
                        && serviceText.contains("selectHelperAbi") && serviceText.contains("helpers/"),
                "service selects helpers by device CPU ABI and reports unsupported architectures");
        t.check(!serviceText.contains("SUPPORTED_64_BIT_ABIS")
                        && !serviceText.contains("ARM64 (arm64-v8a) is required"),
                "service no longer rejects non-ARM64 devices");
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
