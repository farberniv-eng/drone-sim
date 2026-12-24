package com.farberniv.dronesim;

/**
 * Finds the stick packets in what the remote sends through its upper socket.
 * A packet is 26 bytes long and starts with 55 1A 04 B1 06 02; the values are little endian, 364..1684, 1024 in the middle.
 * The bytes come in pieces of any length, so what is left over waits for the next piece.
 */
final class Sticks {
    static final int LEN = 26;
    private static final int[] HEAD = {0x55, 0x1a, 0x04, 0xb1, 0x06, 0x02};
    private final byte[] buf = new byte[LEN];
    private int n;
    volatile long count;
    volatile long bytes;
    final int[] v = {1024, 1024, 1024, 1024, 1024, 0x10, 0};

    synchronized void feed(byte[] d, int len) {
        bytes += len;
        for (int i = 0; i < len; i++) {
            buf[n++] = d[i];
            while (n > 0 && !startsRight()) {
                n--;
                System.arraycopy(buf, 1, buf, 0, n);
            }
            if (n == LEN) {
                take();
                n = 0;
            }
        }
    }

    private boolean startsRight() {
        for (int i = 0; i < Math.min(n, HEAD.length); i++) if ((buf[i] & 0xff) != HEAD[i]) return false;
        return true;
    }

    private int u16(int o) {
        return (buf[o] & 0xff) | (buf[o + 1] & 0xff) << 8;
    }

    private void take() {
        for (int k = 0; k < 4; k++) {
            int u = u16(11 + k * 2);
            if (u < 300 || u > 1750) return;
        }
        for (int k = 0; k < 5; k++) v[k] = u16(11 + k * 2);
        v[5] = buf[22] & 0xff;
        v[6] = buf[23] & 0xff;
        count++;
    }

    synchronized void sticks(int[] x) {
        System.arraycopy(x, 0, v, 0, 5);
        count++;
    }

    synchronized void buttons(int a, int b) {
        v[5] = a;
        v[6] = b;
    }

    /** state;count;right x;right y;left y;left x;wheel;buttons;buttons;bytes;name */
    synchronized String line(int state, String name) {
        StringBuilder s = new StringBuilder(80).append(state).append(';').append(count);
        for (int x : v) s.append(';').append(x);
        return s.append(';').append(bytes).append(';').append(name).toString();
    }

    synchronized void clear() {
        n = 0;
        bytes = 0;
    }
}
