package com.farberniv.dronesim;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.util.ArrayList;
import java.util.List;

/** The remote as a device of the phone. Tries every pipe it has until one of them answers with sticks, then keeps asking that one. */
final class Host extends Thread {
    interface State {
        void set(Host h, int state);
    }

    private static final class Pipe {
        UsbInterface ctl, data;
        UsbEndpoint in, out;
    }

    private final UsbManager usb;
    private final UsbDevice dev;
    private final Sticks sticks;
    private final State state;
    private final Host before;
    private UsbDeviceConnection c;
    private volatile boolean stop;
    volatile String log = "";
    volatile String head = "-";

    Host(UsbManager usb, UsbDevice dev, Sticks sticks, State state, Host before) {
        super("remote");
        this.usb = usb;
        this.dev = dev;
        this.sticks = sticks;
        this.state = state;
        this.before = before;
        setPriority(MAX_PRIORITY);
    }

    void end() {
        stop = true;
    }

    static String shape(UsbDevice d) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            s.append(' ').append(f.getId()).append(':').append(f.getInterfaceClass()).append('/').append(f.getInterfaceSubclass()).append('(');
            for (int k = 0; k < f.getEndpointCount(); k++) {
                UsbEndpoint e = f.getEndpoint(k);
                s.append(e.getDirection() == UsbConstants.USB_DIR_IN ? 'i' : 'o').append(e.getType());
            }
            s.append(')');
        }
        return s.toString();
    }

    private List<Pipe> pipes() {
        List<Pipe> l = new ArrayList<>();
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface f = dev.getInterface(i);
            int cl = f.getInterfaceClass();
            if (cl != UsbConstants.USB_CLASS_CDC_DATA && cl != UsbConstants.USB_CLASS_VENDOR_SPEC) continue;
            Pipe p = new Pipe();
            p.data = f;
            for (int k = 0; k < f.getEndpointCount(); k++) {
                UsbEndpoint e = f.getEndpoint(k);
                if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (e.getDirection() == UsbConstants.USB_DIR_IN) {
                    if (p.in == null) p.in = e;
                } else if (p.out == null) p.out = e;
            }
            if (p.in == null || p.out == null) continue;
            if (cl == UsbConstants.USB_CLASS_CDC_DATA) for (int k = 0; k < dev.getInterfaceCount(); k++) {
                UsbInterface g = dev.getInterface(k);
                if (g.getInterfaceClass() == UsbConstants.USB_CLASS_COMM && g.getId() == f.getId() - 1) p.ctl = g;
            }
            l.add(p);
        }
        return l;
    }

    @Override
    public void run() {
        try {
            if (before != null) before.join(1500);
            while (!stop) {
                round();
                if (!stop) sleep(1000);
            }
        } catch (InterruptedException e) {
            log += " interrupted";
        } catch (RuntimeException e) {
            log += " " + e;
            state.set(this, MainActivity.NONE);
        }
    }

    private void round() throws InterruptedException {
        c = usb.openDevice(dev);
        if (c == null) {
            log = "open no";
            state.set(this, MainActivity.BUSY);
            return;
        }
        StringBuilder s = new StringBuilder("open ok");
        int held = 0;
        try {
            List<Pipe> l = pipes();
            if (l.isEmpty()) s.append(", no pipe");
            for (Pipe p : l) {
                if (stop) return;
                /* true: the phone's own driver has to let go */
                boolean k = p.ctl == null || c.claimInterface(p.ctl, true), d = c.claimInterface(p.data, true);
                s.append(", ").append(p.data.getId()).append(k && d ? " claimed" : d ? " half" : " refused");
                log = s.toString();
                if (d) {
                    held++;
                    state.set(this, MainActivity.OPEN);
                    long was = sticks.bytes;
                    boolean ok = talk(p);
                    s.append(' ').append(sticks.bytes - was).append('b').append(ok ? " sticks" : " silent");
                    log = s.toString();
                    c.releaseInterface(p.data);
                    if (ok) return;
                }
                if (p.ctl != null && k) c.releaseInterface(p.ctl);
            }
            if (held == 0 && !l.isEmpty()) state.set(this, MainActivity.BUSY);
        } finally {
            c.close();
        }
    }

    private boolean send(Pipe p, byte[] b) {
        return c.bulkTransfer(p.out, b, b.length, 250) == b.length;
    }

    /** true when sticks came through; returns when they stop or never start */
    private boolean talk(final Pipe p) throws InterruptedException {
        if (p.ctl != null) {
            c.controlTransfer(0x21, 0x20, 0, p.ctl.getId(), new byte[]{0, (byte) 0xc2, 1, 0, 0, 0, 8}, 7, 300);
            c.controlTransfer(0x21, 0x22, 3, p.ctl.getId(), null, 0, 300);
        }
        final Duml duml = new Duml(sticks);
        final boolean[] off = {false};
        Thread ear = new Thread(() -> {
            byte[] b = new byte[16384];
            while (!off[0]) {
                int n = c.bulkTransfer(p.in, b, b.length, 200);
                if (n > 0) {
                    if ("-".equals(head)) head = MainActivity.hex(b, Math.min(n, 24));
                    duml.feed(b, n);
                    sticks.feed(b, n);
                } else if (n < 0) try {
                    sleep(2);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "remote ear");
        ear.setPriority(MAX_PRIORITY);
        ear.start();
        long first = sticks.count, last = first, heard = now(), wake = 0;
        try {
            for (int i = 0; !stop; i++) {
                long t = now();
                if (sticks.count != last) {
                    last = sticks.count;
                    heard = t;
                }
                if (t - heard > (last == first ? 1500 : 2600)) break;
                /* the mode that makes it answer: asked for at the start, and again if it went quiet */
                if (t - heard > 800 || i == 0) if (t - wake > 1000) {
                    wake = t;
                    send(p, duml.pack(0x24, 1));
                }
                send(p, duml.pack(1));
                if (i % 5 == 4) send(p, duml.pack(0x27));
                sleep(last == first ? 60 : 10);
            }
            send(p, duml.pack(0x24, 0));
        } finally {
            off[0] = true;
            ear.join(600);
        }
        return last != first;
    }

    private static long now() {
        return System.nanoTime() / 1000000;
    }
}
