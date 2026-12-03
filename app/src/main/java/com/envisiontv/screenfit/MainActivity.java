package com.envisiontv.screenfit;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public class MainActivity extends Activity {

    private TextView status, values, help;
    private Button fit, reset, adbOff, auto, devOpts, root, recheck;
    private boolean busy;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);
        values = findViewById(R.id.values);
        help = findViewById(R.id.help);
        fit = findViewById(R.id.fit);
        reset = findViewById(R.id.reset);
        adbOff = findViewById(R.id.adb_off);
        auto = findViewById(R.id.auto);
        devOpts = findViewById(R.id.dev_opts);
        root = findViewById(R.id.root);
        recheck = findViewById(R.id.recheck);

        fit.setOnClickListener(v -> startActivity(new Intent(this, CalibrateActivity.class)));
        reset.setOnClickListener(v -> {
            int[] zero = {0, 0, 0, 0};
            String err = Overscan.apply(zero);
            if (err == null) {
                Overscan.save(this, zero);
                KeepFitService.start(this); // stops the keeper when there's nothing to keep
                Toast.makeText(this, R.string.reset_done, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, getString(R.string.apply_failed, err), Toast.LENGTH_LONG).show();
            }
            refresh();
        });
        adbOff.setOnClickListener(v -> {
            Toast.makeText(this, Overscan.disableAdb(this) ? R.string.adb_off_done : R.string.adb_off_fail,
                    Toast.LENGTH_LONG).show();
            refresh();
        });
        recheck.setOnClickListener(v -> refresh());
        devOpts.setOnClickListener(v -> openDeveloperOptions());
        auto.setOnClickListener(v -> runSetup(false));
        root.setOnClickListener(v -> runSetup(true));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        // Make sure the saved fit is on screen and the keeper is running.
        if (Overscan.supported() && Overscan.hasPermission(this) && Overscan.hasSavedFit(this)) {
            Overscan.applySaved(this);
        }
        KeepFitService.start(this);
    }

    private void runSetup(boolean useRoot) {
        if (busy) return;
        busy = true;
        auto.setEnabled(false);
        root.setEnabled(false);
        new Thread(() -> {
            boolean ok = useRoot
                    ? Overscan.tryRootGrant(this)
                    : AdbSelfGrant.grant(this, res -> runOnUiThread(() -> status.setText(res)));
            runOnUiThread(() -> {
                busy = false;
                auto.setEnabled(true);
                root.setEnabled(true);
                if (ok) {
                    Toast.makeText(this, R.string.setup_ok, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, useRoot ? R.string.root_fail : R.string.adb_fail, Toast.LENGTH_LONG).show();
                }
                refresh();
                if (!ok && !useRoot) status.setText(R.string.adb_fail_status);
            });
        }).start();
    }

    private void openDeveloperOptions() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            return;
        } catch (Throwable ignored) { }
        try {
            // Developer options still hidden: open About so Build can be pressed 7 times.
            startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
            Toast.makeText(this, R.string.press_build, Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void refresh() {
        if (busy) return;
        boolean supported = Overscan.supported();
        boolean granted = Overscan.hasPermission(this);
        String ver = Build.VERSION.RELEASE;

        if (!supported) {
            status.setText(getString(R.string.status_unsupported, ver));
            values.setVisibility(View.GONE);
            help.setText(R.string.help_unsupported);
            show();
        } else if (!granted) {
            status.setText(Overscan.adbEnabled(this) ? R.string.status_setup_ready : R.string.status_setup);
            values.setVisibility(View.GONE);
            help.setText(getString(R.string.help_setup, ipAddress(), getPackageName()));
            show(auto, devOpts, root, recheck);
            (Overscan.adbEnabled(this) ? auto : devOpts).requestFocus();
        } else {
            int[] v = Overscan.loadScaled(this);
            status.setText(getString(R.string.status_ready, ver));
            values.setVisibility(View.VISIBLE);
            values.setText(getString(Overscan.hasSavedFit(this) ? R.string.current_values : R.string.current_none,
                    v[0], v[1], v[2], v[3]));
            help.setText(R.string.help_ready);
            if (Overscan.adbEnabled(this)) show(fit, reset, adbOff);
            else show(fit, reset);
            fit.requestFocus();
        }
    }

    private void show(View... visible) {
        for (View b : new View[]{fit, reset, adbOff, auto, devOpts, root, recheck}) b.setVisibility(View.GONE);
        for (View b : visible) b.setVisibility(View.VISIBLE);
    }

    private static String ipAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Throwable ignored) { }
        return "<box IP>";
    }
}
