package ankiforce.pingfanh.top;

import android.app.Dialog;
import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.function.IntConsumer;

abstract class ReviewWindow extends Dialog {
    static final int[] RATINGS = {R.string.rating_again, R.string.rating_hard, R.string.rating_good, R.string.rating_easy};
    private long focusLostAt = -1;
    private long shownAt;

    ReviewWindow(Context context, int theme, int windowType, int layout) {
        super(context, theme);
        setCancelable(false);
        setContentView(layout);
        getWindow().setType(windowType);
    }

    void addRatings(AnkiDroid.Card card, IntConsumer grade) {
        Context context = getContext();
        LinearLayout ratings = findViewById(R.id.ratings);
        for (int i = 0; i < RATINGS.length; i++) {
            int ease = i + 1;
            Button button = (Button) getLayoutInflater().inflate(R.layout.review_rating, ratings, false);
            String label = context.getString(RATINGS[i]);
            button.setText(context.getString(R.string.rating_interval, label, ReviewInterval.label(context, card.intervals()[i])));
            button.setOnClickListener(v -> grade.accept(ease));
            ratings.addView(button);
        }
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) focusLostAt = -1;
        else if (focusLostAt < 0) focusLostAt = SystemClock.uptimeMillis();
    }

    boolean interrupted() {
        View decor = getWindow().getDecorView();
        long now = SystemClock.uptimeMillis();
        // A service overlay can stay visible while the launcher or the app underneath gains focus.
        boolean nonFocusable = (getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0;
        boolean appOverlay = getWindow().getAttributes().type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        return !isShowing() || (now - shownAt >= 5_000 && (!decor.isAttachedToWindow() || !decor.isShown()))
                || (!nonFocusable && !appOverlay && focusLostAt >= 0 && now - focusLostAt >= 10_000);
    }

    @Override public void show() {
        shownAt = SystemClock.uptimeMillis();
        focusLostAt = shownAt;
        super.show();
    }

    @Override public void dismiss() {
        try {
            super.dismiss();
        } catch (IllegalArgumentException e) {
            // WindowManager can remove the service window before the Dialog is dismissed.
            if (getWindow().getDecorView().isAttachedToWindow()) throw e;
        } finally {
            releaseCard();
        }
    }

    abstract void releaseCard();
    abstract void showQuestion();
    abstract void saving();
    abstract long answerMillis();
    abstract void interruptAudio();
    abstract void mediaChanged();
}
