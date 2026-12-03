package com.envisiontv.screenfit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Display;

/**
 * Keeps the fit applied: re-applies it when the screen wakes, when HDMI reconnects and when the
 * output resolution changes (the trim is rescaled to the new resolution).
 */
public class KeepFitService extends Service {

    private static final String CHANNEL = "keep_fit";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int lastW, lastH;

    private final Runnable reapply = new Runnable() {
        @Override public void run() {
            Overscan.applySaved(KeepFitService.this);
            Point p = realSize();
            lastW = p.x;
            lastH = p.y;
        }
    };

    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            later(1500);
        }
    };

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY) return;
            Point p = realSize();
            // Only a real resolution change needs work; our own trim changes don't alter the real size.
            if (p.x != lastW || p.y != lastH) later(1200);
        }
    };

    /** Starts the keeper if there is a saved fit and the permission is in place. */
    static void start(Context c) {
        if (!Overscan.supported() || !Overscan.hasPermission(c) || !Overscan.hasSavedFit(c)) {
            c.stopService(new Intent(c, KeepFitService.class));
            return;
        }
        Intent i = new Intent(c, KeepFitService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        goForeground();
        Point p = realSize();
        lastW = p.x;
        lastH = p.y;

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        f.addAction(AudioManager.ACTION_HDMI_AUDIO_PLUG);
        registerReceiver(events, f);

        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        if (dm != null) dm.registerDisplayListener(displayListener, handler);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        later(300);
        return START_STICKY;
    }

    private void later(long ms) {
        handler.removeCallbacks(reapply);
        handler.postDelayed(reapply, ms);
    }

    private Point realSize() {
        Point p = new Point();
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (d != null) d.getRealSize(p);
        return p;
    }

    private void goForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        getString(R.string.keep_channel), NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_MIN);
        }
        Notification n = b.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.keep_text))
                .setOngoing(true)
                .build();
        startForeground(1, n);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(reapply);
        try { unregisterReceiver(events); } catch (Throwable ignored) { }
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        if (dm != null) dm.unregisterDisplayListener(displayListener);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
