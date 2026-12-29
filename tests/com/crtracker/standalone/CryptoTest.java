package com.crtracker.standalone;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Random;

final class CryptoTest {
    private CryptoTest() {}

    private static final BigInteger POLY_P = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5));
    private static final BigInteger POLY_MASK =
            new BigInteger("0ffffffc0ffffffc0ffffffc0fffffff", 16);
    private static final BigInteger MASK128 = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE);

    private static BigInteger leInt(byte[] b, int off, int len) {
        byte[] rev = new byte[len];
        for (int i = 0; i < len; i++) rev[i] = b[off + len - 1 - i];
        return new BigInteger(1, rev);
    }

    private static byte[] leBytes(BigInteger v, int len) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            int bi = be.length - 1 - i;
            out[i] = bi >= 0 ? be[bi] : 0;
        }
        return out;
    }

    /** Independent BigInteger reference for Poly1305. */
    private static byte[] polyRef(byte[] msg, int off, int len, byte[] key) {
        BigInteger r = leInt(key, 0, 16).and(POLY_MASK);
        BigInteger s = leInt(key, 16, 16);
        BigInteger acc = BigInteger.ZERO;
        for (int i = 0; i < len; i += 16) {
            int n = Math.min(16, len - i);
            byte[] block = new byte[n + 1];
            System.arraycopy(msg, off + i, block, 0, n);
            block[n] = 1;
            acc = acc.add(leInt(block, 0, block.length)).multiply(r).mod(POLY_P);
        }
        return leBytes(acc.add(s).and(MASK128), 16);
    }

    private static byte[] hex(String s) { return Crypto.hexToBytes(s); }

    private static byte[] seal(byte[] key, byte[] nonce, byte[] pt) {
        byte[] sub = Crypto.hchacha10(key, nonce);
        byte[] nonce8 = Arrays.copyOfRange(nonce, 16, 24);
        byte[] ks0 = Crypto.chacha8Block(sub, 0, nonce8);
        byte[] polyKey = Arrays.copyOfRange(ks0, 0, 32);
        byte[] ct = new byte[16 + pt.length];
        int n = Math.min(32, pt.length);
        for (int i = 0; i < n; i++) ct[16 + i] = (byte) (pt[i] ^ ks0[32 + i]);
        int off = n;
        long ctr = 1;
        while (off < pt.length) {
            byte[] ks = Crypto.chacha8Block(sub, ctr, nonce8);
            int chunk = Math.min(64, pt.length - off);
            for (int i = 0; i < chunk; i++) ct[16 + off + i] = (byte) (pt[off + i] ^ ks[i]);
            off += chunk;
            ctr++;
        }
        byte[] tag = Crypto.poly1305(ct, 16, pt.length, polyKey);
        System.arraycopy(tag, 0, ct, 0, 16);
        return ct;
    }

    private static byte[] rc4Ref(byte[] key, int drop, byte[] data) {
        int[] s = new int[256];
        for (int i = 0; i < 256; i++) s[i] = i;
        int j = 0;
        for (int i = 0; i < 256; i++) {
            j = (j + s[i] + (key[i % key.length] & 0xFF)) & 255;
            int t = s[i]; s[i] = s[j]; s[j] = t;
        }
        int i = 0; j = 0;
        for (int k = 0; k < drop; k++) {
            i = (i + 1) & 255; j = (j + s[i]) & 255;
            int t = s[i]; s[i] = s[j]; s[j] = t;
        }
        byte[] out = new byte[data.length];
        for (int k = 0; k < data.length; k++) {
            i = (i + 1) & 255; j = (j + s[i]) & 255;
            int t = s[i]; s[i] = s[j]; s[j] = t;
            out[k] = (byte) (data[k] ^ s[(s[i] + s[j]) & 255]);
        }
        return out;
    }

    static void poly1305(TestSupport t) {
        byte[] key = hex("85d6be7857556d337f4452fe42d506a80103808afb0db2fd4abff6af4149f51b");
        byte[] msg = "Cryptographic Forum Research Group".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] expected = hex("a8061dc1305136c6c22b8baf0c0127a9");
        t.check(Arrays.equals(expected, Crypto.poly1305(msg, 0, msg.length, key)), "RFC 7539 Poly1305 vector");
        t.check(Arrays.equals(expected, polyRef(msg, 0, msg.length, key)), "reference sanity");

        Random rnd = new Random(1234567L);
        int[] lengths = {0, 1, 7, 15, 16, 17, 31, 32, 33, 47, 63, 64, 65, 127, 128, 129, 255, 511, 1024};
        for (int len : lengths) {
            for (int rep = 0; rep < 3; rep++) {
                byte[] k = new byte[32]; rnd.nextBytes(k);
                byte[] m = new byte[len]; rnd.nextBytes(m);
                byte[] got = Crypto.poly1305(m, 0, m.length, k);
                byte[] ref = polyRef(m, 0, m.length, k);
                t.check(Arrays.equals(ref, got), "Poly1305 random len=" + len);
            }
        }
        // Non-zero offset into message array (used by secretbox on ciphertext).
        byte[] buf = new byte[53]; rnd.nextBytes(buf);
        byte[] k = new byte[32]; rnd.nextBytes(k);
        t.check(Arrays.equals(polyRef(buf, 16, 37, k), Crypto.poly1305(buf, 16, 37, k)),
                "Poly1305 offset");
    }

    static void secretbox(TestSupport t) {
        Random rnd = new Random(7654321L);
        int[] lengths = {0, 1, 7, 15, 16, 31, 32, 33, 47, 63, 64, 65, 95, 97, 128, 199, 256, 513};
        for (int len : lengths) {
            byte[] key = new byte[32]; rnd.nextBytes(key);
            byte[] nonce = new byte[24]; rnd.nextBytes(nonce);
            byte[] pt = new byte[len]; rnd.nextBytes(pt);
            byte[] ct = seal(key, nonce, pt);
            byte[] opened = Crypto.secretboxOpen(key, nonce, ct);
            t.check(opened != null && Arrays.equals(pt, opened), "secretbox roundtrip len=" + len);
            byte[] badTag = ct.clone(); badTag[rnd.nextInt(16)] ^= 1;
            t.check(Crypto.secretboxOpen(key, nonce, badTag) == null, "secretbox rejects bad tag len=" + len);
            if (len > 0) {
                byte[] badCt = ct.clone(); badCt[16 + rnd.nextInt(len)] ^= 1;
                t.check(Crypto.secretboxOpen(key, nonce, badCt) == null, "secretbox rejects bad ciphertext len=" + len);
            }
        }
        byte[] key = new byte[32], nonce = new byte[24], shortCt = new byte[15];
        t.check(Crypto.secretboxOpen(null, nonce, shortCt) == null, "secretbox null key");
        t.check(Crypto.secretboxOpen(new byte[31], nonce, shortCt) == null, "secretbox short key");
        t.check(Crypto.secretboxOpen(key, new byte[23], shortCt) == null, "secretbox short nonce");
        t.check(Crypto.secretboxOpen(key, nonce, shortCt) == null, "secretbox short ciphertext");
    }

    static void rc4(TestSupport t) {
        Random rnd = new Random(424242L);
        for (int test = 0; test < 80; test++) {
            byte[] key = new byte[8 + rnd.nextInt(48)]; rnd.nextBytes(key);
            int drop = rnd.nextInt(100);
            byte[] data = new byte[rnd.nextInt(300)]; rnd.nextBytes(data);
            byte[] expected = rc4Ref(key, drop, data);
            Crypto.RC4Stream a = new Crypto.RC4Stream(key, drop);
            byte[] inPlace = data.clone();
            a.cryptInPlace(inPlace, 0, inPlace.length);
            t.check(Arrays.equals(expected, inPlace), "RC4 in-place test " + test);
            Crypto.RC4Stream b = new Crypto.RC4Stream(key, drop);
            byte[] original = data.clone();
            byte[] out = b.crypt(original);
            t.check(Arrays.equals(expected, out), "RC4 copy test " + test);
            t.check(Arrays.equals(data, original), "RC4 crypt must not mutate input");
        }
        // Stream continuity across calls with offsets.
        byte[] key = "0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] data = new byte[100]; new Random(9).nextBytes(data);
        byte[] expected = rc4Ref(key, 5, data);
        Crypto.RC4Stream st = new Crypto.RC4Stream(key, 5);
        byte[] buf = new byte[130];
        System.arraycopy(data, 0, buf, 10, 50);
        System.arraycopy(data, 50, buf, 70, 50);
        st.cryptInPlace(buf, 10, 50);
        st.cryptInPlace(buf, 70, 50);
        t.check(Arrays.equals(Arrays.copyOfRange(expected, 0, 50), Arrays.copyOfRange(buf, 10, 60)),
                "RC4 split in-place continuity part 1");
        t.check(Arrays.equals(Arrays.copyOfRange(expected, 50, 100), Arrays.copyOfRange(buf, 70, 120)),
                "RC4 split in-place continuity part 2");
    }

    static void hex(TestSupport t) {
        byte[] b = Crypto.hexToBytes("00aFfF10");
        t.check(Arrays.equals(new byte[]{0, (byte) 0xAF, (byte) 0xFF, 0x10}, b), "hexToBytes mixed case");
        t.check(Crypto.hexToBytes("").length == 0, "hexToBytes empty");
        boolean threw = false;
        try { Crypto.hexToBytes("abc"); } catch (IllegalArgumentException e) { threw = true; }
        t.check(threw, "hexToBytes odd length throws");
        threw = false;
        try { Crypto.hexToBytes("zz"); } catch (IllegalArgumentException e) { threw = true; }
        t.check(threw, "hexToBytes invalid char throws");
    }
}
