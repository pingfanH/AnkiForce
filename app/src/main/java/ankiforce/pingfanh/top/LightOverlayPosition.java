package ankiforce.pingfanh.top;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.graphics.Point;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

import java.util.function.Predicate;

/** The handle and the expanded card share a physical screen edge and a relative vertical center. */
@SuppressLint("RtlHardcoded") // The user chooses a physical edge by dragging in screen coordinates.
final class LightOverlayPosition {
    private final Window window;
    private final View scroll;
    private final Runnable edgeChanged;
    private final SharedPreferences prefs;
    private final int slop;
    private final Point area = new Point();
    private boolean left, dragging, scrolling, ignoreUntilUp, onLongText;
    private float center, downX, downY;
    private int startX, startY;

    LightOverlayPosition(Window window, View scroll, Runnable edgeChanged) {
        this.window = window;
        this.scroll = scroll;
        this.edgeChanged = edgeChanged;
        Context context = window.getContext();
        prefs = context.getSharedPreferences("light_overlay_position", Context.MODE_PRIVATE);
        left = prefs.getBoolean("left", false);
        center = prefs.getFloat("center", .5f);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    boolean isLeft() { return left; }

    void resize(int width, int height) {
        measureArea();
        WindowManager.LayoutParams p = window.getAttributes();
        p.width = Math.min(width, area.x);
        p.height = Math.min(height, area.y);
        dock(p);
    }

    private void measureArea() {
        WindowManager wm = window.getWindowManager();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = wm.getCurrentWindowMetrics();
            Insets bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            area.set(metrics.getBounds().width() - bars.left - bars.right,
                    metrics.getBounds().height() - bars.top - bars.bottom);
        } else {
            wm.getDefaultDisplay().getSize(area);
        }
    }

    private static int clamp(int value, int max) {
        return Math.max(0, Math.min(value, max));
    }

    private void dock(WindowManager.LayoutParams p) {
        p.gravity = Gravity.TOP | (left ? Gravity.LEFT : Gravity.RIGHT);
        p.x = 0;
        p.y = clamp(Math.round(center * area.y - p.height / 2f), area.y - p.height);
        window.setAttributes(p);
    }

    private boolean onScrollableText(MotionEvent e) {
        if (scroll == null || !(scroll.canScrollHorizontally(1) || scroll.canScrollHorizontally(-1))) return false;
        int[] loc = new int[2];
        scroll.getLocationInWindow(loc);
        return e.getX() >= loc[0] && e.getX() < loc[0] + scroll.getWidth()
                && e.getY() >= loc[1] && e.getY() < loc[1] + scroll.getHeight();
    }

    boolean dispatch(MotionEvent e, Predicate<MotionEvent> deliver) {
        int action = e.getActionMasked();
        WindowManager.LayoutParams p = window.getAttributes();
        if (action == MotionEvent.ACTION_DOWN) {
            dragging = scrolling = ignoreUntilUp = false;
            onLongText = onScrollableText(e);
            measureArea();
            downX = e.getRawX();
            downY = e.getRawY();
            startX = left ? 0 : Math.max(0, area.x - p.width);
            startY = p.y;
            return deliver.test(e);
        }
        if (ignoreUntilUp) return true;
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
            if (dragging) dock(p);
            dragging = false;
            ignoreUntilUp = true;
            cancelChild(e, deliver);
            return true;
        }
        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
        if (action == MotionEvent.ACTION_MOVE && !scrolling && !dragging && Math.hypot(dx, dy) > slop) {
            scrolling = onLongText && Math.abs(dx) > Math.abs(dy);
            if (!scrolling) {
                dragging = true;
                cancelChild(e, deliver);
            }
        }
        if (!dragging) return deliver.test(e);
        int x = clamp(startX + Math.round(dx), area.x - p.width);
        int y = clamp(startY + Math.round(dy), area.y - p.height);
        if (action == MotionEvent.ACTION_UP) {
            dragging = false;
            // A full-width answer has no horizontal travel. Pick the edge under the finger.
            left = p.width >= area.x ? e.getX() < p.width / 2f : x + p.width / 2f < area.x / 2f;
            center = (y + p.height / 2f) / Math.max(1, area.y);
            prefs.edit().putBoolean("left", left).putFloat("center", center).apply();
            dock(p);
            if (edgeChanged != null) edgeChanged.run();
        } else if (action == MotionEvent.ACTION_MOVE) {
            p.gravity = Gravity.LEFT | Gravity.TOP;
            p.x = x;
            p.y = y;
            window.setAttributes(p);
        }
        return true;
    }

    private static void cancelChild(MotionEvent e, Predicate<MotionEvent> deliver) {
        MotionEvent cancel = MotionEvent.obtain(e);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        try { deliver.test(cancel); } finally { cancel.recycle(); }
    }
}
