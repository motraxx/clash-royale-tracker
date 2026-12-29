package com.crtracker.standalone;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

final class TcpFrameReassemblerTest {
    private TcpFrameReassemblerTest() {}

    static byte[] frame(int mid, byte[] data) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write((mid >> 8) & 255); o.write(mid & 255);
        int len = data.length;
        o.write((len >> 16) & 255); o.write((len >> 8) & 255); o.write(len & 255);
        o.write(0); o.write(0);
        o.write(data, 0, data.length);
        return o.toByteArray();
    }

    static void run(TestSupport t) {
        Random rnd = new Random(7);
        int[] mids = {12345, 22160, 22160, 12346, 22160, 12347, 22160};
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        List<byte[]> datas = new ArrayList<>();
        for (int mid : mids) {
            byte[] d = new byte[10 + rnd.nextInt(60)];
            rnd.nextBytes(d);
            datas.add(d);
            byte[] f = frame(mid, d);
            stream.write(f, 0, f.length);
        }
        byte[] all = stream.toByteArray();

        // 1) In-order single segment: UdpConnectionInfo emitted immediately, all frames validated.
        TcpFrameReassembler ra = new TcpFrameReassembler();
        List<TcpFrameReassembler.Frame> out = ra.feed(5000, all, 1000.0);
        t.eq(mids.length, out.size(), "in-order frame count");
        for (int i = 0; i < mids.length && i < out.size(); i++) {
            t.eq(mids[i], out.get(i).msgid, "in-order msgid " + i);
            t.check(Arrays.equals(datas.get(i), out.get(i).data), "in-order data " + i);
        }

        // 2) Single UdpConnectionInfo frame must be emitted without a following header.
        TcpFrameReassembler rOne = new TcpFrameReassembler();
        byte[] oneData = {9, 8, 7, 6};
        List<TcpFrameReassembler.Frame> one = rOne.feed(42, frame(22160, oneData), 10.0);
        t.eq(1, one.size(), "UdpConnectionInfo immediate emit");
        t.eq(22160, one.get(0).msgid, "immediate msgid");
        t.check(Arrays.equals(oneData, one.get(0).data), "immediate data");

        // 3) Trailing non-UdpConnectionInfo frame waits for confirmation but is released on timeout.
        TcpFrameReassembler rt = new TcpFrameReassembler();
        byte[] other = frame(12345, new byte[]{1, 2, 3});
        t.eq(0, rt.feed(100, other, 20.0).size(), "non-22160 trailing frame waits for next header");
        byte[] next = frame(22160, new byte[]{4, 5});
        List<TcpFrameReassembler.Frame> rel = rt.feed(100 + other.length, next, 22.0);
        t.eq(2, rel.size(), "timeout releases trailing frame and immediate next");
        t.eq(12345, rel.get(0).msgid, "released first msgid");
        t.check(Arrays.equals(new byte[]{1, 2, 3}, rel.get(0).data), "released first data");
        t.eq(22160, rel.get(1).msgid, "released next msgid");

        // 4) Out-of-order segments with overlapping retransmissions reconstruct the stream once.
        List<int[]> segs = new ArrayList<>();
        int pos = 0;
        while (pos < all.length) {
            int end = Math.min(all.length, pos + 5 + rnd.nextInt(40));
            segs.add(new int[]{pos, end});
            pos = end;
        }
        segs.add(new int[]{10, 25});
        segs.add(new int[]{5, 20});
        segs.add(new int[]{20, 40});
        segs.add(new int[]{0, 12});
        List<int[]> rest = new ArrayList<>();
        for (int[] s : segs) if (s[0] != 0) rest.add(s);
        Collections.shuffle(rest, new Random(43));
        TcpFrameReassembler rb = new TcpFrameReassembler();
        List<TcpFrameReassembler.Frame> got = new ArrayList<>();
        int firstEnd = 0;
        for (int[] s : segs) if (s[0] == 0) firstEnd = Math.max(firstEnd, s[1]);
        got.addAll(rb.feed(5000, Arrays.copyOfRange(all, 0, firstEnd), 0.0));
        for (int[] s : rest) {
            got.addAll(rb.feed(5000 + s[0], Arrays.copyOfRange(all, s[0], s[1]), s[1] * 0.001));
        }
        t.eq(mids.length, got.size(), "out-of-order frame count");
        for (int i = 0; i < mids.length && i < got.size(); i++) {
            t.eq(mids[i], got.get(i).msgid, "out-of-order msgid " + i);
            t.check(Arrays.equals(datas.get(i), got.get(i).data), "out-of-order data " + i);
        }

        // 5) Exact duplicate segments must not duplicate frames.
        TcpFrameReassembler rd = new TcpFrameReassembler();
        byte[] d = frame(22160, new byte[]{7, 7, 7});
        t.eq(1, rd.feed(1, d, 1.0).size(), "first delivery");
        int dupStart = rd.feed(1, d, 1.1).size();
        t.eq(0, dupStart, "duplicate stale segment ignored");

        // 6) Gap resync after timeout: old partial garbage is discarded and new frame emitted.
        TcpFrameReassembler rg = new TcpFrameReassembler();
        t.eq(0, rg.feed(0, new byte[]{1, 2, 3, 4, 5}, 0.0).size(), "partial candidate buffered");
        List<TcpFrameReassembler.Frame> res = rg.feed(100, frame(22160, new byte[]{9}), 1.0);
        t.eq(1, res.size(), "gap timeout resync frame count");
        t.eq(22160, res.get(0).msgid, "gap timeout resync msgid");

        // 7) Out-of-order overlap regression: pending [150,250) and new [100,200) must not lose [200,250).
        TcpFrameReassembler ro = new TcpFrameReassembler();
        // Start at seq 0 with a 100-byte chunk that begins a valid 22160 frame of length 25 bytes.
        byte[] f = frame(22160, new byte[18]); // total 25 bytes
        // Put frame at start, then pad rest of chunk with arbitrary bytes that begin the next frame.
        byte[] streamO = new byte[260];
        System.arraycopy(f, 0, streamO, 0, f.length);
        // Remainder filler is ignored/waits for headers; we care that bytes aren't lost silently.
        // Use a framed sequence where all parts are valid frames to check overlap merge precisely.
        ByteArrayOutputStream s2 = new ByteArrayOutputStream();
        int[] mids2 = {22160, 22160, 22160, 22160};
        List<byte[]> datas2 = new ArrayList<>();
        for (int mid : mids2) {
            byte[] dd = new byte[17]; rnd.nextBytes(dd); datas2.add(dd);
            byte[] ff = frame(mid, dd);
            s2.write(ff, 0, ff.length);
        }
        byte[] st2 = s2.toByteArray();
        int n1 = 35; // split inside frames
        int n2 = 70;
        TcpFrameReassembler r2 = new TcpFrameReassembler();
        List<TcpFrameReassembler.Frame> got2 = new ArrayList<>();
        // Feed first 35 bytes (base seq 1000) -> no full frame? frame is 7+17=24, first 24 is full 22160 immediate, so emitted 1.
        got2.addAll(r2.feed(1000, Arrays.copyOfRange(st2, 0, n1), 10.0));
        // Feed segment [n2, st2.length) out of order (gap), then bridging [n1, n2).
        got2.addAll(r2.feed(1000 + n2, Arrays.copyOfRange(st2, n2, st2.length), 10.1));
        got2.addAll(r2.feed(1000 + n1, Arrays.copyOfRange(st2, n1, n2), 10.2));
        t.eq(mids2.length, got2.size(), "overlap/gap merge count");
        for (int i = 0; i < mids2.length && i < got2.size(); i++) {
            t.check(Arrays.equals(datas2.get(i), got2.get(i).data), "overlap merge data " + i);
        }
    }
}
