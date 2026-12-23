package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/** The last animation the phone sent for each style. */
final class WelcomeStore {
    private static final String TAG = "HackuraWelcome";

    static File file(Context context, int style) { return new File(context.getFilesDir(), "welcome-" + style + ".hkw"); }

    /** The saved pack for this style, or null. */
    static WelcomePack load(Context context, int style) {
        File f = file(context, style);
        if (!f.isFile()) return null;
        byte[] start = new byte[(int) Math.min(4096, f.length())];
        try {
            FileInputStream in = new FileInputStream(f);
            try { new java.io.DataInputStream(in).readFully(start); } finally { in.close(); }
            return WelcomePack.header(start);
        } catch (Exception e) { Log.w(TAG, "PACK_BAD " + e); return null; }
    }

    static boolean has(Context context, int style, String id, int revision) {
        WelcomePack p = load(context, style);
        return p != null && p.id.equals(id) && p.revision == revision && p.style == style;
    }

    static boolean save(Context context, int style, byte[] data) {
        AtomicFile target = null;
        FileOutputStream out = null;
        try {
            WelcomePack p = WelcomePack.verified(data);
            if (p.style != style) return false;
            target = new AtomicFile(file(context, style));
            out = target.startWrite();
            out.write(data);
            target.finishWrite(out);
            Log.i(TAG, "PACK_SAVED " + p.id + " rev=" + p.revision + " style=" + style);
            return true;
        } catch (Exception e) {
            if (out != null) target.failWrite(out);
            Log.w(TAG, "PACK_REFUSED " + e);
            return false;
        }
    }
}
