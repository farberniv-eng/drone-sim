package com.farberniv.dronesim;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;

/** Photos and films of the game go to the gallery of the phone, into an album of their own. A file comes over from the page in pieces. */
final class Shelf {
    private static final String ALBUM = "DroneSim";
    private static final int NEVER = 0, WAITING = 1, YES = 2, NO = 3;
    static final int CODE = 7;

    private final Activity a;
    private OutputStream out;
    private Uri uri;
    private int asked = NEVER;

    Shelf(Activity a) {
        this.a = a;
    }

    /** ok: send the pieces. ask: the player is being asked right now (only on old phones), try again soon. no: it cannot be done */
    synchronized String start(String name, String mime) {
        end(false);
        if (Build.VERSION.SDK_INT < 29 && a.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            if (asked == NO) {
                asked = NEVER;
                return "no";
            }
            if (asked != WAITING) {
                asked = WAITING;
                a.runOnUiThread(() -> a.requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, CODE));
            }
            return "ask";
        }
        boolean film = mime.startsWith("video/");
        String n = name.replaceAll("[^A-Za-z0-9_.-]", "_");
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, n);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/" + ALBUM);
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), ALBUM);
                if (!dir.isDirectory() && !dir.mkdirs()) return "no";
                v.put(MediaStore.MediaColumns.DATA, new File(dir, n).getAbsolutePath());
            }
            ContentResolver r = a.getContentResolver();
            uri = r.insert(film ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            out = uri == null ? null : r.openOutputStream(uri);
        } catch (IOException | RuntimeException e) {
            Log.w("DroneSim", "save " + n, e);
        }
        if (out != null) return "ok";
        end(false);
        return "no";
    }

    synchronized boolean part(String piece) {
        if (out == null) return false;
        try {
            out.write(Base64.decode(piece, Base64.DEFAULT));
            return true;
        } catch (IOException | RuntimeException e) {
            Log.w("DroneSim", "piece", e);
            return false;
        }
    }

    /** the address of the finished file, or nothing. A file that was not finished is taken away */
    synchronized String end(boolean good) {
        OutputStream o = out;
        Uri u = uri;
        out = null;
        uri = null;
        boolean ok = good && o != null;
        if (o != null) try {
            o.close();
        } catch (IOException e) {
            ok = false;
        }
        if (u == null) return "";
        try {
            ContentResolver r = a.getContentResolver();
            if (!ok) {
                r.delete(u, null, null);
                return "";
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                r.update(u, v, null, null);
            }
            return u.toString();
        } catch (RuntimeException e) {
            Log.w("DroneSim", "finish", e);
            return "";
        }
    }

    synchronized void answered(boolean yes) {
        asked = yes ? YES : NO;
    }
}
