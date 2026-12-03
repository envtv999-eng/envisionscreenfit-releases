package com.envisiontv.screenfit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Applies the saved fit right after boot (and after an app update), then starts the keeper. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Overscan.supported() || !Overscan.hasPermission(c)) return;
        if (Overscan.hasSavedFit(c)) Overscan.applySaved(c);
        KeepFitService.start(c);
    }
}
