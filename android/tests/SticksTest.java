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
        System.out.println("ok, " + s.count + " packets");
    }

    static void is(boolean b, String m) { if (!b) throw new AssertionError(m); }
}
