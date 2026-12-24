package com.farberniv.dronesim;

import java.io.ByteArrayOutputStream;
import java.util.Random;

/** A remote in the middle, moved to its ends, cut into random pieces and mixed with other data. */
public final class SticksTest {
    static byte[] frame(int rx, int ry, int ly, int lx, int w, int a, int b) {
        String h = "551a04b10602000000060500040004000400040004001000f603";
        byte[] f = new byte[26];
        for (int i = 0; i < 26; i++) f[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        int[] v = {rx, ry, ly, lx, w};
        for (int i = 0; i < 5; i++) { f[11 + i * 2] = (byte) v[i]; f[12 + i * 2] = (byte) (v[i] >> 8); }
        f[22] = (byte) a; f[23] = (byte) b;
        return f;
    }

    public static void main(String[] x) {
        Sticks s = new Sticks();
        byte[] c = frame(1024, 1024, 1024, 1024, 1024, 0x10, 0);
        s.feed(c, c.length);
        is(s.line(2, "t").equals("2;1;1024;1024;1024;1024;1024;16;0;26;t"), s.line(2, "t"));
        Random r = new Random(5);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int n = 3000;
        for (int i = 0; i < n; i++) {
            o.writeBytes(new byte[]{0x55, (byte) 0xcc, 0x49, 0x57, 26, 0, 0, 0});
            o.writeBytes(frame(364 + r.nextInt(1321), 364, 1684, 1024, 1024, 0x28, 0x51));
            byte[] junk = new byte[r.nextInt(60)];
            r.nextBytes(junk);
            if (junk.length > 2) { junk[junk.length - 1] = 0x55; junk[junk.length - 2] = 0x1a; }
            o.writeBytes(junk);
        }
        o.writeBytes(frame(1684, 364, 1684, 700, 1100, 0x20, 0x40));
        byte[] all = o.toByteArray();
        for (int i = 0; i < all.length; ) {
            int k = Math.min(all.length - i, 1 + r.nextInt(90));
            s.feed(java.util.Arrays.copyOfRange(all, i, i + k), k);
            i += k;
        }
        is(s.count == n + 2, "packets " + s.count);
        is(s.line(2, "").startsWith("2;" + (n + 2) + ";1684;364;1684;700;1100;32;64;"), s.line(2, ""));
        /* the other way round: the phone asks and the remote answers */
        Sticks q = new Sticks();
        Duml du = new Duml(q);
        is(hex(du.pack(1)).equals(PING), hex(du.pack(1)));
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        for (int i = 0; i < 500; i++) {
            z.writeBytes(reply(1, 27, 13, 1684, 364, 1024, 700, 1100));
            byte[] junk = new byte[r.nextInt(40)];
            r.nextBytes(junk);
            z.writeBytes(junk);
        }
        byte[] bt = new byte[34];
        bt[28] = 0x20; bt[29] = 0x62;
        z.writeBytes(seal(bt, 0x27));
        z.writeBytes(reply(1, 27, 12, 364, 1684, 1000, 1024, 1024));
        byte[] w = z.toByteArray();
        for (int i = 0; i < w.length; ) {
            int k = Math.min(w.length - i, 1 + r.nextInt(70));
            du.feed(java.util.Arrays.copyOfRange(w, i, i + k), k);
            i += k;
        }
        is(q.count >= 499, "answers " + q.count);
        is(q.line(2, "").contains(";364;1684;1000;1024;1024;32;80;"), q.line(2, ""));
        System.out.println("ok, answers " + q.count);
        System.out.println("ok, " + s.count + " packets");
    }

    /* what the web version sends, byte for byte */
    static final String PING = "550d04330a060100400601247d";

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    static byte[] seal(byte[] p, int id) {
        p[0] = 0x55; p[1] = (byte) p.length; p[2] = 4;
        p[3] = (byte) Duml.crc(p, 0, 3, 0x8c, 0x77);
        p[8] = (byte) 0x80; p[9] = 6; p[10] = (byte) id;
        int c = Duml.crc(p, 0, p.length - 2, 0x8408, 0x3692);
        p[p.length - 2] = (byte) c; p[p.length - 1] = (byte) (c >> 8);
        return p;
    }

    static byte[] reply(int id, int len, int o, int... v) {
        byte[] p = new byte[len + 4];
        for (int i = 0; i < 5; i++) { p[o + i * 3] = (byte) v[i]; p[o + 1 + i * 3] = (byte) (v[i] >> 8); }
        return seal(p, id);
    }

    static void is(boolean b, String m) { if (!b) throw new AssertionError(m); }
}
