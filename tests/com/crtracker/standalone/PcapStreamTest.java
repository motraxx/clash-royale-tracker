package com.crtracker.standalone;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

final class PcapStreamTest {
    private PcapStreamTest() {}

    static byte[] pcap(boolean big, boolean nano, int linktype, byte[][] records) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ByteBuffer h = ByteBuffer.allocate(24);
        h.order(big ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
        if (nano) h.putInt(big ? 0xa1b23c4d : 0xa1b23c4d);
        else h.putInt(0xa1b2c3d4);
        h.putShort((short) 2); h.putShort((short) 4); h.putInt(0); h.putInt(0);
        h.putInt(65535); h.putInt(linktype);
        b.write(h.array(), 0, 24);
        for (int i = 0; i < records.length; i++) {
            byte[] r = records[i];
            ByteBuffer rh = ByteBuffer.allocate(16);
            rh.order(big ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
            rh.putInt(1700000000 + i); rh.putInt(nano ? 123456789 : 123456);
            rh.putInt(r.length); rh.putInt(r.length);
            b.write(rh.array(), 0, 16); b.write(r, 0, r.length);
        }
        return b.toByteArray();
    }

    static byte[] sll2(byte[] l3, int protocol) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write((protocol >> 8) & 255); o.write(protocol & 255);
        o.write(0); o.write(0); o.write(0); o.write(0); o.write(0); o.write(1);
        o.write(0); o.write(1); // hatype
        o.write(0); o.write(6); // pkttype, halen
        for (int i = 0; i < 8; i++) o.write(i);
        o.write(l3, 0, l3.length);
        return o.toByteArray();
    }

    static byte[] sll(byte[] l3, int protocol) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0); o.write(0); o.write(0); o.write(1); o.write(0); o.write(6);
        for (int i = 0; i < 8; i++) o.write(i);
        o.write((protocol >> 8) & 255); o.write(protocol & 255);
        o.write(l3, 0, l3.length);
        return o.toByteArray();
    }

    static byte[] ethernet(int ethertype, byte[] l3) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < 12; i++) o.write(i);
        o.write((ethertype >> 8) & 255); o.write(ethertype & 255);
        o.write(l3, 0, l3.length);
        return o.toByteArray();
    }

    static byte[] ethernetVlan(int vlan, int innerType, byte[] l3) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < 12; i++) o.write(i);
        o.write(0x81); o.write(0x00);
        o.write((vlan >> 8) & 255); o.write(vlan & 255);
        o.write((innerType >> 8) & 255); o.write(innerType & 255);
        o.write(l3, 0, l3.length);
        return o.toByteArray();
    }

    static byte[] ipv4(int proto, byte[] l4, int flagsFrag, int totalOverride) {
        int total = totalOverride >= 0 ? totalOverride : 20 + l4.length;
        byte[] p = new byte[20 + l4.length];
        p[0] = 0x45;
        p[2] = (byte) (total >> 8); p[3] = (byte) total;
        p[6] = (byte) (flagsFrag >> 8); p[7] = (byte) flagsFrag;
        p[8] = 64; p[9] = (byte) proto;
        p[12] = 10; p[13] = 0; p[14] = 0; p[15] = 1;
        p[16] = 10; p[17] = 0; p[18] = 0; p[19] = 2;
        System.arraycopy(l4, 0, p, 20, l4.length);
        return p;
    }

    static byte[] udp(int sp, int dp, byte[] payload, int overrideLen) {
        int ulen = overrideLen >= 0 ? overrideLen : 8 + payload.length;
        byte[] u = new byte[8 + payload.length];
        u[0] = (byte) (sp >> 8); u[1] = (byte) sp;
        u[2] = (byte) (dp >> 8); u[3] = (byte) dp;
        u[4] = (byte) (ulen >> 8); u[5] = (byte) ulen;
        System.arraycopy(payload, 0, u, 8, payload.length);
        return u;
    }

    static byte[] tcp(int sp, int dp, long seq, int flags, byte[] payload) {
        byte[] t = new byte[20 + payload.length];
        t[0] = (byte) (sp >> 8); t[1] = (byte) sp;
        t[2] = (byte) (dp >> 8); t[3] = (byte) dp;
        t[4] = (byte) (seq >>> 24); t[5] = (byte) (seq >>> 16);
        t[6] = (byte) (seq >>> 8); t[7] = (byte) seq;
        t[12] = 0x50; t[13] = (byte) flags;
        System.arraycopy(payload, 0, t, 20, payload.length);
        return t;
    }

    static void run(TestSupport t) {
        byte[] payload = "hello-9339".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] ipUdpC2s = ipv4(17, udp(40000, 9339, payload, -1), 0, -1);
        byte[] ipUdpS2c = ipv4(17, udp(9339, 40000, payload, -1), 0, -1);
        byte[] ipTcp = ipv4(6, tcp(40002, 9339, 123456L, 0x02, new byte[0]), 0, -1);

        // Linktypes: SLL2 (live Android), SLL, Ethernet+VLAN, raw IP.
        int[] linktypes = {276, 113, 1, 101};
        for (int lt : linktypes) {
            byte[] f1, f2, f3;
            if (lt == 276) {
                f1 = sll2(ipUdpC2s, 0x0800); f2 = sll2(ipUdpS2c, 0x0800); f3 = sll2(ipTcp, 0x0800);
            } else if (lt == 113) {
                f1 = sll(ipUdpC2s, 0x0800); f2 = sll(ipUdpS2c, 0x0800); f3 = sll(ipTcp, 0x0800);
            } else if (lt == 1) {
                f1 = ethernetVlan(100, 0x0800, ipUdpC2s); f2 = ethernetVlan(200, 0x0800, ipUdpS2c);
                f3 = ethernet(0x0800, ipTcp);
            } else {
                f1 = ipUdpC2s; f2 = ipUdpS2c; f3 = ipTcp;
            }
            for (boolean big : new boolean[]{false, true}) {
                for (boolean nano : new boolean[]{false, true}) {
                    byte[] pc = pcap(big, nano, lt, new byte[][]{f1, f2, f3});
                    for (int chunkMode = 0; chunkMode < 2; chunkMode++) {
                        PcapStream ps = new PcapStream();
                        List<PcapStream.Parsed> all = new ArrayList<>();
                        int i = 0; Random r = new Random(5);
                        while (i < pc.length) {
                            int n = chunkMode == 0 ? Math.min(pc.length - i, 37) : Math.min(pc.length - i, 1 + r.nextInt(23));
                            all.addAll(ps.feed(pc, i, n));
                            i += n;
                        }
                        t.check(ps.isReady(), "pcap ready lt=" + lt);
                        t.eq(3, all.size(), "parsed count lt=" + lt + " big=" + big + " nano=" + nano);
                        PcapStream.Parsed p0 = all.get(0), p1 = all.get(1), p2 = all.get(2);
                        t.check(!p0.tcp && p0.dstPort == 9339 && p0.srcPort == 40000, "p0 ports");
                        t.check(!p1.tcp && p1.srcPort == 9339 && p1.dstPort == 40000, "p1 ports");
                        t.check(Arrays.equals(payload, p0.payload) && Arrays.equals(payload, p1.payload), "UDP payload");
                        t.check(p2.tcp && p2.tcpFlags == 0x02 && p2.seq == 123456L && p2.payload.length == 0, "TCP SYN");
                        double expTs = 1700000000.0 + (nano ? 0.123456789 : 0.123456);
                        t.near(expTs, p0.ts, 1e-7, "timestamp");
                        t.check(p0.srcIp == 0x0A000001 && p0.dstIp == 0x0A000002, "IP addresses");
                    }
                }
            }
        }

        // Packets that must be dropped.
        byte[][] bad = {
                // fragments (MF or non-zero offset)
                sll2(ipv4(17, udp(40000, 9339, payload, -1), 0x2000, -1), 0x0800),
                sll2(ipv4(17, udp(40000, 9339, payload, -1), 0x0001, -1), 0x0800),
                // truncated IP total > capture
                sll2(ipv4(17, udp(40000, 9339, payload, -1), 0, 20 + 8 + payload.length + 10), 0x0800),
                // bad UDP length
                sll2(ipv4(17, udp(40000, 9339, payload, 4), 0, -1), 0x0800),
                sll2(ipv4(17, udp(40000, 9339, payload, 8 + 99), 0, -1), 0x0800),
                // other port
                sll2(ipv4(17, udp(40000, 40001, payload, -1), 0, -1), 0x0800),
                // ARP (non-IPv4 in SLL2)
                sll2(new byte[28], 0x0806),
                // malformed short Ethernet
                new byte[]{1, 2, 3},
        };
        PcapStream psBad = new PcapStream();
        byte[] pcBad = pcap(false, false, 276, bad);
        // Put valid frames around drop cases; for Ethernet malformed, parser linktype is 276 ->
        // its bytes are treated as truncated SLL2 and dropped as well.
        t.eq(0, psBad.feed(pcBad, 0, pcBad.length).size(), "drop fragments/truncated/bad UDP/port/ARP");
        t.check(psBad.isReady(), "ready even when all packets dropped");

        // Valid packet after corrupt/unsynced prefix still parses.
        PcapStream psSync = new PcapStream();
        byte[] pcValid = pcap(false, false, 276, new byte[][]{sll2(ipUdpC2s, 0x0800)});
        byte[] prefixed = new byte[7 + pcValid.length];
        for (int i = 0; i < 7; i++) prefixed[i] = (byte) (0x40 + i);
        System.arraycopy(pcValid, 0, prefixed, 7, pcValid.length);
        List<PcapStream.Parsed> sync = psSync.feed(prefixed, 0, prefixed.length);
        t.eq(1, sync.size(), "global magic sync after junk prefix");
        t.check(Arrays.equals(payload, sync.get(0).payload), "payload after sync");
    }
}
