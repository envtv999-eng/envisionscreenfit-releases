package com.envisiontv.screenfit;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

/**
 * Full-screen fit tool. The four blue corners sit at the edges of the picture the TV is showing.
 * DOWN shrinks the picture until every corner is visible, UP grows it back. LEFT/RIGHT picks
 * which edge(s) move. OK saves, BACK cancels, MENU resets to full size.
 */
public class CalibrateActivity extends Activity {

    static final int BLUE = 0xFF2BA7FF;
    static final int GREY = 0xFF3A3A3A;
    static final int TEXT_DIM = 0xFF9A9A9A;

    private static final int ALL = 0, TOP = 1, BOTTOM = 2, LEFT = 3, RIGHT = 4;
    private String[] names;

    private int[] original;
    private final int[] cur = new int[4]; // left, top, right, bottom
    private int sel = ALL;
    private int realW, realH, unit;
    private float fracX;
    private boolean finished;
    private String lastError;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable applyNow = new Runnable() {
        @Override public void run() {
            lastError = Overscan.apply(cur);
            view.invalidate();
        }
    };
    private FitView view;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        names = getResources().getStringArray(R.array.edges);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        Point p = new Point();
        getWindowManager().getDefaultDisplay().getRealSize(p);
        realW = Math.max(p.x, p.y);
        realH = Math.min(p.x, p.y);
        unit = Math.max(1, Math.round(realH / 540f)); // 2px on 1080p, 4px on 4K
        original = Overscan.loadScaled(this);
        System.arraycopy(original, 0, cur, 0, 4);
        view = new FitView(this);
        setContentView(view);
        hideBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    private void hideBars() {
        view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                change(-step(e));
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                change(step(e));
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (e.getRepeatCount() == 0) { sel = (sel + names.length - 1) % names.length; view.invalidate(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (e.getRepeatCount() == 0) { sel = (sel + 1) % names.length; view.invalidate(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (e.getRepeatCount() == 0) saveAndClose();
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_DEL:
                cur[0] = cur[1] = cur[2] = cur[3] = 0;
                fracX = 0;
                schedule();
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_ESCAPE:
                cancel();
                return true;
        }
        return super.onKeyDown(code, e);
    }

    private int step(KeyEvent e) {
        int r = e.getRepeatCount();
        return unit * (r > 25 ? 6 : r > 6 ? 2 : 1);
    }

    private void change(int d) {
        int maxX = realW / 5, maxY = realH / 5;
        int dx = d;
        if (sel == ALL) {
            // Move left/right in proportion to the screen shape so the picture keeps its aspect ratio.
            fracX += d * (float) realW / realH;
            dx = (int) fracX;
            fracX -= dx;
        }
        if (sel == ALL || sel == TOP) cur[1] = clamp(cur[1] + d, maxY);
        if (sel == ALL || sel == BOTTOM) cur[3] = clamp(cur[3] + d, maxY);
        if (sel == ALL || sel == LEFT) cur[0] = clamp(cur[0] + dx, maxX);
        if (sel == ALL || sel == RIGHT) cur[2] = clamp(cur[2] + dx, maxX);
        schedule();
    }

    private static int clamp(int v, int max) {
        return v < 0 ? 0 : Math.min(v, max);
    }

    private void schedule() {
        handler.removeCallbacks(applyNow);
        handler.postDelayed(applyNow, 25);
        view.invalidate();
    }

    private void saveAndClose() {
        handler.removeCallbacks(applyNow);
        String err = Overscan.apply(cur);
        if (err != null) {
            Toast.makeText(this, getString(R.string.apply_failed, err), Toast.LENGTH_LONG).show();
            return;
        }
        Overscan.save(this, cur);
        KeepFitService.start(this);
        finished = true;
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show();
        finish();
    }

    private void cancel() {
        handler.removeCallbacks(applyNow);
        Overscan.apply(original);
        finished = true;
        finish();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Left with HOME mid-adjustment: keep what's on screen so the saved values match it.
        if (!finished) {
            handler.removeCallbacks(applyNow);
            if (Overscan.apply(cur) == null) {
                Overscan.save(this, cur);
                KeepFitService.start(this);
            }
            finished = true;
            finish();
        }
    }

    private final class FitView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tri = new Path();

        FitView(Context c) {
            super(c);
            setBackgroundColor(Color.BLACK);
            text.setTextAlign(Paint.Align.CENTER);
            setFocusable(true);
        }

        private boolean on(int edge) {
            return sel == ALL || sel == edge;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float t = Math.max(3f, h / 180f);   // line thickness
            float arm = h / 7f;                 // corner arm length

            // Edge lines: blue for the edge(s) being moved, grey otherwise.
            fill.setColor(on(TOP) ? BLUE : GREY);    c.drawRect(0, 0, w, t / 2, fill);
            fill.setColor(on(BOTTOM) ? BLUE : GREY); c.drawRect(0, h - t / 2, w, h, fill);
            fill.setColor(on(LEFT) ? BLUE : GREY);   c.drawRect(0, 0, t / 2, h, fill);
            fill.setColor(on(RIGHT) ? BLUE : GREY);  c.drawRect(w - t / 2, 0, w, h, fill);

            // Corner brackets, flush with the picture's corners.
            fill.setColor(BLUE);
            c.drawRect(0, 0, arm, t * 2, fill);           c.drawRect(0, 0, t * 2, arm, fill);
            c.drawRect(w - arm, 0, w, t * 2, fill);       c.drawRect(w - t * 2, 0, w, arm, fill);
            c.drawRect(0, h - t * 2, arm, h, fill);       c.drawRect(0, h - arm, t * 2, h, fill);
            c.drawRect(w - arm, h - t * 2, w, h, fill);   c.drawRect(w - t * 2, h - arm, w, h, fill);

            // Outward arrows on the edges being moved.
            float a = h / 30f, m = h / 16f;
            if (on(TOP))    arrow(c, w / 2f, m, 0, -1, a);
            if (on(BOTTOM)) arrow(c, w / 2f, h - m, 0, 1, a);
            if (on(LEFT))   arrow(c, m, h / 2f, -1, 0, a);
            if (on(RIGHT))  arrow(c, w - m, h / 2f, 1, 0, a);

            // Instructions.
            float cx = w / 2f, y = h * 0.30f;
            text.setColor(Color.WHITE);
            text.setTextSize(h / 16f);
            text.setFakeBoldText(true);
            c.drawText(getString(R.string.cal_title), cx, y, text);
            text.setFakeBoldText(false);

            text.setTextSize(h / 28f);
            text.setColor(TEXT_DIM);
            y += h / 11f;
            c.drawText(getString(R.string.cal_hint1), cx, y, text);
            y += h / 20f;
            c.drawText(getString(R.string.cal_hint2), cx, y, text);

            y += h / 10f;
            text.setTextSize(h / 22f);
            text.setColor(BLUE);
            c.drawText("◀   " + names[sel] + "   ▶", cx, y, text);

            y += h / 14f;
            text.setTextSize(h / 30f);
            text.setColor(Color.WHITE);
            int pctW = Math.round(100f * (realW - cur[0] - cur[2]) / realW);
            int pctH = Math.round(100f * (realH - cur[1] - cur[3]) / realH);
            c.drawText(getString(R.string.cal_values, cur[0], cur[1], cur[2], cur[3], pctW, pctH), cx, y, text);

            y += h / 11f;
            text.setColor(TEXT_DIM);
            c.drawText(getString(R.string.cal_keys), cx, y, text);

            if (lastError != null) {
                y += h / 16f;
                text.setColor(0xFFFF6B6B);
                c.drawText(getString(R.string.apply_failed, lastError), cx, y, text);
            }
        }

        private void arrow(Canvas c, float x, float y, int dx, int dy, float s) {
            tri.reset();
            if (dy != 0) {
                tri.moveTo(x, y + dy * s);
                tri.lineTo(x - s, y - dy * s * 0.2f);
                tri.lineTo(x + s, y - dy * s * 0.2f);
            } else {
                tri.moveTo(x + dx * s, y);
                tri.lineTo(x - dx * s * 0.2f, y - s);
                tri.lineTo(x - dx * s * 0.2f, y + s);
            }
            tri.close();
            fill.setColor(BLUE);
            c.drawPath(tri, fill);
        }
    }
}
