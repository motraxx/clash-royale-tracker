package com.crtracker.standalone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** TCP reassembly for server -> client frames only (UdpConnectionInfo). */
final class TcpFrameReassembler {
    static final class Frame {
        final int msgid;
        final int ver;
        final byte[] data;
        final double ts;
        Frame(int msgid, int ver, byte[] data, double ts) {
            this.msgid = msgid; this.ver = ver; this.data = data; this.ts = ts;
        }
    }

    private static final class Seg {
        final byte[] payload;
        final double ts;
        Seg(byte[] payload, double ts) { this.payload = payload; this.ts = ts; }
    }

    private static final int UDP_CONNECTION_INFO_MSGID = 22160;
    private static final int MAX_PENDING_SEGMENTS = 4096;
    private static final int INITIAL_BUF = 65536;
    private static final int SHRINK_THRESHOLD = 1 << 20;

    // If capture starts in the middle of a large frame, synchronization must
    // recover even from a false header (one that claims a large length). The real frame
    // from the server arrives in a contiguous TCP stream; waiting for an unfinished candidate
    // longer than this threshold means it was not a real header.
    private static final double UNFINISHED_FRAME_TIMEOUT = 1.5;
    // When a segment is missing from the captured TCP stream (e.g., a drop during a large burst),
    // do not wait forever - after this timeout we skip the gap and resynchronize
    // on the next valid frame.
    private static final double GAP_RESYNC_TIMEOUT = 0.5;

    private Long nextSeq = null;
    private final Map<Long, Seg> pending = new HashMap<>();
    private byte[] buf = new byte[INITIAL_BUF];
    private int head = 0; // first unconsumed byte
    private int tail = 0; // end of valid bytes
    private double bufTs = 0.0;

    private void resetBuffer() {
        head = 0;
        tail = 0;
        if (buf.length > SHRINK_THRESHOLD) buf = new byte[INITIAL_BUF];
    }

    private void ensure(int extra) {
        if (tail + extra <= buf.length) return;
        int avail = tail - head;
        if (head > 0) {
            if (avail > 0) System.arraycopy(buf, head, buf, 0, avail);
            head = 0;
            tail = avail;
        }
        if (tail + extra > buf.length) {
            int cap = buf.length;
            while (cap < tail + extra) cap *= 2;
            buf = Arrays.copyOf(buf, cap);
        }
    }

    private void advance(int n) {
        if (n <= 0) return;
        head += n;
        if (head >= tail) resetBuffer();
    }

    private boolean validHeader(int off, int limit) {
        if (off + 7 > limit) return false;
        int mid = ((buf[off] & 0xFF) << 8) | (buf[off + 1] & 0xFF);
        if (mid < 1000 || mid > 65000) return false;
        long ln = ((long) (buf[off + 2] & 0xFF) << 16)
                | ((long) (buf[off + 3] & 0xFF) << 8) | (buf[off + 4] & 0xFF);
        if (ln > 2000000L) return false;
        int ver = ((buf[off + 5] & 0xFF) << 8) | (buf[off + 6] & 0xFF);
        return ver == 0;
    }

    List<Frame> feed(long seq, byte[] payload, double ts) {
        if (payload == null || payload.length == 0) return Collections.emptyList();
        long s = seq & 0xFFFFFFFFL;
        if (nextSeq == null) {
            nextSeq = s;
            bufTs = ts;
        }
        long d = (s - nextSeq) & 0xFFFFFFFFL;
        long dSigned = d >= 0x80000000L ? d - 0x100000000L : d;
        if (dSigned < 0) {
            long skip = -dSigned;
            if (skip >= payload.length) return Collections.emptyList();
            payload = Arrays.copyOfRange(payload, (int) skip, payload.length);
            s = nextSeq;
            dSigned = 0;
        }
        if (dSigned != 0) {
            double oldest = ts;
            for (Seg sg : pending.values()) if (sg.ts < oldest) oldest = sg.ts;
            boolean havePartial = tail > head;
            if (havePartial && bufTs < oldest) oldest = bufTs;
            if ((havePartial || !pending.isEmpty()) && ts - oldest > GAP_RESYNC_TIMEOUT) {
                pending.clear();
                resetBuffer();
                nextSeq = s;
                bufTs = ts;
                // fall through and append the current segment as a new start
            } else {
                Seg old = pending.get(s);
                if (pending.size() < MAX_PENDING_SEGMENTS
                        && (old == null || old.payload.length < payload.length)) {
                    pending.put(s, new Seg(payload, ts));
                }
                return Collections.emptyList();
            }
        }
        List<Frame> frames = new ArrayList<>();
        append(payload, ts, frames);
        drainPending(frames);
        return frames;
    }

    /**
     * Appends contiguous bytes and emits complete validated frames. Pending segments whose
     * range overlaps the newly contiguous stream are trimmed and drained as well, so an
     * overlapping retransmission can never orphan bytes after nextSeq.
     */
    private void drainPending(List<Frame> frames) {
        while (true) {
            Seg exact = pending.remove(nextSeq);
            if (exact != null) {
                append(exact.payload, exact.ts, frames);
                continue;
            }
            Seg overlap = null;
            long overlapKey = 0;
            Iterator<Map.Entry<Long, Seg>> it = pending.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Long, Seg> en = it.next();
                long k = en.getKey();
                Seg sg = en.getValue();
                long diff = (nextSeq - k) & 0xFFFFFFFFL;
                if (diff >= 0x80000000L) continue; // starts after nextSeq
                if (diff == 0) {
                    it.remove();
                    if (overlap == null) {
                        overlap = sg;
                        overlapKey = k;
                    }
                } else if (diff < sg.payload.length) {
                    if (overlap == null) {
                        overlap = sg;
                        overlapKey = k;
                    }
                } else {
                    it.remove(); // fully consumed stale segment
                }
            }
            if (overlap == null) return;
            pending.remove(overlapKey);
            long skip = (nextSeq - overlapKey) & 0xFFFFFFFFL;
            if (skip >= overlap.payload.length) continue;
            byte[] rest = Arrays.copyOfRange(overlap.payload, (int) skip, overlap.payload.length);
            append(rest, overlap.ts, frames);
        }
    }

    private void append(byte[] payload, double ts, List<Frame> frames) {
        if (payload == null || payload.length == 0) return;
        if (tail == head) bufTs = ts;
        ensure(payload.length);
        System.arraycopy(payload, 0, buf, tail, payload.length);
        tail += payload.length;
        nextSeq = (nextSeq + payload.length) & 0xFFFFFFFFL;
        while (tail - head >= 7) {
            if (!validHeader(head, tail)) {
                advance(1);
                bufTs = ts;
                continue;
            }
            int mid = ((buf[head] & 0xFF) << 8) | (buf[head + 1] & 0xFF);
            long ln = ((long) (buf[head + 2] & 0xFF) << 16)
                    | ((long) (buf[head + 3] & 0xFF) << 8) | (buf[head + 4] & 0xFF);
            int ver = ((buf[head + 5] & 0xFF) << 8) | (buf[head + 6] & 0xFF);
            int frameOff = head + 7;
            int nextOff = frameOff + (int) ln;
            if (tail < nextOff) {
                // Unfinished candidate: if we wait too long, it is a false
                // synchronization inside data - advance one byte and keep searching.
                if (ts - bufTs > UNFINISHED_FRAME_TIMEOUT) {
                    advance(1);
                    bufTs = ts;
                    continue;
                }
                break;
            }
            // Strong validation: the next frame must start exactly at the end of this frame.
            // Random data (e.g., mid-frame after capture start) almost
            // never produces two consecutive valid headers. UdpConnectionInfo is emitted
            // immediately once complete so a prediction never waits for the next server frame.
            if (mid != UDP_CONNECTION_INFO_MSGID) {
                if (tail < nextOff + 7) {
                    if (ts - bufTs > UNFINISHED_FRAME_TIMEOUT) {
                        byte[] data = Arrays.copyOfRange(buf, frameOff, nextOff);
                        frames.add(new Frame(mid, ver, data, bufTs));
                        advance(nextOff - head);
                        bufTs = ts;
                        continue;
                    }
                    break; // wait for the start of the next frame to confirm
                }
                if (!validHeader(nextOff, tail)) {
                    advance(1);
                    bufTs = ts;
                    continue;
                }
            }
            byte[] data = Arrays.copyOfRange(buf, frameOff, nextOff);
            frames.add(new Frame(mid, ver, data, bufTs));
            advance(nextOff - head);
            bufTs = ts;
        }
    }
}
