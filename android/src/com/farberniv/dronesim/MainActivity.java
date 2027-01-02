package com.farberniv.dronesim;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;

/** The simulator in a full screen page, plus the two things a page cannot do: read the remote through its upper socket (it only listens), and put photos and films into the gallery of the phone. */
public final class MainActivity extends Activity {
    /** is the app on the screen now */
    private boolean shown;
    private static final String TAG = "DroneSim";
    private static final String ASK = "com.farberniv.dronesim.USB";
    private static final String HOME = "https://sim.local/";
    static final int NONE = 0, ASKING = 1, OPEN = 2, BUSY = 3;

    private WebView web;
    private UsbManager usb;
    private final Sticks sticks = new Sticks();
    private final Shelf shelf = new Shelf(this);
    private volatile int state = NONE;
    private volatile String name = "";
    private ParcelFileDescriptor fd;
    private Thread reader;
    private volatile Host host;
    private Host last;
    private volatile String event = "-", head = "-", seen = "";
    private final Handler clock = new Handler(Looper.getMainLooper());

    /** a remote that shows up without an announcement is still picked up; a new one is asked about only once */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            UsbAccessory a = remote();
            UsbDevice d = device();
            String now = a != null ? a.getManufacturer() + "/" + a.getModel() : d != null ? d.getDeviceName() : "";
            boolean may = a != null ? usb.hasPermission(a) : d != null && usb.hasPermission(d);
            if (!now.isEmpty() && state == NONE && (may || !now.equals(seen))) connect();
            seen = now;
            clock.postDelayed(this, 1500);
        }
    };

    private final BroadcastReceiver ear = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (UsbManager.ACTION_USB_ACCESSORY_DETACHED.equals(i.getAction())) {
                close();
                state = NONE;
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())) {
                if (device() == null && host != null) {
                    close();
                    state = NONE;
                }
            } else if (ASK.equals(i.getAction())) {
                if (state == ASKING) state = NONE;
                UsbAccessory a = remote();
                UsbDevice d = device();
                boolean yes = a != null ? usb.hasPermission(a) : d != null && usb.hasPermission(d);
                event = yes ? "permission yes" : "permission no";
                if (yes) connect();
            }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        usb = (UsbManager) getSystemService(Context.USB_SERVICE);
        IntentFilter f = new IntentFilter(ASK);
        f.addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(ear, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(ear, f);
        page();
        connect();
        clock.postDelayed(watch, 1500);
    }

    private void page() {
        web = new WebView(this);
        web.setBackgroundColor(0xff000000);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "RCAPP");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.i(TAG, "page: " + m.message());
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            /** the page and its files come out of the app itself; only the weather of now is asked from the net */
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!u.toString().startsWith("http")) return null;
                if ("sim.local".equals(u.getHost()) && "/".equals(u.getPath())) {
                    try {
                        return new WebResourceResponse("text/html", "utf-8", getAssets().open("sim.html"));
                    } catch (IOException e) {
                        Log.e(TAG, "page is missing", e);
                    }
                }
                if ("sim.local".equals(u.getHost()) && u.getPath() != null && u.getPath().matches("/d/[A-Za-z0-9_.]+")) {
                    try {
                        return new WebResourceResponse(u.getPath().endsWith(".webp") ? "image/webp" : "text/plain", null, getAssets().open(u.getPath().substring(1)));
                    } catch (IOException e) {
                        Log.e(TAG, "file is missing " + u.getPath(), e);
                    }
                }
                if ("api.open-meteo.com".equals(u.getHost()) && "https".equals(u.getScheme())) return null;
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.getUrl().toString().startsWith(HOME);
            }

            /** a phone that ran out of memory: start the page again instead of closing */
            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                v.destroy();
                page();
                return true;
            }
        });
        setContentView(web);
        full();
        web.loadUrl(HOME);
    }

    private void full() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean on) {
        super.onWindowFocusChanged(on);
        if (on) full();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        connect();
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = true;
        web.onResume();
        web.evaluateJavascript("self.appSleep&&appSleep(false)", null);
        full();
        if (state != ASKING) connect();
    }

    @Override
    protected void onPause() {
        shown = false;
        // the page has to hear it before it is put to sleep, or the sound goes on until the player is back
        web.evaluateJavascript("self.appSleep&&appSleep(true)", r -> {
            if (!shown && !isDestroyed()) web.onPause();
        });
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(ear);
        clock.removeCallbacks(watch);
        close();
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("!!(self.appBack&&appBack())", r -> {
            if (!"true".equals(r)) finish();
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] what, int[] r) {
        if (code == Shelf.CODE) shelf.answered(r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED);
    }

    private UsbAccessory remote() {
        UsbAccessory[] l = usb.getAccessoryList();
        if (l == null || l.length == 0) return null;
        for (UsbAccessory a : l) if ("DJI".equalsIgnoreCase(a.getManufacturer())) return a;
        return l[0];
    }

    /** the same remote when the phone is the one that runs the cable */
    private UsbDevice device() {
        for (UsbDevice d : usb.getDeviceList().values()) if (d.getVendorId() == 0x2ca3) return d;
        return null;
    }

    private PendingIntent answer() {
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        return PendingIntent.getBroadcast(this, 0, new Intent(ASK).setPackage(getPackageName()), flags);
    }

    private void connect() {
        if (state == OPEN) return;
        UsbAccessory a = remote();
        if (a == null) {
            UsbDevice d = device();
            if (d == null) {
                state = NONE;
                return;
            }
            name = String.valueOf(d.getProductName()).replace(';', ' ');
            if (usb.hasPermission(d)) {
                if (host != null && host.isAlive() && state == BUSY) return;
                close();
                sticks.clear();
                event = "device";
                state = OPEN;
                host = new Host(usb, d, sticks, (h, s) -> {
                    if (host == h) state = s;
                }, last);
                last = host;
                host.start();
                return;
            }
            state = ASKING;
            usb.requestPermission(d, answer());
            return;
        }
        name = String.valueOf(a.getModel()).replace(';', ' ');
        if (usb.hasPermission(a)) {
            open(a);
            return;
        }
        state = ASKING;
        usb.requestPermission(a, answer());
    }

    private synchronized void open(UsbAccessory a) {
        close();
        try {
            fd = usb.openAccessory(a);
        } catch (RuntimeException e) {
            Log.w(TAG, "open", e);
            event = "open: " + e.getClass().getSimpleName();
            fd = null;
        }
        if (fd == null) {
            state = BUSY;
            return;
        }
        sticks.clear();
        head = "-";
        event = "opened";
        state = OPEN;
        final ParcelFileDescriptor mine = fd;
        reader = new Thread(() -> listen(mine), "remote");
        reader.setPriority(Thread.MAX_PRIORITY);
        reader.start();
    }

    private void listen(ParcelFileDescriptor mine) {
        byte[] b = new byte[16384];
        try (FileInputStream in = new FileInputStream(mine.getFileDescriptor())) {
            for (int n; fd == mine && (n = in.read(b)) >= 0; ) {
                if ("-".equals(head) && n > 0) head = hex(b, Math.min(n, 24));
                sticks.feed(b, n);
            }
        } catch (IOException e) {
            Log.i(TAG, "remote is gone: " + e.getMessage());
            event = "read: " + e.getMessage();
        }
        if (fd == mine) state = NONE;
    }

    static String hex(byte[] b, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(String.format("%02x ", b[i] & 255));
        return s.toString();
    }

    /** what the phone says about its plug, to be read off a photo of the screen when the remote does not connect */
    private String report() {
        Intent s = registerReceiver(null, new IntentFilter("android.hardware.usb.action.USB_STATE"));
        boolean cable = s != null && s.getBooleanExtra("connected", false);
        StringBuilder acc = new StringBuilder(), dev = new StringBuilder();
        boolean reversed = false;
        Host h = host;
        UsbAccessory[] l = usb.getAccessoryList();
        if (l != null) for (UsbAccessory a : l)
            acc.append(' ').append(a.getManufacturer()).append('/').append(a.getModel()).append(usb.hasPermission(a) ? " (ok)" : " (no permission)");
        for (UsbDevice d : usb.getDeviceList().values()) {
            if (d.getVendorId() == 0x2ca3) reversed = true;
            dev.append(String.format(" %04x:%04x %s", d.getVendorId(), d.getProductId(), d.getProductName()))
                    .append(usb.hasPermission(d) ? " (ok)" : " (no permission)").append(Host.shape(d));
        }
        String say = reversed ? "הטלפון מזהה את השלט (דרך שנייה)"
                : acc.length() > 0 ? "הטלפון מזהה את השלט"
                : cable ? "יש חיבור, אבל השלט לא הציג את עצמו. כבה והדלק את השלט"
                : "הטלפון לא מרגיש חיבור. נסה להפוך את הכבל";
        String v = "?";
        try {
            v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            Log.i(TAG, "version: " + e.getMessage());
        }
        return say + "\nversion " + v + " · android " + Build.VERSION.RELEASE + " · " + Build.MANUFACTURER + " " + Build.MODEL
                + "\nusb connected=" + cable + " configured=" + (s != null && s.getBooleanExtra("configured", false))
                + " accessory=" + (s != null && s.getBooleanExtra("accessory", false))
                + "\naccessories:" + (acc.length() > 0 ? acc : " none") + "\ndevices:" + (dev.length() > 0 ? dev : " none")
                + "\nstate " + state + " · " + event
                + (h == null ? "" : "\nlog " + h.log) + "\ndata " + (h == null ? head : h.head) + " · " + sticks.bytes + "b";
    }

    private synchronized void close() {
        if (host != null) host.end();
        host = null;
        ParcelFileDescriptor f = fd;
        fd = null;
        if (f != null) try {
            f.close();
        } catch (IOException e) {
            Log.i(TAG, "close: " + e.getMessage());
        }
    }

    private final class Bridge {
        @JavascriptInterface
        public String read() {
            return sticks.line(state, name);
        }

        @JavascriptInterface
        public String diag() {
            try {
                return report();
            } catch (RuntimeException e) {
                return "diag: " + e;
            }
        }

        @JavascriptInterface
        public String saveStart(String name, String mime) {
            return shelf.start(name, mime);
        }

        @JavascriptInterface
        public boolean savePart(String piece) {
            return shelf.part(piece);
        }

        @JavascriptInterface
        public String saveEnd(boolean good) {
            return shelf.end(good);
        }

        /** a photo or a film that is already in the gallery goes to a friend, through the phone's own list of apps */
        @JavascriptInterface
        public void share(String uri, String mime) {
            if (uri == null || !uri.startsWith("content://media/")) return;
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivity(Intent.createChooser(i, "לשלוח לחבר"));
                } catch (RuntimeException e) {
                    Log.w(TAG, "share", e);
                }
            });
        }

        @JavascriptInterface
        public void connect() {
            runOnUiThread(() -> {
                close();
                state = NONE;
                MainActivity.this.connect();
            });
        }
    }
}
