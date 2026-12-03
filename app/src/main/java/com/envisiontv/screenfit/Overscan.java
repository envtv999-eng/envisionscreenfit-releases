package com.envisiontv.screenfit;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Display;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;

/** Shrinks/expands the whole system picture by setting display overscan (edges in physical pixels). */
final class Overscan {
    private Overscan() {}

    private static final String PREFS = "fit";
    private static Object windowManager;
    private static Method setOverscan;
    private static boolean unsealed;

    /** System overscan exists on Android 4.3 through Android 10. Android 11 removed it. */
    static boolean supported() {
        return Build.VERSION.SDK_INT >= 18 && Build.VERSION.SDK_INT <= 29;
    }

    static boolean hasPermission(Context c) {
        return c.checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static int[] load(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new int[]{p.getInt("l", 0), p.getInt("t", 0), p.getInt("r", 0), p.getInt("b", 0)};
    }

    /** Saves the trim together with the resolution it was set at, so it can be rescaled later. */
    static void save(Context c, int[] v) {
        Point p = realSize(c);
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("l", v[0]).putInt("t", v[1]).putInt("r", v[2]).putInt("b", v[3])
                .putInt("w", p.x).putInt("h", p.y)
                .commit(); // written straight away so a power cut can't lose it
    }

    static boolean hasSavedFit(Context c) {
        int[] v = load(c);
        return v[0] + v[1] + v[2] + v[3] > 0;
    }

    /** The saved trim, rescaled to the current output resolution. */
    static int[] loadScaled(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int[] v = load(c);
        int w0 = p.getInt("w", 0), h0 = p.getInt("h", 0);
        Point now = realSize(c);
        if (w0 <= 0 || h0 <= 0 || now.x <= 0 || now.y <= 0 || (w0 == now.x && h0 == now.y)) return v;
        float sx = now.x / (float) w0, sy = now.y / (float) h0;
        return new int[]{Math.round(v[0] * sx), Math.round(v[1] * sy), Math.round(v[2] * sx), Math.round(v[3] * sy)};
    }

    static String applySaved(Context c) {
        if (!supported() || !hasPermission(c)) return "no permission";
        return apply(loadScaled(c));
    }

    static Point realSize(Context c) {
        Point p = new Point();
        try {
            DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
            dm.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
        } catch (Throwable ignored) { }
        return p;
    }

    static boolean adbEnabled(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1;
    }

    /** Turns ADB back off once Screen Fit has its permission (the permission stays). */
    static boolean disableAdb(Context c) {
        try {
            return Settings.Global.putInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, 0);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Applies left, top, right, bottom. Returns null on success, or an error message. */
    static String apply(int[] v) {
        String reflectError;
        try {
            unseal();
            if (setOverscan == null) {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "window");
                Class<?> stub = Class.forName("android.view.IWindowManager$Stub");
                windowManager = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
                setOverscan = windowManager.getClass().getMethod("setOverscan",
                        int.class, int.class, int.class, int.class, int.class);
            }
            setOverscan.invoke(windowManager, Display.DEFAULT_DISPLAY, v[0], v[1], v[2], v[3]);
            return null;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            reflectError = cause.getClass().getSimpleName() + ": " + cause.getMessage();
        } catch (Throwable t) {
            reflectError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        // Fallback: the system "wm" tool, run with this app's granted permission.
        int code = run(new String[]{"wm", "overscan", v[0] + "," + v[1] + "," + v[2] + "," + v[3]}, 4);
        return code == 0 ? null : reflectError;
    }

    /** Rooted boxes only: grants the permission without a PC. */
    static boolean tryRootGrant(Context c) {
        run(new String[]{"su", "-c", "pm grant " + c.getPackageName()
                + " android.permission.WRITE_SECURE_SETTINGS"}, 15);
        return hasPermission(c);
    }

    private static int run(String[] cmd, int timeoutSec) {
        try {
            final Process p = Runtime.getRuntime().exec(cmd);
            if (Build.VERSION.SDK_INT >= 26) {
                if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                    p.destroy();
                    return -1;
                }
                return p.exitValue();
            }
            return p.waitFor();
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Android 9/10 block hidden system calls by default; this lifts that for our own process. */
    private static void unseal() {
        if (unsealed || Build.VERSION.SDK_INT < 28) return;
        unsealed = true;
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method getDeclared = Class.class.getDeclaredMethod("getDeclaredMethod", String.class, Class[].class);
            Class<?> vmRuntime = (Class<?>) forName.invoke(null, "dalvik.system.VMRuntime");
            Method getRuntime = (Method) getDeclared.invoke(vmRuntime, "getRuntime", (Object) new Class[0]);
            Method setExemptions = (Method) getDeclared.invoke(vmRuntime, "setHiddenApiExemptions",
                    (Object) new Class[]{String[].class});
            Object runtime = getRuntime.invoke(null);
            setExemptions.invoke(runtime, (Object) new String[]{"L"});
        } catch (Throwable ignored) {
            // Not fatal: targetSdk 28 already allows most of what we need.
        }
    }
}
