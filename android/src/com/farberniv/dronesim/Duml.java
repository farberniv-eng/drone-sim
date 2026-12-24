package com.farberniv.dronesim;

import java.util.Arrays;

/** DJI's own packets, used when the phone is the one that runs the cable: the phone asks for the sticks, the remote answers. */
final class Duml {
    private final byte[] buf = new byte[4096];
    private int n, seq;
    private final Sticks out;

    Duml(Sticks out) {
        this.out = out;
    }

    static int crc(byte[] d, int from, int len, int poly, int c) {
        for (int i = 0; i < len; i++) {
            c ^= d[from + i] & 255;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? c >>> 1 ^ poly : c >>> 1;
        }
        return c;
    }

    synchronized byte[] pack(int id, int... data) {
        int len = 13 + data.length;
        byte[] d = new byte[len];
        seq = seq + 1 & 65535;
        d[0] = 0x55;
        d[1] = (byte) len;
        d[2] = 4;
        d[3] = (byte) crc(d, 0, 3, 0x8c, 0x77);
        d[4] = 0x0a;
        d[5] = 6;
        d[6] = (byte) seq;
        d[7] = (byte) (seq >> 8);
        d[8] = 0x40;
        d[9] = 6;
        d[10] = (byte) id;
        for (int i = 0; i < data.length; i++) d[11 + i] = (byte) data[i];
        int c = crc(d, 0, len - 2, 0x8408, 0x3692);
        d[len - 2] = (byte) c;
        d[len - 1] = (byte) (c >> 8);
        return d;
    }

    void clear() {
        n = 0;
    }

    void feed(byte[] d, int len) {
        for (int at = 0; at < len; ) {
            int k = Math.min(len - at, buf.length - n);
            System.arraycopy(d, at, buf, n, k);
            at += k;
            n += k;
            scan();
        }
    }

    private void scan() {
        int i = 0;
        while (i < n) {
            if (buf[i] != 0x55) {
                i++;
                continue;
            }
            if (n - i < 4) break;
            int len = buf[i + 1] & 255 | (buf[i + 2] & 3) << 8;
            if (len < 13 || crc(buf, i, 3, 0x8c, 0x77) != (buf[i + 3] & 255)) {
                i++;
                continue;
            }
            if (n - i < len) break;
            if (crc(buf, i, len - 2, 0x8408, 0x3692) != (buf[i + len - 2] & 255 | (buf[i + len - 1] & 255) << 8)) {
                i++;
                continue;
            }
            got(Arrays.copyOfRange(buf, i, i + len));
            i += len;
        }
        System.arraycopy(buf, i, buf, 0, n - i);
        n -= i;
    }

    private static int stick(byte[] p, int o) {
        if (o + 2 > p.length - 2) return -1;
        int u = p[o] & 255 | (p[o + 1] & 255) << 8;
        return u >= 300 && u <= 1750 ? u : -1;
    }

    private void got(byte[] p) {
        if (p[9] != 6 || (p[8] & 0xa0) == 0) return;
        if (p[10] == 1) {
            /* the first value sits one byte earlier on the remotes with a screen */
            for (int o = 13; o >= 12; o--) {
                int[] v = new int[5];
                boolean ok = true;
                for (int k = 0; k < 5; k++) {
                    v[k] = stick(p, o + k * 3);
                    if (k < 4 && v[k] < 0) ok = false;
                }
                if (!ok) continue;
                if (v[4] < 0) v[4] = 1024;
                out.sticks(v);
                return;
            }
        } else if (p[10] == 0x27 && p.length >= 32) {
            int b = p[29] & 255;
            boolean shot = (b & 0x60) == 0x60;
            out.buttons(p[28] & 0x30 | ((b & 0x80) != 0 ? 8 : 0), (shot ? 0x40 : 0) | ((b & 2) != 0 ? 0x10 : 0) | ((b & 4) != 0 && !shot ? 1 : 0));
        }
    }
}
