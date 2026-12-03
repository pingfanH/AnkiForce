package ankiforce.pingfanh.top;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

/** A full-height left drawer. Horizontal drags can start anywhere on the home page. */
public final class ReviewDrawer extends FrameLayout {
    private final int slop, flingSpeed;
    private View panel, scrim;
    private ViewGroup content;
    private boolean open, gesturesEnabled = true, dragging, tracking;
    private float fraction, downX, downY, initialFraction;
    private VelocityTracker velocity;
    private ValueAnimator animation;
    private Runnable stateChanged;

    public ReviewDrawer(Context context, AttributeSet attrs) {
        super(context, attrs);
        ViewConfiguration config = ViewConfiguration.get(context);
        slop = config.getScaledTouchSlop();
        flingSpeed = config.getScaledMinimumFlingVelocity();
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        panel = findViewById(R.id.drawer_panel);
        panel.setBackgroundResource(R.color.home_card);
        if (android.os.Build.VERSION.SDK_INT >= 28) panel.setAccessibilityPaneTitle(getResources().getString(R.string.more));
        scrim = findViewById(R.id.drawer_scrim);
        content = findViewById(R.id.page);
        scrim.setOnClickListener(v -> slide(false, true));
    }

    @Override protected void onMeasure(int width, int height) {
        int preferred = Math.round(300 * getResources().getDisplayMetrics().density);
        panel.getLayoutParams().width = Math.min(preferred, Math.round(.86f * MeasureSpec.getSize(width)));
        super.onMeasure(width, height);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        panel.layout(0, 0, panel.getMeasuredWidth(), panel.getMeasuredHeight());
        position(fraction);
    }

    void setHome(boolean home) { gesturesEnabled = home; }
    void onStateChange(Runnable listener) { stateChanged = listener; }
    boolean isOpen() { return open; }

    private void position(float value) {
        fraction = Math.max(0f, Math.min(1f, value));
        panel.setTranslationX((fraction - 1f) * panel.getWidth());
        panel.setVisibility(fraction > 0f ? VISIBLE : INVISIBLE);
        scrim.setVisibility(panel.getVisibility());
        scrim.setAlpha(fraction);
    }

    void slide(boolean show, boolean animate) {
        if (animation != null) animation.cancel();
        boolean changed = open != show;
        open = show;
        content.setImportantForAccessibility(show ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        content.setDescendantFocusability(show ? FOCUS_BLOCK_DESCENDANTS : FOCUS_AFTER_DESCENDANTS);
        if (changed && stateChanged != null) stateChanged.run();
        float target = show ? 1f : 0f;
        if (!animate || !isLaidOut() || fraction == target) {
            position(target);
            return;
        }
        animation = ValueAnimator.ofFloat(fraction, target);
        animation.setDuration(190);
        animation.setInterpolator(new DecelerateInterpolator());
        animation.addUpdateListener(a -> position((float) a.getAnimatedValue()));
        animation.start();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            clearTouch();
            tracking = gesturesEnabled || open;
            downX = event.getX();
            downY = event.getY();
            initialFraction = fraction;
            if (tracking) velocity = VelocityTracker.obtain();
        }
        if (velocity != null) velocity.addMovement(event);
        float dx = event.getX() - downX;
        float dy = event.getY() - downY;
        if (tracking && action == MotionEvent.ACTION_MOVE && !dragging) {
            if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) tracking = false;
            else if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.25f
                    && (open ? dx < 0 : dx > 0)) {
                if (animation != null) animation.cancel();
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                dragging = true;
            }
        }
        if (dragging) {
            if (action == MotionEvent.ACTION_MOVE) position(initialFraction + dx / Math.max(1, panel.getWidth()));
            if (action == MotionEvent.ACTION_UP) {
                velocity.computeCurrentVelocity(1000);
                float speed = velocity.getXVelocity();
                slide(Math.abs(speed) >= flingSpeed ? speed > 0 : fraction >= .5f, true);
                clearTouch();
            } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                slide(open, true);
                clearTouch();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) tracking = false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) clearTouch();
        return super.dispatchTouchEvent(event);
    }

    private void clearTouch() {
        tracking = false;
        dragging = false;
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    @Override protected void onDetachedFromWindow() {
        clearTouch();
        if (animation != null) animation.cancel();
        super.onDetachedFromWindow();
    }
}
