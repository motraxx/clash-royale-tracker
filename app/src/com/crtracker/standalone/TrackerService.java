package com.crtracker.standalone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.util.HashSet;
import java.util.Set;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Foreground service: root + tcpdump + crpeek + decryption + overlay, all directly on the phone. */
public class TrackerService extends Service {
    private static final String TAG = "CRTracker";
    public static final String ACTION_STOP = "com.crtracker.standalone.STOP";
    static final String ACTION_RELOAD = "com.crtracker.standalone.RELOAD_DESIGN";

    static volatile boolean serviceRunning = false;
    static volatile String statusLine = "Stopped";
    static volatile String detailLine = "Press START TRACKER.";

    private static final String CHANNEL_ID = "cr_tracker_standalone";
    static final String PREFS = "cr_prefs";
    static final String KEY_RUNNING = "running";
    private static final String GAME_PACKAGE = "com.supercell.clashroyale";
    private static final String PID_FILE = "/data/local/tmp/crt_standalone_tcpdump.pid";
    private static final String REMOTE_HELPER = "/data/local/tmp/crt_crpeek";
    private static final String REMOTE_UNITS = "/data/local/tmp/crt_crunits";
    private static final String REMOTE_CAPTURE = "/data/local/tmp/crt_capture";
    private static final String UNITS_PID_FILE = "/data/local/tmp/crt_units.pid";
    private static final long VTABLE_OFFSET = 0x1C03AB0L;
    private static final long HEALTH_VTABLE_OFFSET = 0x1BE9D50L;
    private static final String[] BUNDLED_HELPER_ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"};
    private static final String[] HELPER_FILES = {"crpeek", "crunits", "crcapture"};
    private static final int UDP_SERVICE_PORT = 9339;
    private static final boolean DEBUG_EVENTS = false;

    private WindowManager windowManager;
    private OverlayMetrics metrics;
    private FrameLayout overlayRoot;
    private ElixirWidgetView widgetView;
    private OppDeckView deckView;
    private ElixirBarView elixirView;
    private GhostOverlayView ghostOverlayView;
    private volatile UnitHpOverlay unitHpOverlay;
    private Process unitsProc;
    private int unitsPid = 0;
    private long unitsBase = 0;
    private volatile int unitsGen = 0;
    private boolean unitsPidFileDirty = false;
    private volatile int gamePid = 0;
    private volatile long gameLibgBase = 0;
    private final Object unitsLock = new Object();
    private volatile boolean hpClearedForInactive = true;
    private boolean widgetAdded = false;
    private boolean overlayRootAdded = false;
    private Handler mainHandler;
    private final Map<String, GhostView> ghostWindows = new HashMap<>();
    private volatile boolean stopRequested = false;
    private Thread workerThread;
    private Thread pushThread;
    private volatile Process tcpdumpProc;
    private volatile BattleTracker tracker;
    private final Object pushLock = new Object();
    private TrackerState pendingOverlayState = null;
    private boolean overlayPostQueued = false;
    private final Map<String, TcpFrameReassembler> tcpReasm = new HashMap<>();
    private volatile boolean loggedBattleActive = false;
    private volatile boolean overlayClearedForStopped = true;
    private volatile boolean newEventFlag = false;

    private static final class CipherObj {
        long addr;
        byte[] key;
        byte[] nonce;
        long ctr;
    }

    /**
     * Queue of decoded packets between the tcpdump reader thread and the tracker.
     * Reading from the pipe runs continuously even during a slow memory snapshot (crpeek),
     * so the pipe never fills up and neither UdpConnectionInfo nor the start of the battle is lost.
     */
    private static final class ParsedQueue {
        private static final int MAX_PACKETS = 200000;
        private static final long MAX_BYTES = 24L * 1024 * 1024;
        private final ArrayDeque<PcapStream.Parsed> q = new ArrayDeque<>();
        private long qBytes = 0;
        private boolean eof = false;
        private IOException err = null;
        private boolean pcapReady = false;

        private static long sizeOf(PcapStream.Parsed p) {
            return 128L + (p != null && p.payload != null ? p.payload.length : 0);
        }

        synchronized void markReady() { pcapReady = true; notifyAll(); }
        synchronized boolean isEof() { return eof; }
        synchronized IOException error() { return err; }

        synchronized void addAll(List<PcapStream.Parsed> ps) {
            for (PcapStream.Parsed p : ps) {
                long sz = sizeOf(p);
                while (!q.isEmpty() && (q.size() >= MAX_PACKETS || qBytes + sz > MAX_BYTES)) {
                    PcapStream.Parsed old = q.pollFirst();
                    if (old != null) qBytes -= sizeOf(old);
                }
                q.addLast(p);
                qBytes += sz;
            }
            notifyAll();
        }

        synchronized void finish(IOException e) {
            err = e;
            eof = true;
            notifyAll();
        }

        synchronized boolean waitReady(long timeoutMs) throws InterruptedException {
            long deadline = System.nanoTime() + timeoutMs * 1000000L;
            while (!pcapReady && !eof) {
                long remain = (deadline - System.nanoTime()) / 1000000L;
                if (remain <= 0) return pcapReady;
                wait(Math.min(50, Math.max(1, remain)));
            }
            return pcapReady;
        }

        synchronized PcapStream.Parsed take() throws InterruptedException {
            while (q.isEmpty() && !eof) wait();
            PcapStream.Parsed p = q.pollFirst();
            if (p != null) qBytes -= sizeOf(p);
            return p;
        }

        synchronized List<PcapStream.Parsed> drain() {
            if (q.isEmpty()) return Collections.emptyList();
            List<PcapStream.Parsed> out = new ArrayList<>(q);
            q.clear();
            qBytes = 0;
            return out;
        }
    }

    private static void setStatus(String status, String detail) {
        statusLine = status;
        detailLine = detail != null ? detail : "";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "service onCreate");
        serviceRunning = true;
        stopRequested = false;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, true).apply();
        createChannel();
        startForeground(1, buildNotification());

        CardIcons.preloadAll(getApplicationContext());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
        metrics = new OverlayMetrics(this);
        // Opponent deck and elixir panel (kept as separate views).
        widgetView = null;
        widgetAdded = false;
        deckView = new OppDeckView(this, metrics);
        elixirView = new ElixirBarView(this, metrics);
        ghostOverlayView = new GhostOverlayView(this, metrics);
        unitHpOverlay = new UnitHpOverlay(this, metrics);
        // All overlay layers are children of one fullscreen window. Multiple overlapping
        // transparent windows would exceed Android 12+'s max opacity of 0.8 and block touches.
        FrameLayout root = new FrameLayout(this);
        overlayRoot = root;
        try {
            root.addView(deckView, overlayChildLp(
                    metrics.deckWinX(), metrics.deckWinY(), metrics.deckWinW(), metrics.deckWinH()));
            root.addView(elixirView, overlayChildLp(
                    metrics.elixirWinX(), metrics.elixirWinY(), metrics.elixirWinW(), metrics.elixirWinH()));
            root.addView(ghostOverlayView, overlayChildLp(
                    0, 0, metrics.screenW, metrics.screenH));
            unitHpOverlay.attach(root);
            windowManager.addView(root, smallOverlayLp(0, 0, metrics.screenW, metrics.screenH));
            overlayRootAdded = true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to add overlay", e);
            setStatus("Error", "Cannot show overlay (missing overlay permission?).");
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false).apply();
            stopRequested = true;
            stopSelf();
            return;
        }

        setStatus("Starting…", "Checking root…");
        workerThread = new Thread(this::runTracker, "cr-tracker-worker");
        workerThread.start();
        pushThread = new Thread(this::pushLoop, "cr-overlay-push");
        pushThread.start();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        reloadDisplayNow();
    }

    private void reloadDisplayNow() {
        if (stopRequested || metrics == null || overlayRoot == null || !overlayRootAdded) return;
        metrics.reloadDisplay(this);
        Log.i(TAG, "display changed: " + metrics.screenW + "x" + metrics.screenH
                + " density=" + metrics.density);
        ghostWindows.clear();
        if (ghostOverlayView != null) ghostOverlayView.setGhosts(Collections.<GhostView>emptyList());
        if (unitHpOverlay != null) unitHpOverlay.clear();
        if (windowManager != null) {
            try {
                windowManager.updateViewLayout(overlayRoot,
                        smallOverlayLp(0, 0, metrics.screenW, metrics.screenH));
            } catch (Exception ignored) {}
        }
        if (deckView != null) {
            deckView.setLayoutParams(overlayChildLp(
                    metrics.deckWinX(), metrics.deckWinY(), metrics.deckWinW(), metrics.deckWinH()));
            deckView.invalidate();
        }
        if (elixirView != null) {
            elixirView.setLayoutParams(overlayChildLp(
                    metrics.elixirWinX(), metrics.elixirWinY(), metrics.elixirWinW(), metrics.elixirWinH()));
            elixirView.invalidate();
        }
        if (ghostOverlayView != null) {
            ghostOverlayView.setLayoutParams(overlayChildLp(0, 0, metrics.screenW, metrics.screenH));
            ghostOverlayView.invalidate();
        }
        overlayRoot.requestLayout();
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);
        Intent stop = new Intent(this, TrackerService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop, piFlags);
        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= 26) nb = new Notification.Builder(this, CHANNEL_ID);
        else nb = new Notification.Builder(this);
        return nb.setContentTitle("CR Tracker")
                .setContentText("Standalone tracker is running")
                .setSmallIcon(R.drawable.ic_stat)
                .setOngoing(true)
                .setContentIntent(pi)
                .addAction(0, "Stop", stopPi)
                .build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "CR Tracker", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Clash Royale tracker overlay");
            nm.createNotificationChannel(ch);
        }
    }

    private WindowManager.LayoutParams smallOverlayLp(int x, int y, int w, int h) {
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                w, h, type, flags, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x;
        lp.y = y;
        lp.alpha = 1.0f;
        if (Build.VERSION.SDK_INT >= 30) {
            try { lp.setFitInsetsTypes(0); } catch (Exception ignored) {}
            try { lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; } catch (Exception ignored) {}
        } else if (Build.VERSION.SDK_INT >= 28) {
            try { lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; } catch (Exception ignored) {}
        }
        return lp;
    }

    private static FrameLayout.LayoutParams overlayChildLp(int x, int y, int w, int h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = x;
        lp.topMargin = y;
        return lp;
    }

    private void applyOverlayState(TrackerState st) {
        if (stopRequested) return;
        if (widgetView != null) widgetView.setState(st);
        if (deckView != null) deckView.setState(st);
        if (elixirView != null) elixirView.setState(st);
        syncGhostWindows(st);
    }

    private void syncGhostWindows(TrackerState st) {
        if (!metrics.ghostEnabled) {
            if (!ghostWindows.isEmpty()) {
                ghostWindows.clear();
                if (ghostOverlayView != null) ghostOverlayView.setGhosts(Collections.<GhostView>emptyList());
            }
            return;
        }
        if (st == null || !st.active || st.events == null) {
            if (!ghostWindows.isEmpty()) {
                ghostWindows.clear();
                if (ghostOverlayView != null) ghostOverlayView.setGhosts(Collections.<GhostView>emptyList());
            }
            return;
        }
        boolean changed = false;
        Set<String> keep = new HashSet<>();
        for (TrackerEvent e : st.events) {
            if (e == null || !"opp".equals(e.side)) continue;
            double age = st.battleElapsed - e.t;
            if (age < 0 || age >= BattleTracker.GHOST_DURATION) continue;
            String key = e.tick + ":" + e.cardId + ":" + e.x + ":" + e.y + ":" + e.t + ":" + e.form;
            keep.add(key);
            if (ghostWindows.containsKey(key)) continue;
            GhostView gv = new GhostView(this, metrics, key, e, BattleTracker.GHOST_DURATION - age, null);
            ghostWindows.put(key, gv);
            changed = true;
        }
        if (!ghostWindows.isEmpty()) {
            java.util.Iterator<Map.Entry<String, GhostView>> it = ghostWindows.entrySet().iterator();
            while (it.hasNext()) {
                if (!keep.contains(it.next().getKey())) {
                    it.remove();
                    changed = true;
                }
            }
        }
        if (changed && ghostOverlayView != null) {
            ghostOverlayView.setGhosts(new ArrayList<>(ghostWindows.values()));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_RELOAD.equals(intent.getAction())) {
            reloadDesignNow();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setStatus("Stopping…", "Shutting down tracker…");
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    private void reloadDesignNow() {
        if (metrics == null || stopRequested) return;
        metrics.loadDesign(this);
        FrameLayout root = overlayRoot;
        if (root != null && overlayRootAdded) {
            if (deckView != null) {
                deckView.setLayoutParams(overlayChildLp(
                        metrics.deckWinX(), metrics.deckWinY(), metrics.deckWinW(), metrics.deckWinH()));
                deckView.invalidate();
            }
            if (elixirView != null) {
                elixirView.setLayoutParams(overlayChildLp(
                        metrics.elixirWinX(), metrics.elixirWinY(), metrics.elixirWinW(), metrics.elixirWinH()));
                elixirView.invalidate();
            }
            if (deckView != null && !metrics.deckEnabled) deckView.clear();
            if (elixirView != null && !metrics.elixirEnabled) elixirView.clear();
            // Existing ghosts cached old size/style bounds: drop and let the next
            // 80 ms state push recreate them with the new metrics.
            ghostWindows.clear();
            if (ghostOverlayView != null) ghostOverlayView.setGhosts(Collections.<GhostView>emptyList());
            if (ghostOverlayView != null) ghostOverlayView.invalidate();
            if (unitHpOverlay != null) {
                if (metrics.hpEnabled) unitHpOverlay.requestRedraw();
                else unitHpOverlay.clear();
            }
            root.requestLayout();
        }
        // Reconcile the HP memory-scanning helper with the current settings and
        // battle state off the main thread (it spawns/stops a root process).
        Thread t = new Thread(this::syncUnitsHelper, "cr-hp-sync");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "service onDestroy");
        stopRequested = true;
        if (serviceRunning) serviceRunning = false;
        if (!"Error".equals(statusLine)) {
            setStatus("Stopped", "Press START TRACKER.");
        }
        Process p = tcpdumpProc;
        if (p != null) {
            try { p.destroy(); } catch (Exception ignored) {}
        }
        if (unitHpOverlay != null) {
            UnitHpOverlay o = unitHpOverlay;
            if (mainHandler != null) mainHandler.post(o::destroy);
            else o.destroy();
        }
        if (ghostOverlayView != null) ghostOverlayView.setGhosts(Collections.<GhostView>emptyList());
        if (windowManager != null) {
            ghostWindows.clear();
            if (overlayRootAdded && overlayRoot != null) {
                try { windowManager.removeView(overlayRoot); } catch (Exception ignored) {}
            }
            if (widgetAdded && widgetView != null) {
                try { windowManager.removeView(widgetView); } catch (Exception ignored) {}
            }
        }
        widgetAdded = false; overlayRootAdded = false;
        overlayRoot = null; widgetView = null; deckView = null; elixirView = null; ghostOverlayView = null;
        // all blocking root cleanup runs off the main thread
        new Thread(() -> { stopUnitsHelper(); cleanupTcpdump(); }, "cr-cleanup").start();
        if (workerThread != null) workerThread.interrupt();
        if (pushThread != null) pushThread.interrupt();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------
    // Main tracker running in the background
    // ------------------------------------------------------------------
    private void runTracker() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        int captureStartFailures = 0;
        while (!stopRequested) {
            try {
                runTrackerOnce();
            } catch (Exception e) {
                if (stopRequested) break;
                String msg = e.getMessage();
                if (msg == null || msg.isEmpty()) msg = e.getClass().getSimpleName();
                Log.e(TAG, "Tracker session failed", e);
                boolean captureStartFailure = msg.startsWith("crcapture produced no capture data");
                if (captureStartFailure) captureStartFailures++;
                else captureStartFailures = 0;
                boolean fatal = msg.startsWith("Root is not")
                        || msg.startsWith("Unsupported device")
                        || msg.startsWith("Failed to prepare")
                        || captureStartFailures >= 3;
                if (fatal) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_RUNNING, false).apply();
                    setStatus("Error", msg);
                    stopSelf();
                    break;
                }
                // The game restarted / capture exited / snapshot failed - retry automatically
                // and keep the concrete error visible in the status detail.
                setStatus("Waiting for Clash Royale…", shortText(msg));
                sleepQuiet(1200);
            } finally {
                Log.i(TAG, "session finally (stopRequested=" + stopRequested + ")");
                tracker = null;
                gamePid = 0; gameLibgBase = 0;
                stopUnitsHelper();
                cleanupTcpdump();
                Handler h = mainHandler;
                if (h != null) h.post(this::clearOverlayOnSessionEnd);
            }
            if (!stopRequested) sleepQuiet(300);
        }
    }

    private String selectHelperAbi() {
        String[] deviceAbis = Build.SUPPORTED_ABIS;
        if (deviceAbis != null) {
            for (String abi : deviceAbis) {
                if (abi != null && hasHelperSet(abi)) return abi;
            }
        }
        return null;
    }

    private boolean hasHelperSet(String abi) {
        try {
            String[] files = getAssets().list("helpers/" + abi);
            if (files == null || files.length == 0) return false;
            for (String needed : HELPER_FILES) {
                boolean found = false;
                for (String name : files) {
                    if (needed.equals(name)) { found = true; break; }
                }
                if (!found) return false;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void runTrackerOnce() throws Exception {
        String helperAbi = selectHelperAbi();
        if (helperAbi == null) {
            List<String> bundled = new ArrayList<>();
            for (String abi : BUNDLED_HELPER_ABIS) {
                if (hasHelperSet(abi)) bundled.add(abi);
            }
            throw new IOException("Unsupported device: no bundled helpers for CPU ABIs "
                    + Arrays.toString(Build.SUPPORTED_ABIS) + " (this APK bundles: " + bundled + ").");
        }
        setStatus("Checking root…", "Confirm the root request in Magisk.");
            Root.Result idRes;
            try {
                idRes = Root.su("id", 45000);
            } catch (Exception e) {
                throw new IOException("Root is not available: " + e.getMessage());
            }
            Log.i(TAG, "root check: code=" + idRes.code + " out=" + shortText(idRes.out));
            if (!idRes.out.contains("uid=0")) {
                throw new IOException("Root is not granted (su did not return uid=0). Allow root for the app in Magisk.");
            }
            if (stopRequested) return;

            setStatus("Preparing helper…", "Copying " + helperAbi + " helpers to /data/local/tmp.");
            Log.i(TAG, "using helper ABI: " + helperAbi);
            File localHelper = new File(getFilesDir(), "crpeek");
            extractAsset("helpers/" + helperAbi + "/crpeek", localHelper);
            Root.Result cp = Root.su("cp '" + localHelper.getAbsolutePath() + "' " + REMOTE_HELPER
                    + " && chmod 755 " + REMOTE_HELPER, 20000);
            if (cp.code != 0) {
                throw new IOException("Failed to prepare helper: " + shortText(cp.out));
            }
            File localUnits = new File(getFilesDir(), "crunits");
            extractAsset("helpers/" + helperAbi + "/crunits", localUnits);
            // A stale helper may still be running from the previous service start; cp onto a running binary fails
            // (ETXTBSY), so terminate it first and remove the file (new inode).
            Root.su("P=$(cat " + UNITS_PID_FILE + " 2>/dev/null); case \"$P\" in ''|*[!0-9]*) P=;; esac; "
                    + "if [ -n \"$P\" ] && grep -q crt_crunits /proc/$P/cmdline 2>/dev/null; "
                    + "then kill -9 \"$P\" 2>/dev/null; fi; "
                    + "rm -f " + UNITS_PID_FILE + " " + REMOTE_UNITS, 5000);
            Root.Result up = Root.su("cp '" + localUnits.getAbsolutePath() + "' " + REMOTE_UNITS
                    + " && chmod 755 " + REMOTE_UNITS, 20000);
            if (up.code != 0) {
                Log.e(TAG, "Failed to install crunits: " + shortText(up.out));
            }
            File localCapture = new File(getFilesDir(), "crcapture");
            extractAsset("helpers/" + helperAbi + "/crcapture", localCapture);
            // Stop any stale capture helper before overwriting its binary (ETXTBSY).
            Root.su("P=$(cat " + PID_FILE + " 2>/dev/null); case \"$P\" in ''|*[!0-9]*) P=;; esac; "
                    + "if [ -n \"$P\" ] && grep -Eq 'crt_capture|crt_standalone_tcpdump|tcpdump' /proc/$P/cmdline 2>/dev/null; "
                    + "then kill -2 \"$P\" 2>/dev/null; fi; rm -f " + PID_FILE + " " + REMOTE_CAPTURE, 5000);
            Root.Result capCp = Root.su("cp '" + localCapture.getAbsolutePath() + "' " + REMOTE_CAPTURE
                    + " && chmod 755 " + REMOTE_CAPTURE, 20000);
            if (capCp.code != 0) {
                throw new IOException("Failed to prepare capture helper: " + shortText(capCp.out));
            }
            if (stopRequested) return;

            setStatus("Waiting for Clash Royale…", "Launch the game (main menu is fine).");
            int pid = 0;
            while (!stopRequested) {
                Root.Result pr = Root.su("pidof " + GAME_PACKAGE, 5000);
                String ps = pr.out.trim();
                if (!ps.isEmpty()) {
                    String first = ps.split("\\s+")[0];
                    try {
                        pid = Integer.parseInt(first);
                        break;
                    } catch (NumberFormatException ignored) {}
                }
                sleepQuiet(700);
            }
            if (stopRequested) return;

            setStatus("Looking for libg.so…", "Game PID " + pid);
            long base = 0;
            while (!stopRequested) {
                String maps = Root.su("cat /proc/" + pid + "/maps", 10000).out;
                base = findLibgBase(maps);
                if (base != 0) break;
                Root.Result pr = Root.su("pidof " + GAME_PACKAGE, 5000);
                String ps = pr.out.trim();
                if (!ps.isEmpty()) {
                    try {
                        int np = Integer.parseInt(ps.split("\\s+")[0]);
                        if (np != pid) pid = np;
                    } catch (NumberFormatException ignored) {}
                }
                sleepQuiet(500);
            }
            if (stopRequested) return;

            setStatus("Starting capture…", "libg.so @ 0x" + Long.toHexString(base));
            Log.i(TAG, "game pid=" + pid + " libg base=0x" + Long.toHexString(base)
                    + " vtable=0x" + Long.toHexString(base + VTABLE_OFFSET));
            // Bundled static crcapture helper writes pcap records immediately (no TPACKET_V3
            // block buffering), uses a kernel BPF filter for IPv4 TCP/UDP port 9339 and
            // raises its own priority; no external tcpdump/nice binary is required.
            double tcpdumpStartWall = System.currentTimeMillis() / 1000.0;
            String cmd = "echo $$ > " + PID_FILE + "; exec " + REMOTE_CAPTURE;
            ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
            pb.redirectErrorStream(false);
            Process proc = pb.start();
            tcpdumpProc = proc;
            drainStreamToLog(proc.getErrorStream(), "crcapture");
            final InputStream in = proc.getInputStream();
            final PcapStream pcap = new PcapStream();
            final ParsedQueue queue = new ParsedQueue();
            Thread reader = new Thread(() -> {
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY); } catch (Exception ignored) {}
                byte[] rbuf = new byte[65536];
                try (InputStream is = in) {
                    while (!stopRequested) {
                        int n = is.read(rbuf);
                        if (n < 0) break;
                        if (n == 0) continue;
                        List<PcapStream.Parsed> parsed = pcap.feed(rbuf, 0, n);
                        if (pcap.isReady()) queue.markReady();
                        if (!parsed.isEmpty()) queue.addAll(parsed);
                    }
                    queue.finish(null);
                } catch (IOException e) {
                    queue.finish(e);
                }
            }, "cr-pcap-reader");
            reader.setDaemon(true);
            reader.start();
            boolean captureReady = queue.waitReady(8000);
            if (stopRequested) return;
            if (!captureReady || !pcap.isReady()) {
                IOException ee = queue.error();
                throw ee != null ? ee : new IOException("crcapture produced no capture data (check root).");
            }

            setStatus("Loading encryption keys…", "Reading game memory snapshot (crpeek).");
            CipherSnapshot snap = null;
            Exception lastSnapErr = null;
            // When the game is restarting / still loading, the encryption objects in memory may
            // not be initialized yet (only zero placeholders are found). Never stop the service
            // because of that - tcpdump is already running and packets are queued, just keep
            // retrying the snapshot patiently (even with a new game PID).
            while (!stopRequested && snap == null) {
                try {
                    String ps = Root.su("pidof " + GAME_PACKAGE, 5000).out.trim();
                    if (ps.isEmpty()) {
                        setStatus("Waiting for Clash Royale…", "Launch the game (main menu is fine).");
                        sleepQuiet(700);
                        continue;
                    }
                    int curPid = Integer.parseInt(ps.split("\\s+")[0]);
                    if (curPid != pid) {
                        pid = curPid;
                        base = 0;
                    }
                    if (base == 0) {
                        String maps = Root.su("cat /proc/" + pid + "/maps", 10000).out;
                        base = findLibgBase(maps);
                        if (base == 0) { sleepQuiet(500); continue; }
                        Log.i(TAG, "game pid=" + pid + " libg base=0x" + Long.toHexString(base));
                    }
                    snap = snapshotCipherObjects(pid, base + VTABLE_OFFSET);
                } catch (Exception e) {
                    lastSnapErr = e;
                    setStatus("Loading encryption keys…", "Game is still loading, retrying…");
                    sleepQuiet(700);
                }
            }
            if (stopRequested) return;
            // Allow processing TCP/UDP packets captured between tcpdump start and the snapshot
            // (in case the game started a battle before the keys could be read).
            double cutoff = Math.min(snap.time, tcpdumpStartWall - 0.001);
            snap = new CipherSnapshot(snap.key, snap.clientSalt, snap.clientCounter,
                    snap.serverSalt, snap.serverCounter, cutoff);
            Log.i(TAG, "snapshot ok @ " + String.format(Locale.US, "%.3f", snap.time)
                    + " serverCounter=" + Long.toHexString(snap.serverCounter)
                    + " serverSalt=" + bytesHex(snap.serverSalt)
                    + (lastSnapErr != null ? " (after retry)" : ""));

            gamePid = pid;
            gameLibgBase = base;
            BattleTracker bt = new BattleTracker(snap);
            tcpReasm.clear();
            loggedBattleActive = false;
            final android.content.Context appCtx = getApplicationContext();
            bt.setEventListener((ev, ghostRemaining, ghostVisible) -> {
                if ("opp".equals(ev.side)) {
                    // Warm bitmap caches off the UI thread so the first ghost frame never decodes on main.
                    try {
                        CardIcons.getFormCard(appCtx, ev.cardId, ev.form);
                        if (!"Spell".equalsIgnoreCase(ev.type)) CardIcons.getCharacter(appCtx, ev.cardId);
                    } catch (Exception ignored) {
                    }
                }
                newEventFlag = true;
                if (DEBUG_EVENTS && Log.isLoggable(TAG, Log.DEBUG)) {
                    if ("opp".equals(ev.side)) {
                        Log.d(TAG, String.format(Locale.US,
                                "opp %d %s raw=(%d,%d) show=(%d,%d)%s tick=%d rem=%.2f vis=%s",
                                ev.cardId, ev.name, ev.rawX, ev.rawY, ev.x, ev.y,
                                ev.flipped ? " FLIP" : "", ev.tick, ghostRemaining, ghostVisible));
                    } else if ("you".equals(ev.side)) {
                        Log.d(TAG, "you " + ev.cardId + " " + ev.name + " raw=(" + ev.rawX + "," + ev.rawY
                                + ") tick=" + ev.tick);
                    }
                }
            });
            tracker = bt;
            setStatus("Waiting for battle start…", "Start a match in Clash Royale.");
            for (PcapStream.Parsed pp : queue.drain()) bt = handlePacket(pp, bt);
            pushStateNow(bt);

            while (!stopRequested) {
                PcapStream.Parsed pp;
                try {
                    pp = queue.take();
                } catch (InterruptedException e) {
                    if (stopRequested) return;
                    throw e;
                }
                if (pp == null) {
                    if (stopRequested) return;
                    IOException ee = queue.error();
                    if (ee != null) throw ee;
                    throw new IOException("crcapture exited (game may have been closed?).");
                }
                boolean wasActive = bt.isBattleActive();
                bt = handlePacket(pp, bt);
                boolean nowActive = bt.isBattleActive();
                if (newEventFlag || nowActive != wasActive) {
                    newEventFlag = false;
                    if (nowActive || wasActive) pushStateNow(bt);
                }
            }
    }

    private void pushLoop() {
        while (!stopRequested) {
            try {
                Thread.sleep(80);
            } catch (InterruptedException e) {
                break;
            }
            if (stopRequested) break;
            BattleTracker bt = tracker;
            if (bt == null) {
                if (!overlayClearedForStopped) {
                    overlayClearedForStopped = true;
                    Handler h = mainHandler;
                    if (h != null) h.post(this::clearOverlayOnSessionEnd);
                }
                stopUnitsHelper();
                continue;
            }
            overlayClearedForStopped = false;
            // When no battle is running, the overlay does not animate and needs no periodic redraw.
            if (!bt.isBattleActive()) {
                if (!hpClearedForInactive) {
                    hpClearedForInactive = true;
                    Handler h = mainHandler;
                    UnitHpOverlay o = unitHpOverlay;
                    if (h != null && o != null) h.post(o::clear);
                }
                // Outside a battle do not keep the memory-scanning HP helper running.
                stopUnitsHelper();
                continue;
            }
            hpClearedForInactive = false;
            syncUnitsHelper();
            double wallNow = System.currentTimeMillis() / 1000.0;
            if (bt.checkBattleStale(wallNow, 5.0)) {
                loggedBattleActive = false;
                Log.i(TAG, "battle ended (no messages for >5 s) - resetting state for the next match");
            }
            try {
                pushStateNow(bt);
            } catch (Exception ignored) {
            }
        }
    }

    private void clearOverlayOnSessionEnd() {
        if (deckView != null) deckView.clear();
        if (elixirView != null) elixirView.clear();
        ghostWindows.clear();
        if (ghostOverlayView != null) ghostOverlayView.setGhosts(Collections.<GhostView>emptyList());
        if (unitHpOverlay != null) unitHpOverlay.clear();
    }

    private void pushStateNow(BattleTracker bt) {
        if (stopRequested || bt == null) return;
        synchronized (pushLock) {
            if (tracker != bt) return;
            double now = System.currentTimeMillis() / 1000.0;
            TrackerState st = bt.getOverlayState(now);
            if (st.active && !loggedBattleActive) {
                loggedBattleActive = true;
                Log.i(TAG, "battle started: elapsed=" + st.battleElapsed + " turn=" + st.turn);
            } else if (!st.active) {
                loggedBattleActive = false;
            }
            if (st.active) {
                statusLine = "Battle running";
                detailLine = fmtTime(st.battleElapsed) + " · " + st.phaseName
                        + (st.warning != null ? " · " + st.warning : "");
            } else if (!"Error".equals(statusLine)) {
                statusLine = "Waiting for battle start…";
                detailLine = st.warning != null ? st.warning : "Start a match in Clash Royale.";
            }
            Handler h = mainHandler;
            if (h != null) {
                pendingOverlayState = st;
                if (!overlayPostQueued) {
                    overlayPostQueued = true;
                    h.post(this::drainOverlayState);
                }
            }
        }
    }

    private void drainOverlayState() {
        TrackerState st;
        synchronized (pushLock) {
            st = pendingOverlayState;
            pendingOverlayState = null;
            overlayPostQueued = false;
        }
        if (st != null) applyOverlayState(st);
    }

    private CipherSnapshot refreshSnapshot(double frameTs) {
        try {
            BattleTracker cur = tracker;
            byte[] oldKey = cur != null ? cur.getSnapshotKey() : null;
            int pid = 0;
            long base = 0;
            CipherSnapshot s = null;
            Exception lastErr = null;
            for (int attempt = 0; attempt < 8 && s == null; attempt++) {
                if (stopRequested) return null;
                try {
                    Root.Result pr = Root.su("pidof " + GAME_PACKAGE, 5000);
                    String ps = pr.out.trim();
                    if (ps.isEmpty()) { sleepQuiet(400); continue; }
                    int curPid = Integer.parseInt(ps.split("\\s+")[0]);
                    if (curPid != pid || base == 0) {
                        String maps = Root.su("cat /proc/" + curPid + "/maps", 10000).out;
                        long curBase = findLibgBase(maps);
                        if (curBase == 0) { sleepQuiet(400); continue; }
                        pid = curPid;
                        base = curBase;
                    }
                    s = snapshotCipherObjects(pid, base + VTABLE_OFFSET, oldKey);
                } catch (Exception e) {
                    lastErr = e;
                    sleepQuiet(400);
                }
            }
            if (s == null) {
                if (lastErr != null) Log.e(TAG, "refreshSnapshot", lastErr);
                return null;
            }
            gamePid = pid;
            gameLibgBase = base;
            double cutoff = Math.min(s.time, frameTs - 0.001);
            Log.i(TAG, "snapshot refreshed: pid=" + pid + " base=0x" + Long.toHexString(base)
                    + " counter=" + Long.toHexString(s.serverCounter));
            return new CipherSnapshot(s.key, s.clientSalt, s.clientCounter, s.serverSalt, s.serverCounter, cutoff);
        } catch (Exception e) {
            Log.e(TAG, "refreshSnapshot failed", e);
            return null;
        }
    }

    private BattleTracker handlePacket(PcapStream.Parsed pp, BattleTracker bt) {
        if (pp == null) return bt;
        // Use the packet capture timestamp from pcap (not processing time in the app) -
        // this eliminates jitter caused by scheduling/pipe buffering, so predictions
        // are neither delayed nor left lingering past the card spawn.
        double now = pp.ts;
        if (pp.tcp) {
            String key = pp.srcIp + ":" + pp.srcPort + ">" + pp.dstIp + ":" + pp.dstPort;
            if ((pp.tcpFlags & 0x02) != 0) { // SYN = new TCP connection, drop old reassembly state
                tcpReasm.remove(key);
                tcpReasm.remove(pp.dstIp + ":" + pp.dstPort + ">" + pp.srcIp + ":" + pp.srcPort);
            }
            if (pp.srcPort != UDP_SERVICE_PORT || pp.payload == null || pp.payload.length == 0) return bt;
            TcpFrameReassembler r = tcpReasm.get(key);
            if (r == null) {
                r = new TcpFrameReassembler();
                tcpReasm.put(key, r);
            }
            for (TcpFrameReassembler.Frame f : r.feed(pp.seq, pp.payload, pp.ts)) {
                if (f.msgid == BattleTracker.UDP_CONNECTION_INFO_MSGID) {
                    Log.i(TAG, "UdpConnectionInfo frame: len=" + f.data.length + " ts=" + f.ts);
                }
                boolean ok = bt.onServerTcpFrame(f.msgid, f.data, f.ts, now);
                if (!ok && !stopRequested) {
                    Log.i(TAG, "UdpConnectionInfo decrypt failed - refreshing key snapshot (new connection / next battle)…");
                    bt.resetForNextBattle();
                    CipherSnapshot fresh = refreshSnapshot(f.ts);
                    if (fresh != null) {
                        bt.adoptSnapshot(fresh);
                        loggedBattleActive = false;
                        newEventFlag = false;
                        boolean ok2 = bt.onServerTcpFrame(f.msgid, f.data, f.ts, now);
                        Log.i(TAG, "retry UdpConnectionInfo after new snapshot: " + ok2);
                    }
                }
            }
        } else {
            bt.onUdpPayload(pp.payload, pp.srcPort, pp.dstPort, now);
        }
        return bt;
    }

    private static long findLibgBase(String maps) {
        if (maps == null) return 0;
        long fallback = 0;
        for (String line : maps.split("\n")) {
            if (!line.contains("libg.so")) continue;
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 6) continue;
            try {
                long off = Long.parseLong(parts[2], 16);
                if (off != 0) continue;
                long start = Long.parseLong(parts[0].split("-")[0], 16);
                if (parts[1].contains("r-xp")) return start;
                if (fallback == 0) fallback = start;
            } catch (Exception ignored) {
            }
        }
        return fallback;
    }

    private boolean unitsWanted() {
        OverlayMetrics mm = metrics;
        BattleTracker bt = tracker;
        return !stopRequested && mm != null && mm.hpEnabled && bt != null && bt.isBattleActive()
                && gamePid > 0 && gameLibgBase != 0;
    }

    /** Reconcile the HP helper with the desired state; safe to call from any thread. */
    private void syncUnitsHelper() {
        synchronized (unitsLock) {
            if (unitsWanted()) startUnitsHelperLocked(gamePid, gameLibgBase);
            else stopUnitsHelperLocked();
        }
    }

    private void startUnitsHelperLocked(int pid, long libgBase) {
        if (unitsProc != null && unitsProc.isAlive() && unitsPid == pid && unitsBase == libgBase) return;
        stopUnitsHelperLocked();
        unitsPid = pid;
        unitsBase = libgBase;
        unitsPidFileDirty = true;
        final int gen = ++unitsGen;
        long healthVt = libgBase + HEALTH_VTABLE_OFFSET;
        try {
            String cmd = "echo $$ > " + UNITS_PID_FILE + "; exec " + REMOTE_UNITS + " " + pid
                    + " 180 " + Long.toHexString(healthVt) + " 2>/dev/null";
            ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
            pb.redirectErrorStream(false);
            Process p = pb.start();
            unitsProc = p;
            drainStream(p.getErrorStream());
            final InputStream in = p.getInputStream();
            Thread t = new Thread(() -> unitsReadLoop(in, gen), "cr-units-reader");
            t.setDaemon(true);
            t.start();
            Log.i(TAG, "units helper started: pid=" + pid + " healthVt=0x" + Long.toHexString(healthVt));
        } catch (Exception e) {
            unitsProc = null;
            unitsPid = 0;
            unitsBase = 0;
            unitsPidFileDirty = false;
            Log.e(TAG, "units helper start failed", e);
        }
    }

    private void stopUnitsHelperLocked() {
        Process p = unitsProc;
        boolean cleanPidFile = unitsPidFileDirty || p != null;
        unitsProc = null;
        unitsPid = 0;
        unitsBase = 0;
        unitsGen++;
        if (p != null) {
            try { p.destroy(); } catch (Exception ignored) {}
        }
        if (!cleanPidFile) return;
        unitsPidFileDirty = false;
        try {
            Root.su("P=$(cat " + UNITS_PID_FILE + " 2>/dev/null); case \"$P\" in ''|*[!0-9]*) P=;; esac; "
                    + "if [ -n \"$P\" ] && grep -q crt_crunits /proc/$P/cmdline 2>/dev/null; "
                    + "then kill -9 \"$P\" 2>/dev/null; fi; rm -f " + UNITS_PID_FILE, 2000);
        } catch (Exception ignored) {
        }
    }

    private void stopUnitsHelper() {
        synchronized (unitsLock) {
            stopUnitsHelperLocked();
        }
    }

    private void unitsReadLoop(InputStream in, int gen) {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in))) {
            List<UnitHpOverlay.UnitHp> cur = null;
            String line;
            while (!stopRequested && (line = br.readLine()) != null) {
                if (line.equals("B")) {
                    cur = new ArrayList<>();
                } else if (line.equals("E")) {
                    if (cur != null) {
                        final List<UnitHpOverlay.UnitHp> snap = cur;
                        cur = null;
                        Handler h = mainHandler;
                        UnitHpOverlay o = unitHpOverlay;
                        if (h != null && o != null) h.post(() -> {
                            if (stopRequested) return;
                            synchronized (unitsLock) {
                                if (gen != unitsGen) return;
                            }
                            BattleTracker tr = tracker;
                            if (tr == null || !tr.isBattleActive()) return;
                            if (metrics == null || !metrics.hpEnabled) return;
                            o.update(snap, tr.isFlipped180());
                        });
                    }
                } else if (line.startsWith("U ") && cur != null) {
                    String[] t = line.split(" ");
                    if (t.length >= 9) {
                        try {
                            UnitHpOverlay.UnitHp u = new UnitHpOverlay.UnitHp();
                            u.h = Long.parseUnsignedLong(t[1], 16);
                            u.owner = Long.parseUnsignedLong(t[2], 16);
                            u.cur = Integer.parseInt(t[3]);
                            u.max = Integer.parseInt(t[4]);
                            u.x = Integer.parseInt(t[5]);
                            u.y = Integer.parseInt(t[6]);
                            u.team = Integer.parseInt(t[7]);
                            u.level = Integer.parseInt(t[8]);
                            cur.add(u);
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (stopRequested) return;
        boolean current;
        synchronized (unitsLock) {
            current = (gen == unitsGen);
            if (current) {
                unitsProc = null;
                unitsPid = 0;
                unitsBase = 0;
                unitsGen++;
            }
        }
        if (current) {
            UnitHpOverlay o = unitHpOverlay;
            Handler h = mainHandler;
            if (o != null && h != null) h.post(o::clear);
        }
    }

    private CipherSnapshot snapshotCipherObjects(int pid, long vtable) throws Exception {
        return snapshotCipherObjects(pid, vtable, null);
    }

    private CipherSnapshot snapshotCipherObjects(int pid, long vtable, byte[] preferDifferentKey) throws Exception {
        Root.Result res = Root.su(REMOTE_HELPER + " " + pid + " 0x" + Long.toHexString(vtable), 30000);
        List<CipherObj> objs = new ArrayList<>();
        Double snapTime = null;
        for (String line : res.out.split("\n")) {
            String[] p = line.trim().split("\\s+");
            if (p.length == 0 || p[0].isEmpty()) continue;
            if ("OBJ".equals(p[0]) && p.length >= 5) {
                try {
                    byte[] key = Crypto.hexToBytes(p[2]);
                    byte[] nonce = Crypto.hexToBytes(p[3]);
                    long ctr = Long.parseUnsignedLong(p[4], 16);
                    if (key.length == 32 && nonce.length == 24) {
                        boolean keyZero = true;
                        for (byte b : key) if (b != 0) { keyZero = false; break; }
                        boolean saltZero = true;
                        for (int k = 8; k < 24; k++) if (nonce[k] != 0) { saltZero = false; break; }
                        if (keyZero || saltZero) continue;
                        CipherObj o = new CipherObj();
                        o.addr = Long.parseUnsignedLong(p[1].startsWith("0x") ? p[1].substring(2) : p[1], 16);
                        o.key = key;
                        o.nonce = nonce;
                        o.ctr = ctr;
                        objs.add(o);
                    }
                } catch (Exception ignored) {}
            } else if ("TIME".equals(p[0]) && p.length >= 2) {
                try { snapTime = Double.parseDouble(p[1]); } catch (Exception ignored) {}
            }
        }
        if (snapTime == null) snapTime = System.currentTimeMillis() / 1000.0;
        if (objs.size() < 2) {
            throw new IOException("cipher objects are not initialized yet (code " + res.code
                    + ": " + shortText(res.out) + ")");
        }
        CipherObj client = null, server = null;
        // When recovering after a new connection, old objects may remain in memory for a while -
        // first try the pair with a different key than the previous snapshot had.
        int passes = (preferDifferentKey != null) ? 2 : 1;
        for (int pass = 0; pass < passes && client == null; pass++) {
            outer:
            for (int i = 0; i < objs.size(); i++) {
                for (int j = i + 1; j < objs.size(); j++) {
                    CipherObj a = objs.get(i), b = objs.get(j);
                    if (!Arrays.equals(a.key, b.key)) continue;
                    if (pass == 0 && preferDifferentKey != null && Arrays.equals(a.key, preferDifferentKey)) continue;
                    int p1 = a.nonce[0] & 1, p2 = b.nonce[0] & 1;
                    if (p1 == p2) continue;
                    if (p1 == 0) { client = a; server = b; }
                    else { client = b; server = a; }
                    break outer;
                }
            }
        }
        if (client == null) {
            for (CipherObj o : objs) {
                if ((o.nonce[0] & 1) == 0 && client == null) client = o;
                if ((o.nonce[0] & 1) == 1 && server == null) server = o;
            }
            if (client == null || server == null || client == server) {
                client = objs.get(0);
                server = objs.get(1);
            }
        }
        if (!Arrays.equals(client.key, server.key)) {
            throw new IOException("cipher objects do not share the same key");
        }
        return new CipherSnapshot(
                client.key,
                Arrays.copyOfRange(client.nonce, 8, 24),
                client.ctr,
                Arrays.copyOfRange(server.nonce, 8, 24),
                server.ctr,
                snapTime);
    }

    private void extractAsset(String name, File out) throws IOException {
        try (InputStream in = getAssets().open(name);
             FileOutputStream fo = new FileOutputStream(out)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) >= 0) fo.write(b, 0, n);
        }
        out.setReadable(true, false);
        out.setExecutable(true, false);
    }

    private synchronized void cleanupTcpdump() {
        Process p = tcpdumpProc;
        tcpdumpProc = null;
        if (p != null) {
            try { p.destroy(); } catch (Exception ignored) {}
        }
        try {
            Root.su("if [ -f " + PID_FILE + " ]; then P=$(cat " + PID_FILE
                    + " 2>/dev/null); case \"$P\" in ''|*[!0-9]*) P=;; esac; "
                    + "if [ -n \"$P\" ] && grep -Eq 'crt_capture|crt_standalone_tcpdump|tcpdump' /proc/$P/cmdline 2>/dev/null; "
                    + "then kill -2 \"$P\" 2>/dev/null; fi; rm -f " + PID_FILE + "; fi", 3000);
        } catch (Exception ignored) {
        }
    }

    private static void drainStreamToLog(InputStream in, String name) {
        if (in == null) return;
        Thread t = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in))) {
                String line;
                int lines = 0;
                while ((line = br.readLine()) != null) {
                    if (lines++ < 20) Log.w(TAG, name + ": " + line);
                }
            } catch (Exception ignored) {}
        }, "cr-drain-log");
        t.setDaemon(true);
        t.start();
    }

    private static void drainStream(InputStream in) {
        if (in == null) return;
        Thread t = new Thread(() -> {
            try (InputStream is = in) {
                byte[] b = new byte[1024];
                while (is.read(b) >= 0) { /* discard */ }
            } catch (Exception ignored) {}
        }, "cr-drain");
        t.setDaemon(true);
        t.start();
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private static String bytesHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xFF));
        return sb.toString();
    }

    private static String shortText(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ').replace('\r', ' ').trim();
        if (s.length() > 160) s = s.substring(0, 160) + "…";
        return s;
    }

    private static String fmtTime(double t) {
        if (t < 0) t = 0;
        int sec = (int) Math.floor(t);
        int m = sec / 60;
        double s = t - m * 60;
        return String.format(Locale.US, "%d:%04.1f", m, s);
    }
}
