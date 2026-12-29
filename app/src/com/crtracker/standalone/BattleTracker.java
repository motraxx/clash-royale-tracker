package com.crtracker.standalone;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class CipherSnapshot {
    final byte[] key;
    final byte[] clientSalt;
    final long clientCounter;
    final byte[] serverSalt;
    final long serverCounter;
    final double time;

    CipherSnapshot(byte[] key, byte[] clientSalt, long clientCounter,
                   byte[] serverSalt, long serverCounter, double time) {
        this.key = key;
        this.clientSalt = clientSalt;
        this.clientCounter = clientCounter;
        this.serverSalt = serverSalt;
        this.serverCounter = serverCounter;
        this.time = time;
    }
}

final class TrackerEvent {
    String side;
    double t;
    int cardId;
    String name;
    Integer cost;
    int x, y;
    int tick;
    int slot;
    int sender;
    String type;
    int form; // 1 = Evolution, 2 = Hero (evolutionLevel bitfield in the descriptor)
    int rawX, rawY;
    boolean flipped;

    TrackerEvent copy() {
        TrackerEvent e = new TrackerEvent();
        e.side = side; e.t = t; e.cardId = cardId; e.name = name; e.cost = cost;
        e.x = x; e.y = y; e.tick = tick; e.slot = slot; e.sender = sender; e.type = type;
        e.form = form;
        e.rawX = rawX;
        e.rawY = rawY;
        e.flipped = flipped;
        return e;
    }
}

final class TrackerState {
    boolean active;
    String status;
    String warning;
    double battleElapsed;
    String phaseName;
    double phaseMult;
    int turn;
    Integer ownId;
    Integer oppId;
    double ownElixir;
    double oppElixir;
    int ownCostSum;
    int oppCostSum;
    List<TrackerEvent> events = new ArrayList<>();
    List<Integer> oppDeck = new ArrayList<>();
    List<Integer> oppDeckForms = new ArrayList<>();
    List<Integer> oppQueue = new ArrayList<>();
    int seqC2s;
    int seqS2c;
}

/** Pure Java port of the battle tracker (no Android dependencies). */
final class BattleTracker {
    static final int TCPDUMP_PORT = 9339;
    static final int UDP_CONNECTION_INFO_MSGID = 22160;
    static final int CLIENT_BATTLE_MSGID = 16866;
    static final int SERVER_BATTLE_MSGID = 25422;
    static final int CARD_PLAY_COMMAND_TYPE = 153;
    static final byte[] STATIC_RC4_KEY =
            "fhsd6f86f67rt8fw78fw789we78r9789wer6re".getBytes(StandardCharsets.US_ASCII);

    // Time the overlay keeps drawing a prediction after a command is received (must match the overlay ghost duration).
    static final double GHOST_DURATION = 1.55;
    private static final double MAX_GHOST_REMAINING = 1.40;
    // Minimum ghost visibility time so the player can register it even if the server sends
    // the command later within a heartbeat interval (usually only ~0.5 s remains until spawn).
    private static final double MIN_GHOST_VISIBLE = 0.90;
    private static final double MIN_GHOST_REMAINING = 0.05;
    private static final double TICK_SECONDS = 0.05; // 20 Hz
    private static final double DEPLOY_DELAY = 1.0; // approximate card deploy time (20 ticks)

    interface EventListener {
        void onEvent(TrackerEvent ev, double ghostRemaining, boolean ghostVisible);
    }

    private static final class PendingRec {
        final int msgid;
        final byte[] body;
        final double ts;
        PendingRec(int msgid, byte[] body, double ts) { this.msgid = msgid; this.body = body; this.ts = ts; }
    }

    private static final class UdpBuf {
        final byte[] payload;
        final int sp, dp;
        final double ts;
        UdpBuf(byte[] payload, int sp, int dp, double ts) {
            this.payload = payload; this.sp = sp; this.dp = dp; this.ts = ts;
        }
    }

    private static final class VReader {
        final byte[] d;
        int pos;
        VReader(byte[] d, int pos) { this.d = d; this.pos = pos; }

        int readVInt() {
            if (pos >= d.length) throw new IllegalArgumentException("VInt out of bounds");
            int b = d[pos++] & 0xFF;
            int sign = (b >>> 6) & 1;
            int i = b & 0x3F;
            int offset = 6;
            int cur = b;
            int j = 0;
            while (j < 4 && (cur & 0x80) != 0) {
                if (pos >= d.length) throw new IllegalArgumentException("VInt truncated");
                cur = d[pos++] & 0xFF;
                i |= (cur & 0x7F) << offset;
                offset += 7;
                j++;
            }
            if ((cur & 0x80) != 0) return -1;
            if (sign == 1 && offset < 32) i |= (0xFFFFFFFF << offset);
            return i;
        }
    }

    CipherSnapshot snapshot;
    final Object lock = new Object();

    private int serverTcpFramesPost = 0;
    private long serverCounterCorrection = 0;
    boolean battleActive = false;
    String status = "Waiting for battle start…";
    String warning = null;

    private byte[] nonceStr = null;
    private byte[] sessionId = null;
    private double battleStartWall = 0.0;
    private double lastBattleMsgTs = 0.0;
    int battleTurn = 0;
    Integer ownId = null;
    Integer oppId = null;
    final ElixirModel ownElixir = new ElixirModel();
    final ElixirModel oppElixir = new ElixirModel();
    final List<TrackerEvent> events = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final int[] seqExpected = {1, 1}; // 0 = c2s, 1 = s2c
    @SuppressWarnings("unchecked")
    private final Map<Integer, PendingRec>[] pending = new Map[] {new HashMap<>(), new HashMap<>()};
    private final Crypto.RC4Stream[] rc4 = new Crypto.RC4Stream[2];
    private final Crypto.SecretBoxOpener opener = new Crypto.SecretBoxOpener();
    private static final byte[] EMPTY = new byte[0];
    private final ArrayDeque<UdpBuf> preBattleUdp = new ArrayDeque<>();
    private boolean midBattleWarned = false;
    private int dbgRecords = 0;
    private int dbgCmdLogs = 0;
    private int dbgHeartbeats = 0;
    private int dbgSrvCmdLogs = 0;
    private double elixirStartDelay = 0.0;
    private boolean elixirStartSet = false;

    // Mapping of game tick (20 Hz) to battle wall-clock time, calibrated from our outgoing messages.
    private final ArrayDeque<Double> tickOffsetSamples = new ArrayDeque<>();
    private double tickOffset = 0.0;
    private boolean tickOffsetValid = false;
    private int ownCostSum = 0;
    private int oppCostSum = 0;
    private final java.util.LinkedHashSet<Integer> oppDeckOrder = new java.util.LinkedHashSet<>();
    private final Map<Integer, Integer> oppCardForms = new HashMap<>();
    private final ArrayDeque<Integer> oppQueue = new ArrayDeque<>();
    // Orientation of the opponent's global coordinates relative to our view:
    // in some matches the camera is rotated 180° (the opponent is at the bottom
    // in the global frame) and their commands must be rotated before rendering (x'=18000-x, y'=32000-y).
    private int oppIdentityVotes = 0;
    private int oppFlipVotes = 0;
    private boolean oppFlip180 = false;
    private boolean ownOrientationKnown = false;
    private EventListener eventListener = null;

    BattleTracker(CipherSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    void setEventListener(EventListener listener) {
        synchronized (lock) {
            eventListener = listener;
        }
    }

    boolean isFlipped180() {
        synchronized (lock) {
            return oppFlip180;
        }
    }

    boolean isBattleActive() {
        synchronized (lock) {
            return battleActive;
        }
    }

    byte[] getSnapshotKey() {
        synchronized (lock) {
            return snapshot.key;
        }
    }

    /** When no battle message arrives for a long time, the battle has ended - clear state for the next match. */
    boolean checkBattleStale(double now, double timeout) {
        synchronized (lock) {
            if (!battleActive) return false;
            if (lastBattleMsgTs > 0.0 && now - lastBattleMsgTs > timeout) {
                resetBattleStateLocked();
                return true;
            }
            return false;
        }
    }

    private void updateTickOffset(int tick, double now) {
        if (tick <= 0) return;
        double elapsed = elapsed(now);
        double sample = elapsed - tick * TICK_SECONDS;
        if (sample < -10.0 || sample > 10.0) return;
        tickOffsetSamples.addLast(sample);
        while (tickOffsetSamples.size() > 12) tickOffsetSamples.pollFirst();
        double[] arr = new double[tickOffsetSamples.size()];
        int i = 0;
        for (double v : tickOffsetSamples) arr[i++] = v;
        Arrays.sort(arr);
        tickOffset = arr[arr.length / 2];
        tickOffsetValid = true;
    }

    // ---- TCP: UdpConnectionInfo ----
    /** Returns false if UdpConnectionInfo could not be decrypted (a fresh key snapshot is needed). */
    boolean onServerTcpFrame(int msgid, byte[] payload, double frameTs, double now) {
        if (frameTs <= snapshot.time) return true;
        synchronized (lock) {
            serverTcpFramesPost++;
            if (msgid != UDP_CONNECTION_INFO_MSGID) return true;
            long baseCounter = snapshot.serverCounter + 2L * serverTcpFramesPost + serverCounterCorrection;
            byte[] pt = null;
            long usedCounter = 0;
            boolean found = false;
            byte[] nonce = new byte[24];
            int totalCandidates = 1 + 512;
            long[] candidates = new long[totalCandidates];
            int ci = 0;
            candidates[ci++] = baseCounter;
            for (int d = 1; d <= 256; d++) {
                candidates[ci++] = baseCounter - 2L * d;
                candidates[ci++] = baseCounter + 2L * d;
            }
            for (int k = 0; k < ci; k++) {
                long cand = candidates[k];
                Crypto.putLe64(nonce, 0, cand);
                System.arraycopy(snapshot.serverSalt, 0, nonce, 8, 16);
                byte[] dec = opener.open(snapshot.key, nonce, payload);
                if (dec != null) {
                    pt = dec;
                    usedCounter = cand;
                    found = true;
                    break;
                }
            }
            if (!found) {
                android.util.Log.i("CRTracker", "UdpConnectionInfo decrypt failed: base="
                        + Long.toHexString(baseCounter) + " snap=" + Long.toHexString(snapshot.serverCounter)
                        + " post=" + serverTcpFramesPost);
                warning = "Failed to decrypt UdpConnectionInfo (nonce mismatch).";
                return false;
            }
            serverCounterCorrection += usedCounter - baseCounter;
            byte[] ns = extractNonceString(pt);
            if (ns == null) {
                android.util.Log.i("CRTracker", "UdpConnectionInfo nonce parse failed, ptLen=" + pt.length);
                warning = "UdpConnectionInfo has an unexpected nonce format.";
                return false;
            }
            android.util.Log.i("CRTracker", "UdpConnectionInfo decrypt OK, startBattle");
            startBattleLocked(ns, now);
            return true;
        }
    }

    /** Clears battle state (e.g., on a new connection / second battle) but keeps the snapshot. */
    void resetForNextBattle() {
        synchronized (lock) {
            resetBattleStateLocked();
        }
    }

    /** New encryption object snapshot (new TCP connection / new keys between matches). */
    void adoptSnapshot(CipherSnapshot fresh) {
        synchronized (lock) {
            snapshot = fresh;
            serverTcpFramesPost = 0;
            serverCounterCorrection = 0;
            resetBattleStateLocked();
        }
    }

    private void resetBattleStateLocked() {
        battleActive = false;
        status = "Waiting for battle start…";
        warning = null;
        midBattleWarned = false;
        dbgRecords = 0; dbgCmdLogs = 0; dbgHeartbeats = 0; dbgSrvCmdLogs = 0;
        elixirStartDelay = 0.0; elixirStartSet = false;
        nonceStr = null;
        sessionId = null;
        battleStartWall = 0.0;
        lastBattleMsgTs = 0.0;
        battleTurn = 0;
        ownId = null;
        oppId = null;
        ownElixir.reset();
        oppElixir.reset();
        events.clear();
        seen.clear();
        seqExpected[0] = 1;
        seqExpected[1] = 1;
        pending[0].clear();
        pending[1].clear();
        rc4[0] = null;
        rc4[1] = null;
        preBattleUdp.clear();
        tickOffsetSamples.clear();
        tickOffset = 0.0;
        tickOffsetValid = false;
        ownCostSum = 0;
        oppCostSum = 0;
        oppDeckOrder.clear();
        oppCardForms.clear();
        oppQueue.clear();
        oppIdentityVotes = 0;
        oppFlipVotes = 0;
        oppFlip180 = false;
        ownOrientationKnown = false;
    }

    private static byte[] extractNonceString(byte[] pt) {
        if (pt == null || pt.length < 8) return null;
        int ln = ((pt[0] & 0xFF) << 24) | ((pt[1] & 0xFF) << 16) | ((pt[2] & 0xFF) << 8) | (pt[3] & 0xFF);
        if (ln >= 8 && ln <= 200 && 4 + ln <= pt.length) {
            byte[] s = Arrays.copyOfRange(pt, 4, 4 + ln);
            boolean ok = true;
            for (byte b : s) {
                int c = b & 0xFF;
                if (c < 32 || c >= 127) { ok = false; break; }
            }
            if (ok) {
                try {
                    Base64.getDecoder().decode(s);
                    return s;
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return null;
    }

    private void startBattleLocked(byte[] nonceStr, double now) {
        battleActive = true;
        status = "Battle running";
        warning = null;
        midBattleWarned = false;
        this.nonceStr = nonceStr;
        sessionId = null;
        battleStartWall = now;
        lastBattleMsgTs = now;
        battleTurn = 0;
        ownId = null;
        oppId = null;
        ownElixir.reset();
        oppElixir.reset();
        events.clear();
        seen.clear();
        seqExpected[0] = 1;
        seqExpected[1] = 1;
        pending[0].clear();
        pending[1].clear();
        tickOffsetSamples.clear();
        tickOffset = 0.0;
        tickOffsetValid = false;
        ownCostSum = 0;
        oppCostSum = 0;
        oppDeckOrder.clear();
        oppCardForms.clear();
        oppQueue.clear();
        oppIdentityVotes = 0;
        oppFlipVotes = 0;
        oppFlip180 = false;
        ownOrientationKnown = false;
        byte[] key = new byte[STATIC_RC4_KEY.length + nonceStr.length];
        System.arraycopy(STATIC_RC4_KEY, 0, key, 0, STATIC_RC4_KEY.length);
        System.arraycopy(nonceStr, 0, key, STATIC_RC4_KEY.length, nonceStr.length);
        rc4[0] = new Crypto.RC4Stream(key, key.length);
        rc4[1] = new Crypto.RC4Stream(key, key.length);
        List<UdpBuf> buffered = new ArrayList<>(preBattleUdp);
        preBattleUdp.clear();
        int usedPre = 0;
        if (!buffered.isEmpty()) {
            android.util.Log.i("CRTracker", "startBattle preBattleUdp size=" + buffered.size()
                    + " now=" + String.format(java.util.Locale.US, "%.3f", now)
                    + " firstTs=" + String.format(java.util.Locale.US, "%.3f", buffered.get(0).ts)
                    + " lastTs=" + String.format(java.util.Locale.US, "%.3f", buffered.get(buffered.size()-1).ts));
        }
        for (UdpBuf ub : buffered) {
            if (ub.ts >= now - 0.75) {
                usedPre++;
                processUdpPayloadLocked(ub.payload, ub.sp, ub.dp, ub.ts);
            }
        }
        if (!buffered.isEmpty()) {
            android.util.Log.i("CRTracker", "startBattle used preBattleUdp=" + usedPre);
        }
    }

    // ---- UDP transport ----
    void onUdpPayload(byte[] payload, int srcPort, int dstPort, double now) {
        synchronized (lock) {
            if (!battleActive) {
                if (preBattleUdp.size() >= 300) preBattleUdp.pollFirst();
                preBattleUdp.addLast(new UdpBuf(payload, srcPort, dstPort, now));
                return;
            }
            processUdpPayloadLocked(payload, srcPort, dstPort, now);
        }
    }

    private void processUdpPayloadLocked(byte[] payload, int srcPort, int dstPort, double now) {
        if (payload == null || payload.length < 8) return;
        int direction;
        if (dstPort == TCPDUMP_PORT) direction = 0;
        else if (srcPort == TCPDUMP_PORT) direction = 1;
        else return;
        byte[] sid = Arrays.copyOfRange(payload, 0, 8);
        if (sessionId == null) {
            sessionId = sid;
        } else if (!Arrays.equals(sid, sessionId)) {
            return;
        }
        if (payload.length <= 8) return;
        byte[] b = Arrays.copyOfRange(payload, 8, payload.length);
        int typ = b[0] & 0xFF;
        if (typ == 0x00) {
            if (b.length < 2) return;
            VReader r = new VReader(b, 1);
            int count, p;
            try {
                count = r.readVInt();
                p = r.pos;
            } catch (Exception e) {
                return;
            }
            if (count < 0 || count > 16) return;
            for (int i = 0; i < count; i++) {
                if (p + 2 > b.length) return;
                int seq = ((b[p] & 0xFF) << 8) | (b[p + 1] & 0xFF);
                p += 2;
                int msgid, length;
                try {
                    r.pos = p;
                    msgid = r.readVInt();
                    length = r.readVInt();
                    p = r.pos;
                } catch (Exception e) {
                    return;
                }
                if (length < 0 || p + length > b.length) return;
                byte[] body = Arrays.copyOfRange(b, p, p + length);
                p += length;
                enqueueRecordLocked(direction, seq, msgid, body, now);
            }
        }
        // ignore 0x01 ack, 0x7d/0x7e probe
    }

    private void enqueueRecordLocked(int direction, int seq, int msgid, byte[] body, double now) {
        int expected = seqExpected[direction];
        if (seq != expected && dbgRecords < 60) {
            android.util.Log.i("CRTracker", "enqueue seq=" + seq + " expected=" + expected + " dir=" + direction
                    + " msgid=" + msgid + " len=" + body.length);
            dbgRecords++;
        }
        if (seq < expected) return;
        Map<Integer, PendingRec> pend = pending[direction];
        if (!pend.containsKey(seq)) {
            pend.put(seq, new PendingRec(msgid, body, now));
        }
        drainRecordsLocked(direction, now);
        if (!midBattleWarned && battleActive && expected == 1 && !pend.isEmpty()) {
            int minSeq = Collections.min(pend.keySet());
            if (minSeq > 1) {
                double oldest = Double.MAX_VALUE;
                for (PendingRec rec : pend.values()) oldest = Math.min(oldest, rec.ts);
                if (now - oldest > 1.5) {
                    midBattleWarned = true;
                    warning = "Traffic captured only from sequence " + minSeq
                            + " - start the tracker before the battle begins (not mid-battle).";
                }
            }
        }
    }

    private void drainRecordsLocked(int direction, double now) {
        Map<Integer, PendingRec> pend = pending[direction];
        while (true) {
            int exp = seqExpected[direction];
            PendingRec rec = pend.remove(exp);
            if (rec == null) break;
            Crypto.RC4Stream stream = rc4[direction];
            byte[] pt;
            if (rec.body.length > 0 && stream != null) {
                stream.cryptInPlace(rec.body, 0, rec.body.length);
                pt = rec.body;
            } else {
                pt = EMPTY;
            }
            handleDecryptedMessageLocked(direction, rec.msgid, pt, exp, rec.ts);
            seqExpected[direction] = exp + 1;
        }
    }

    private void handleDecryptedMessageLocked(int direction, int msgid, byte[] pt, int seq, double now) {
        lastBattleMsgTs = now;
        if (direction == 0) {
            if (msgid == CLIENT_BATTLE_MSGID) parseSectorCommandLocked(pt, seq, now);
        } else {
            if (msgid == SERVER_BATTLE_MSGID) parseSectorHeartbeatLocked(pt, seq, now);
        }
    }

    private double elapsed(double now) {
        return Math.max(0.0, now - battleStartWall);
    }

    private void parseSectorCommandLocked(byte[] pt, int seq, double now) {
        VReader r = new VReader(pt, 0);
        int tick, count, p;
        try {
            r.readVInt(); // checksum
            tick = r.readVInt();
            count = r.readVInt();
            p = r.pos;
        } catch (Exception e) {
            return;
        }
        updateTickOffset(tick, now);
        if (count < 0 || count > 128) return;
        parseCommandListLocked(pt, p, count, false, seq, now);
    }

    private void parseSectorHeartbeatLocked(byte[] pt, int seq, double now) {
        VReader r = new VReader(pt, 0);
        int turn, count, p;
        try {
            turn = r.readVInt();
            r.readVInt(); // checksum
            count = r.readVInt();
            p = r.pos;
        } catch (Exception e) {
            return;
        }
        battleTurn = turn;
        if (count < 0 || count > 128) return;
        parseCommandListLocked(pt, p, count, true, seq, now);
    }

    private void parseCommandListLocked(byte[] pt, int p, int count, boolean isServer, int seq, double now) {
        VReader r = new VReader(pt, p);
        for (int i = 0; i < count; i++) {
            int cmdType;
            try {
                cmdType = r.readVInt();
            } catch (Exception e) {
                return;
            }
            if (cmdType != CARD_PLAY_COMMAND_TYPE) {
                if (dbgCmdLogs < 10) {
                    android.util.Log.i("CRTracker", "non-card cmdType=" + cmdType + " i=" + i + "/" + count
                            + " server=" + isServer + " seq=" + seq);
                    dbgCmdLogs++;
                }
                return;
            }
            int cmdTick, f1, f2, sender, slot, f3, f4, y, x;
            try {
                cmdTick = r.readVInt();
                f1 = r.readVInt();
                f2 = r.readVInt();
                sender = r.readVInt();
                slot = r.readVInt();
                f3 = r.readVInt();
                f4 = r.readVInt();
                y = r.readVInt();
                x = r.readVInt();
            } catch (Exception e) {
                return;
            }
            if (r.pos + 12 > pt.length) return;
            int cardId = ((pt[r.pos] & 0xFF) << 24) | ((pt[r.pos + 1] & 0xFF) << 16)
                    | ((pt[r.pos + 2] & 0xFF) << 8) | (pt[r.pos + 3] & 0xFF);
            // 8B descriptor = 4 zero bytes + 4B packed item (big-endian):
            // bits 0..3 = form (0 base, 1 Evolution, 2 Hero), bits 10..16 = level,
            // bits 17..18 = cosmetic/star, bits 28..31 = elixir cost.
            int item = ((pt[r.pos + 8] & 0xFF) << 24) | ((pt[r.pos + 9] & 0xFF) << 16)
                    | ((pt[r.pos + 10] & 0xFF) << 8) | (pt[r.pos + 11] & 0xFF);
            int form = item & 0x0F;
            if (form == 3) form = 2; // both forms available -> display as Hero variant
            int costField = (item >>> 28) & 0x0F;
            r.pos += 12;
            if (!isServer) {
                if (ownId == null) ownId = sender;
                addEventLocked("you", now, cardId, x, y, cmdTick, slot, sender, seq, true, form, costField);
            } else {
                boolean isOwn;
                if (ownId != null) isOwn = (sender == ownId);
                else isOwn = false; // before our first card, an echo of our own command cannot arrive
                if (dbgSrvCmdLogs < 16) {
                    android.util.Log.i("CRTracker", "srv card id=" + cardId + " sender=" + sender
                            + " slot=" + slot + " ownId=" + ownId + " own=" + isOwn + " tick=" + cmdTick
                            + " now=" + String.format(java.util.Locale.US, "%.3f", now));
                    dbgSrvCmdLogs++;
                }
                if (isOwn) continue;
                if (oppId == null) oppId = sender;
                addEventLocked("opp", now, cardId, x, y, cmdTick, slot, sender, seq, true, form, costField);
            }
        }
    }

    private void addEventLocked(String side, double now, int cardId, int x, int y,
                                int tick, int slot, int sender, int seq, boolean applyElixir,
                                int form, int costField) {
        String key = side + "|" + sender + "|" + tick + "|" + cardId + "|" + x + "|" + y + "|" + form;
        if (seen.contains(key)) return;
        seen.add(key);
        String name = CardsData.name(cardId);
        String cardType = CardsData.type(cardId);
        Integer cost = costField > 0 ? Integer.valueOf(costField) : CardsData.cost(cardId);
        int rawX = x;
        int rawY = y;
        boolean flipped = false;
        boolean anySide = (cardId == 26000032 || cardId == 27000013); // Miner, Goblin Drill
        boolean normalUnit = ("Troop".equalsIgnoreCase(cardType) || "Building".equalsIgnoreCase(cardType))
                && !anySide;
        if (side.equals("you")) {
            // Our normal unit is always on our visual bottom half.
            // In global coordinates this means: y > 16000 = normal camera,
            // y < 16000 = camera rotated 180° (the opponent is at the bottom in the global frame).
            if (normalUnit && !ownOrientationKnown && rawY > 0 && rawY < 32000) {
                ownOrientationKnown = true;
                boolean newFlip = rawY < 16000;
                if (newFlip != oppFlip180) {
                    oppFlip180 = newFlip;
                    android.util.Log.i("CRTracker", "opp orientation (own unit): "
                            + (oppFlip180 ? "FLIP 180" : "identity") + " ownY=" + rawY);
                }
            }
        } else if (side.equals("opp")) {
            if (!ownOrientationKnown && normalUnit && rawY > 0 && rawY < 32000) {
                if (rawY > 16000) oppFlipVotes++;
                else oppIdentityVotes++;
                // Keep the current orientation on a tie instead of oscillating back and forth
                // during the first few opponent placements.
                boolean newFlip = oppFlip180;
                if (oppFlipVotes > oppIdentityVotes) newFlip = true;
                else if (oppIdentityVotes > oppFlipVotes) newFlip = false;
                if (newFlip != oppFlip180) {
                    oppFlip180 = newFlip;
                    android.util.Log.i("CRTracker", "opp orientation: " + (oppFlip180 ? "FLIP 180" : "identity")
                            + " (identity=" + oppIdentityVotes + " flip=" + oppFlipVotes + ")");
                }
            }
            if (oppFlip180) {
                x = 18000 - x;
                y = 32000 - y;
                if (x < 0) x = 0;
                if (x > 18000) x = 18000;
                if (y < 0) y = 0;
                if (y > 32000) y = 32000;
                flipped = true;
            }
        }
        double elapsed = elapsed(now);
        double elixirElapsed = elapsed;
        ElixirModel model = side.equals("you") ? ownElixir : oppElixir;
        model.update(elixirElapsed);
        if (applyElixir && cost != null) model.spend(elixirElapsed, cost);
        if (cost != null) {
            if (side.equals("you")) ownCostSum += cost;
            else if (side.equals("opp")) oppCostSum += cost;
        }
        if (side.equals("opp")) {
            if (oppDeckOrder.size() < 8 || oppDeckOrder.contains(cardId)) {
                oppDeckOrder.add(cardId);
            }
            if (form != 0) oppCardForms.put(cardId, form);
            else oppCardForms.putIfAbsent(cardId, 0);
            oppQueue.addLast(cardId);
            while (oppQueue.size() > 4) oppQueue.pollFirst();
        }
        double ghostRemaining = 0.0;
        boolean ghostVisible = false;
        double eventT = elapsed;
        if (side.equals("opp")) {
            if (tickOffsetValid && tick > 0) {
                double predicted = tickOffset + tick * TICK_SECONDS + DEPLOY_DELAY;
                double rem = predicted - elapsed;
                if (rem > MIN_GHOST_REMAINING) {
                    ghostRemaining = Math.min(MAX_GHOST_REMAINING, Math.min(GHOST_DURATION, rem));
                    ghostVisible = true;
                }
            } else {
                ghostRemaining = Math.min(MAX_GHOST_REMAINING, 1.05);
                ghostVisible = true;
            }
            if (ghostVisible && ghostRemaining < MIN_GHOST_VISIBLE) {
                ghostRemaining = MIN_GHOST_VISIBLE;
            }
            if (ghostVisible) {
                // The overlay computes age = battle_elapsed - ev.t and remaining = GHOST_DURATION - age.
                eventT = elapsed + ghostRemaining - GHOST_DURATION;
            } else {
                // According to the tick, the card is already past spawn - the ghost must not be shown at all.
                eventT = elapsed - GHOST_DURATION - 0.01;
            }
        }
        TrackerEvent ev = new TrackerEvent();
        ev.side = side;
        ev.t = eventT;
        ev.cardId = cardId;
        ev.name = name;
        ev.cost = cost;
        ev.x = x;
        ev.y = y;
        ev.tick = tick;
        ev.slot = slot;
        ev.sender = sender;
        ev.type = cardType;
        ev.form = form;
        ev.rawX = rawX;
        ev.rawY = rawY;
        ev.flipped = flipped;
        events.add(ev);
        EventListener listener = eventListener;
        if (listener != null) {
            try {
                listener.onEvent(ev, ghostRemaining, ghostVisible);
            } catch (Exception ignored) {
            }
        }
    }

    // ---- UI state ----
    TrackerState getState(double now) {
        synchronized (lock) {
            TrackerState st = new TrackerState();
            boolean active = battleActive;
            double elapsed = active ? elapsed(now) : 0.0;
            double elixirElapsed = elapsed;
            if (active) {
                ownElixir.update(elixirElapsed);
                oppElixir.update(elixirElapsed);
            }
            st.active = active;
            st.status = status;
            st.warning = warning;
            st.battleElapsed = Math.round(elapsed * 100.0) / 100.0;
            if (active) {
                if (elixirElapsed < 120.0) { st.phaseName = "Normal elixir (1×)"; st.phaseMult = 1.0; }
                else if (elixirElapsed < 180.0) { st.phaseName = "Double elixir (2×)"; st.phaseMult = 2.0; }
                else { st.phaseName = "Triple elixir (3×)"; st.phaseMult = 3.0; }
            } else {
                st.phaseName = "Before battle"; st.phaseMult = 1.0;
            }
            st.turn = battleTurn;
            st.ownId = ownId;
            st.oppId = oppId;
            st.ownElixir = Math.round(ownElixir.value * 100.0) / 100.0;
            st.oppElixir = Math.round(oppElixir.value * 100.0) / 100.0;
            int ownCost = 0, oppCost = 0;
            for (TrackerEvent e : events) {
                if (e.cost == null) continue;
                if (e.side.equals("you")) ownCost += e.cost;
                else if (e.side.equals("opp")) oppCost += e.cost;
            }
            st.ownCostSum = ownCost;
            st.oppCostSum = oppCost;
            st.oppDeck = new ArrayList<>(oppDeckOrder);
            st.oppDeckForms = new ArrayList<>();
            for (Integer id : oppDeckOrder) st.oppDeckForms.add(oppCardForms.getOrDefault(id, 0));
            st.oppQueue = new ArrayList<>(oppQueue);
            int from = Math.max(0, events.size() - 80);
            for (int i = from; i < events.size(); i++) {
                TrackerEvent src = events.get(i);
                TrackerEvent e = src.copy();
                e.t = Math.round(e.t * 100.0) / 100.0;
                st.events.add(e);
            }
            st.seqC2s = seqExpected[0];
            st.seqS2c = seqExpected[1];
            return st;
        }
    }

    /** Lightweight state for the overlay only (last few opponent events for ghosts). */
    TrackerState getOverlayState(double now) {
        synchronized (lock) {
            TrackerState st = new TrackerState();
            boolean active = battleActive;
            double elapsed = active ? elapsed(now) : 0.0;
            double elixirElapsed = elapsed;
            if (active) {
                ownElixir.update(elixirElapsed);
                oppElixir.update(elixirElapsed);
            }
            st.active = active;
            st.status = status;
            st.warning = warning;
            st.battleElapsed = Math.round(elapsed * 1000.0) / 1000.0;
            if (active) {
                if (elixirElapsed < 120.0) { st.phaseName = "Normal elixir (1×)"; st.phaseMult = 1.0; }
                else if (elixirElapsed < 180.0) { st.phaseName = "Double elixir (2×)"; st.phaseMult = 2.0; }
                else { st.phaseName = "Triple elixir (3×)"; st.phaseMult = 3.0; }
            } else {
                st.phaseName = "Before battle"; st.phaseMult = 1.0;
            }
            st.turn = battleTurn;
            st.ownId = ownId;
            st.oppId = oppId;
            st.ownElixir = Math.round(ownElixir.value * 1000.0) / 1000.0;
            st.oppElixir = Math.round(oppElixir.value * 1000.0) / 1000.0;
            st.ownCostSum = ownCostSum;
            st.oppCostSum = oppCostSum;
            st.oppDeck = new ArrayList<>(oppDeckOrder);
            st.oppDeckForms = new ArrayList<>();
            for (Integer id : oppDeckOrder) st.oppDeckForms.add(oppCardForms.getOrDefault(id, 0));
            st.oppQueue = new ArrayList<>(oppQueue);
            int from = Math.max(0, events.size() - 16);
            for (int i = from; i < events.size(); i++) {
                TrackerEvent src = events.get(i);
                if (!"opp".equals(src.side)) continue;
                double age = elapsed - src.t;
                if (age < 0 || age >= GHOST_DURATION) continue;
                TrackerEvent e = src.copy();
                e.t = Math.round(e.t * 1000.0) / 1000.0;
                st.events.add(e);
            }
            st.seqC2s = seqExpected[0];
            st.seqS2c = seqExpected[1];
            return st;
        }
    }
}
