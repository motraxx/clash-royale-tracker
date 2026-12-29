package com.crtracker.standalone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Streaming pcap parser (SLL2 / SLL / Ethernet / raw IPv4). */
final class PcapStream {
    private static final int CTRL_PORT = 9339;

    static final class Parsed {
        boolean tcp;
        int srcIp, dstIp;
        int srcPort, dstPort;
        long seq;
        int tcpFlags;
        byte[] payload;
        double ts;
    }

    private static final byte[] EMPTY = new byte[0];
    private byte[] buf = new byte[65536];
    private int len = 0;
    private boolean bigEndian = false;
    private long fracDiv = 1000000L;
    private boolean ready = false;
    private int linktype = -1;

    boolean isReady() { return ready; }
    int linktype() { return linktype; }

    private void ensure(int extra) {
        if (len + extra > buf.length) {
            int cap = buf.length;
            while (cap < len + extra) cap *= 2;
            buf = Arrays.copyOf(buf, cap);
        }
    }

    private int u8(int o) { return buf[o] & 0xFF; }

    private long u32(int o) {
        if (bigEndian) {
            return ((long) u8(o) << 24) | ((long) u8(o + 1) << 16) | ((long) u8(o + 2) << 8) | u8(o + 3);
        }
        return (long) u8(o) | ((long) u8(o + 1) << 8) | ((long) u8(o + 2) << 16) | ((long) u8(o + 3) << 24);
    }

    private int be16(int o) {
        return (u8(o) << 8) | u8(o + 1);
    }

    private int be32(int o) {
        return (u8(o) << 24) | (u8(o + 1) << 16) | (u8(o + 2) << 8) | u8(o + 3);
    }

    private int magicAt(int o) {
        int b0 = u8(o), b1 = u8(o + 1), b2 = u8(o + 2), b3 = u8(o + 3);
        // little micro: d4 c3 b2 a1
        if (b0 == 0xD4 && b1 == 0xC3 && b2 == 0xB2 && b3 == 0xA1) return 0;
        // big micro: a1 b2 c3 d4
        if (b0 == 0xA1 && b1 == 0xB2 && b2 == 0xC3 && b3 == 0xD4) return 1;
        // little nano: 4d 3c b2 a1
        if (b0 == 0x4D && b1 == 0x3C && b2 == 0xB2 && b3 == 0xA1) return 2;
        // big nano: a1 b2 3c 4d
        if (b0 == 0xA1 && b1 == 0xB2 && b2 == 0x3C && b3 == 0x4D) return 3;
        return -1;
    }

    /**
     * Feeds raw pcap bytes and returns all complete IPv4 TCP/UDP packets to/from port 9339.
     * Parses directly from the internal buffer and copies only the L4 payload (once).
     */
    List<Parsed> feed(byte[] data, int off, int count) {
        ensure(count);
        System.arraycopy(data, off, buf, len, count);
        len += count;
        List<Parsed> out = new ArrayList<>();
        if (!ready) {
            if (len < 4) return out;
            int m = magicAt(0);
            if (m < 0) {
                int idx = -1;
                for (int i = 0; i + 4 <= len; i++) {
                    if (magicAt(i) >= 0) { idx = i; break; }
                }
                if (idx < 0) {
                    if (len > 4) {
                        // Keep the last 3 bytes in case the magic spans two reads.
                        buf[0] = buf[len - 3]; buf[1] = buf[len - 2]; buf[2] = buf[len - 1];
                        len = 3;
                    }
                    return out;
                }
                if (idx > 0) {
                    System.arraycopy(buf, idx, buf, 0, len - idx);
                    len -= idx;
                }
                if (len < 24) return out;
                m = magicAt(0);
            }
            if (len < 24) return out;
            bigEndian = (m == 1 || m == 3);
            fracDiv = (m >= 2) ? 1000000000L : 1000000L;
            linktype = (int) u32(20);
            int rem = len - 24;
            if (rem > 0) System.arraycopy(buf, 24, buf, 0, rem);
            len = rem;
            ready = true;
        }
        int pos = 0;
        while (len - pos >= 16) {
            long tsSec = u32(pos);
            long tsFrac = u32(pos + 4);
            long incl = u32(pos + 8);
            if (incl > 10000000L) {
                pos++; // corrupt/unsynced record header: resync byte by byte
                continue;
            }
            int recLen = 16 + (int) incl;
            if (len - pos < recLen) break;
            double ts = tsSec + tsFrac / (double) fracDiv;
            Parsed pp = parsePacketAt(ts, pos + 16, (int) incl);
            if (pp != null) out.add(pp);
            pos += recLen;
        }
        if (pos > 0) {
            int rem = len - pos;
            if (rem > 0) System.arraycopy(buf, pos, buf, 0, rem);
            len = rem;
            if (buf.length > 262144 && len < 65536) {
                byte[] nb = new byte[65536];
                if (len > 0) System.arraycopy(buf, 0, nb, 0, len);
                buf = nb;
            }
        }
        return out;
    }

    private Parsed parsePacketAt(double ts, int off, int caplen) {
        int ipOff;
        int lt = linktype;
        if (lt == 276) { // Linux SLL2
            if (caplen < 20) return null;
            int proto = be16(off);
            if (proto != 0x0800) return null;
            ipOff = 20;
        } else if (lt == 113) { // Linux SLL
            if (caplen < 16) return null;
            int proto = be16(off + 14);
            if (proto != 0x0800) return null;
            ipOff = 16;
        } else if (lt == 1) { // Ethernet
            if (caplen < 14) return null;
            int etype = be16(off + 12);
            ipOff = 14;
            int tags = 0;
            while ((etype == 0x8100 || etype == 0x88A8 || etype == 0x9100) && tags < 3) {
                if (caplen < ipOff + 4) return null;
                etype = be16(off + ipOff + 2);
                ipOff += 4;
                tags++;
            }
            if (etype != 0x0800) return null;
        } else if (lt == 101 || lt == 228 || lt == 12) { // raw IP
            ipOff = 0;
        } else {
            return null;
        }
        if (caplen < ipOff + 20) return null;
        int vhl = u8(off + ipOff);
        if ((vhl >>> 4) != 4) return null;
        int ihl = (vhl & 0x0F) * 4;
        if (ihl < 20 || caplen < ipOff + ihl) return null;
        int total = be16(off + ipOff + 2);
        if (total < ihl || total > caplen - ipOff) return null; // reject truncated captures
        int frag = be16(off + ipOff + 6);
        if ((frag & 0x3FFF) != 0) return null; // drop fragmented IPv4 packets (MF or offset)
        int proto = u8(off + ipOff + 9);
        int l4 = off + ipOff + ihl;
        int l4Len = total - ihl;
        if (proto == 6) { // TCP
            if (l4Len < 20) return null;
            int sp = be16(l4);
            int dp = be16(l4 + 2);
            if (sp != CTRL_PORT && dp != CTRL_PORT) return null;
            int doff = ((u8(l4 + 12)) >>> 4) * 4;
            if (doff < 20 || l4Len < doff) return null;
            Parsed out = new Parsed();
            out.tcp = true;
            out.srcIp = be32(off + ipOff + 12);
            out.dstIp = be32(off + ipOff + 16);
            out.srcPort = sp;
            out.dstPort = dp;
            out.seq = ((long) be32(l4 + 4)) & 0xFFFFFFFFL;
            out.tcpFlags = u8(l4 + 13);
            int plen = l4Len - doff;
            out.payload = plen <= 0 ? EMPTY : Arrays.copyOfRange(buf, l4 + doff, l4 + l4Len);
            out.ts = ts;
            return out;
        }
        if (proto == 17) { // UDP
            if (l4Len < 8) return null;
            int sp = be16(l4);
            int dp = be16(l4 + 2);
            if (sp != CTRL_PORT && dp != CTRL_PORT) return null;
            int ulen = be16(l4 + 4);
            if (ulen < 8 || ulen > l4Len) return null;
            Parsed out = new Parsed();
            out.tcp = false;
            out.srcIp = be32(off + ipOff + 12);
            out.dstIp = be32(off + ipOff + 16);
            out.srcPort = sp;
            out.dstPort = dp;
            int plen = ulen - 8;
            out.payload = plen <= 0 ? EMPTY : Arrays.copyOfRange(buf, l4 + 8, l4 + ulen);
            out.ts = ts;
            return out;
        }
        return null;
    }
}
