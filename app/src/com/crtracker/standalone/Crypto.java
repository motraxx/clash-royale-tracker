package com.crtracker.standalone;

import java.util.Arrays;

/** Supercell NaCl v3 (HChaCha10 + ChaCha8 + Poly1305) and RC4 stream. */
final class Crypto {
    private Crypto() {}

    private static final int[] SIGMA = {0x61707865, 0x3320646E, 0x79622D32, 0x6B206574};

    private static void qr(int[] s, int a, int b, int c, int d) {
        s[a] += s[b];
        s[d] = Integer.rotateLeft(s[d] ^ s[a], 16);
        s[c] += s[d];
        s[b] = Integer.rotateLeft(s[b] ^ s[c], 12);
        s[a] += s[b];
        s[d] = Integer.rotateLeft(s[d] ^ s[a], 8);
        s[c] += s[d];
        s[b] = Integer.rotateLeft(s[b] ^ s[c], 7);
    }

    private static void doubleRounds(int[] s, int rounds) {
        for (int i = 0; i < rounds; i++) {
            qr(s, 0, 4, 8, 12);
            qr(s, 1, 5, 9, 13);
            qr(s, 2, 6, 10, 14);
            qr(s, 3, 7, 11, 15);
            qr(s, 0, 5, 10, 15);
            qr(s, 1, 6, 11, 12);
            qr(s, 2, 7, 8, 13);
            qr(s, 3, 4, 9, 14);
        }
    }

    static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8)
                | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    static void putLe32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }

    static void putLe64(byte[] b, int o, long v) {
        for (int i = 0; i < 8; i++) b[o + i] = (byte) (v >>> (8 * i));
    }

    private static void hchacha10Into(byte[] key, byte[] nonce16, byte[] out, int[] st) {
        System.arraycopy(SIGMA, 0, st, 0, 4);
        for (int i = 0; i < 8; i++) st[4 + i] = le32(key, i * 4);
        for (int i = 0; i < 4; i++) st[12 + i] = le32(nonce16, i * 4);
        doubleRounds(st, 5);
        putLe32(out, 0, st[0]);
        putLe32(out, 4, st[1]);
        putLe32(out, 8, st[2]);
        putLe32(out, 12, st[3]);
        putLe32(out, 16, st[12]);
        putLe32(out, 20, st[13]);
        putLe32(out, 24, st[14]);
        putLe32(out, 28, st[15]);
    }

    static byte[] hchacha10(byte[] key, byte[] nonce16) {
        byte[] out = new byte[32];
        hchacha10Into(key, nonce16, out, new int[16]);
        return out;
    }

    private static void chacha8BlockInto(byte[] key, long counter, int nonceLo, int nonceHi,
                                         byte[] out, int[] st, int[] w) {
        System.arraycopy(SIGMA, 0, st, 0, 4);
        for (int i = 0; i < 8; i++) st[4 + i] = le32(key, i * 4);
        st[12] = (int) counter;
        st[13] = (int) (counter >>> 32);
        st[14] = nonceLo;
        st[15] = nonceHi;
        System.arraycopy(st, 0, w, 0, 16);
        doubleRounds(w, 4);
        for (int i = 0; i < 16; i++) putLe32(out, i * 4, w[i] + st[i]);
    }

    static byte[] chacha8Block(byte[] key, long counter, byte[] nonce8) {
        byte[] out = new byte[64];
        int[] st = new int[16], w = new int[16];
        chacha8BlockInto(key, counter, le32(nonce8, 0), le32(nonce8, 4), out, st, w);
        return out;
    }

    /**
     * Poly1305 using 26-bit limbs (no BigInteger / per-block allocations).
     * RFC 8439 / poly1305-donna 64-bit arithmetic.
     */
    private static void poly1305Into(byte[] msg, int off, int len, byte[] key, int keyOff,
                                     byte[] out, int outOff) {
        final long M26 = 0x3ffffffL;
        long r0 = (le32(key, keyOff) & 0xffffffffL) & 0x3ffffffL;
        long r1 = ((le32(key, keyOff + 3) & 0xffffffffL) >>> 2) & 0x3ffff03L;
        long r2 = ((le32(key, keyOff + 6) & 0xffffffffL) >>> 4) & 0x3ffc0ffL;
        long r3 = ((le32(key, keyOff + 9) & 0xffffffffL) >>> 6) & 0x3f03fffL;
        long r4 = ((le32(key, keyOff + 12) & 0xffffffffL) >>> 8) & 0x00fffffL;
        long s1 = r1 * 5, s2 = r2 * 5, s3 = r3 * 5, s4 = r4 * 5;
        long h0 = 0, h1 = 0, h2 = 0, h3 = 0, h4 = 0;
        byte[] block = new byte[16];
        for (int i = 0; i < len; i += 16) {
            int n = Math.min(16, len - i);
            System.arraycopy(msg, off + i, block, 0, n);
            long hibit;
            if (n == 16) {
                hibit = 1L << 24;
            } else {
                for (int k = n; k < 16; k++) block[k] = 0;
                block[n] = 1;
                hibit = 0;
            }
            h0 += (le32(block, 0) & 0xffffffffL) & M26;
            h1 += ((le32(block, 3) & 0xffffffffL) >>> 2) & M26;
            h2 += ((le32(block, 6) & 0xffffffffL) >>> 4) & M26;
            h3 += ((le32(block, 9) & 0xffffffffL) >>> 6) & M26;
            h4 += (((le32(block, 12) & 0xffffffffL) >>> 8) & M26) | hibit;

            long d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1;
            long d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2;
            long d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3;
            long d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4;
            long d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0;

            h0 = d0 & M26;
            d1 += d0 >>> 26;
            h1 = d1 & M26;
            d2 += d1 >>> 26;
            h2 = d2 & M26;
            d3 += d2 >>> 26;
            h3 = d3 & M26;
            d4 += d3 >>> 26;
            h4 = d4 & M26;
            h0 += (d4 >>> 26) * 5;
            h1 += h0 >>> 26;
            h0 &= M26;
        }
        long c;
        c = h1 >>> 26; h1 &= M26;
        h2 += c; c = h2 >>> 26; h2 &= M26;
        h3 += c; c = h3 >>> 26; h3 &= M26;
        h4 += c; c = h4 >>> 26; h4 &= M26;
        h0 += c * 5; c = h0 >>> 26; h0 &= M26;
        h1 += c;

        // Compute h + 5 - 2^130 and select it if h >= p (constant time).
        long g0 = h0 + 5; c = g0 >>> 26; g0 &= M26;
        long g1 = h1 + c; c = g1 >>> 26; g1 &= M26;
        long g2 = h2 + c; c = g2 >>> 26; g2 &= M26;
        long g3 = h3 + c; c = g3 >>> 26; g3 &= M26;
        long g4 = h4 + c - (1L << 26);
        long mask = (g4 >>> 63) - 1L;
        long nmask = ~mask;
        g0 &= mask; g1 &= mask; g2 &= mask; g3 &= mask; g4 &= mask;
        h0 = (h0 & nmask) | g0;
        h1 = (h1 & nmask) | g1;
        h2 = (h2 & nmask) | g2;
        h3 = (h3 & nmask) | g3;
        h4 = (h4 & nmask) | g4;

        int w0 = (int) (h0 | (h1 << 26));
        int w1 = (int) ((h1 >>> 6) | (h2 << 20));
        int w2 = (int) ((h2 >>> 12) | (h3 << 14));
        int w3 = (int) ((h3 >>> 18) | (h4 << 8));
        long k0 = le32(key, keyOff + 16) & 0xffffffffL;
        long k1 = le32(key, keyOff + 20) & 0xffffffffL;
        long k2 = le32(key, keyOff + 24) & 0xffffffffL;
        long k3 = le32(key, keyOff + 28) & 0xffffffffL;
        long f0 = (w0 & 0xffffffffL) + k0; long carry = f0 >>> 32;
        long f1 = (w1 & 0xffffffffL) + k1 + carry; carry = f1 >>> 32;
        long f2 = (w2 & 0xffffffffL) + k2 + carry; carry = f2 >>> 32;
        long f3 = (w3 & 0xffffffffL) + k3 + carry;
        putLe32(out, outOff, (int) f0);
        putLe32(out, outOff + 4, (int) f1);
        putLe32(out, outOff + 8, (int) f2);
        putLe32(out, outOff + 12, (int) f3);
    }

    static byte[] poly1305(byte[] msg, int off, int len, byte[] key) {
        byte[] out = new byte[16];
        poly1305Into(msg, off, len, key, 0, out, 0);
        return out;
    }

    /** Reusable scratch for decrypting server frames (not thread-safe). */
    static final class SecretBoxOpener {
        private final int[] st = new int[16];
        private final int[] w = new int[16];
        private final byte[] sub = new byte[32];
        private final byte[] ks = new byte[64];
        private final byte[] tag = new byte[16];

        /** Opens the SecretBox; returns null if the Poly1305 tag does not match. */
        byte[] open(byte[] key, byte[] nonce, byte[] cipher) {
            if (key == null || key.length != 32 || nonce == null || nonce.length < 24
                    || cipher == null || cipher.length < 16) {
                return null;
            }
            int ctLen = cipher.length - 16;
            hchacha10Into(key, nonce, sub, st);
            int nonceLo = le32(nonce, 16);
            int nonceHi = le32(nonce, 20);
            chacha8BlockInto(sub, 0, nonceLo, nonceHi, ks, st, w);
            poly1305Into(cipher, 16, ctLen, ks, 0, tag, 0);
            int diff = 0;
            for (int i = 0; i < 16; i++) diff |= (tag[i] ^ cipher[i]) & 0xFF;
            if (diff != 0) return null;
            byte[] out = new byte[ctLen];
            int n = Math.min(32, ctLen);
            for (int i = 0; i < n; i++) out[i] = (byte) (cipher[16 + i] ^ ks[32 + i]);
            int off = n;
            long ctr = 1;
            while (off < ctLen) {
                chacha8BlockInto(sub, ctr, nonceLo, nonceHi, ks, st, w);
                int chunk = Math.min(64, ctLen - off);
                for (int i = 0; i < chunk; i++) {
                    out[off + i] = (byte) (cipher[16 + off + i] ^ ks[i]);
                }
                off += chunk;
                ctr++;
            }
            return out;
        }
    }

    /** Opens the SecretBox; returns null if the Poly1305 tag does not match. */
    static byte[] secretboxOpen(byte[] key, byte[] nonce, byte[] cipher) {
        return new SecretBoxOpener().open(key, nonce, cipher);
    }

    static final class RC4Stream {
        private final int[] s = new int[256];
        private int i = 0;
        private int j = 0;

        RC4Stream(byte[] key, int drop) {
            for (int k = 0; k < 256; k++) s[k] = k;
            int jj = 0;
            for (int k = 0; k < 256; k++) {
                jj = (jj + s[k] + (key[k % key.length] & 0xFF)) & 255;
                int t = s[k];
                s[k] = s[jj];
                s[jj] = t;
            }
            skip(drop);
        }

        void skip(int n) {
            int ii = i, jj = j;
            for (int idx = 0; idx < n; idx++) {
                ii = (ii + 1) & 255;
                jj = (jj + s[ii]) & 255;
                int t = s[ii];
                s[ii] = s[jj];
                s[jj] = t;
            }
            i = ii;
            j = jj;
        }

        void cryptInPlace(byte[] data, int off, int len) {
            int ii = i, jj = j;
            int end = off + len;
            for (int idx = off; idx < end; idx++) {
                ii = (ii + 1) & 255;
                jj = (jj + s[ii]) & 255;
                int t = s[ii];
                s[ii] = s[jj];
                s[jj] = t;
                data[idx] = (byte) (data[idx] ^ s[(s[ii] + s[jj]) & 255]);
            }
            i = ii;
            j = jj;
        }

        byte[] crypt(byte[] data) {
            byte[] out = Arrays.copyOf(data, data.length);
            cryptInPlace(out, 0, out.length);
            return out;
        }
    }

    static byte[] hexToBytes(String hex) {
        if (hex == null) throw new IllegalArgumentException("null hex");
        int n = hex.length();
        if ((n & 1) != 0) throw new IllegalArgumentException("odd hex length");
        byte[] out = new byte[n / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = hexVal(hex.charAt(i * 2));
            int lo = hexVal(hex.charAt(i * 2 + 1));
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static int hexVal(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        throw new IllegalArgumentException("bad hex char");
    }
}
