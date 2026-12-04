package ankiforce.pingfanh.top;

import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.IntConsumer;
import java.util.function.Supplier;

final class ReviewPopup extends Dialog {
    private static final String[] RATINGS = {"忘记", "困难", "良好", "简单"};
    private final LinearLayout ratings;
    private final Button history, reveal;
    private final TextView template;
    private final CardView face;
    private final AnkiDroid.Card current;
    private AnkiDroid.Card previous;
    private final ReviewNavigation navigation = new ReviewNavigation(SystemClock.elapsedRealtime());
    private boolean saving;
    private long focusLostAt = -1;
    private long shownAt;

    ReviewPopup(Context context, int windowType, Plan plan, AnkiDroid.Card card, MediaFiles media,
                Supplier<AnkiDroid.Card> readPrevious, IntConsumer grade, Runnable snooze, Runnable openDeck,
                Runnable chooseFolder) {
        super(context, R.style.OverlayTheme);
        current = card;
        setCancelable(false);
        setContentView(R.layout.review);
        Window window = getWindow();
        window.setType(windowType);
        window.setTitle("Anki 背词弹窗");
        float density = context.getResources().getDisplayMetrics().density;
        int available = context.getResources().getDisplayMetrics().widthPixels - Math.round(28 * density);
        window.setLayout(Math.min(available, Math.round(480 * density)), WindowManager.LayoutParams.WRAP_CONTENT);

        TextView heading = findViewById(R.id.round);
        heading.setText(context.getString(R.string.round_progress, card.deckName(), plan.done(), plan.roundTarget()));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        ProgressBar progress = findViewById(R.id.progress);
        progress.setMax(plan.roundTarget());
        progress.setProgress(plan.done());
        template = findViewById(R.id.template);
        TextView hint = findViewById(R.id.media_hint);
        Button folder = findViewById(R.id.media_setup);
        folder.setOnClickListener(v -> chooseFolder.run());
        WebView web = findViewById(R.id.card_face);
        findViewById(R.id.card_viewport).getLayoutParams().height = Math.min(Math.round(360 * density),
                Math.round(context.getResources().getDisplayMetrics().heightPixels * .38f));
        face = new CardView(web, media, (message, offerFolder) -> {
            hint.setText(message);
            hint.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
            folder.setVisibility(offerFolder ? View.VISIBLE : View.GONE);
        });
        reveal = findViewById(R.id.reveal);
        ratings = findViewById(R.id.ratings);
        for (int i = 0; i < RATINGS.length; i++) {
            int ease = i + 1;
            Button button = (Button) getLayoutInflater().inflate(R.layout.review_rating, ratings, false);
            button.setText(context.getString(R.string.rating_interval, RATINGS[i], card.intervals()[i]));
            button.setOnClickListener(v -> {
                if (navigation.canGrade() && !saving) grade.accept(ease);
            });
            ratings.addView(button);
        }
        reveal.setOnClickListener(v -> {
            navigation.reveal();
            render();
        });
        history = findViewById(R.id.previous_card);
        if (readPrevious != null) {
            history.setVisibility(View.VISIBLE);
            history.setOnClickListener(v -> {
                if (previous != null) toggleHistory();
                else loadPrevious(readPrevious);
            });
        }
        findViewById(R.id.snooze).setOnClickListener(v -> snooze.run());
        findViewById(R.id.native_review).setOnClickListener(v -> openDeck.run());
    }

    private void loadPrevious(Supplier<AnkiDroid.Card> readPrevious) {
        history.setEnabled(false);
        history.setText(R.string.loading_previous);
        Handler main = new Handler(Looper.getMainLooper());
        AnkiDroid.IO.execute(() -> {
            try {
                AnkiDroid.Card card = readPrevious.get();
                main.post(() -> {
                    if (saving) return;
                    previous = card;
                    history.setEnabled(true);
                    history.setText(R.string.previous_card);
                    if (isShowing()) toggleHistory();
                });
            } catch (RuntimeException error) {
                main.post(() -> {
                    if (saving) return;
                    history.setEnabled(true);
                    history.setText(R.string.previous_card);
                    if (isShowing()) Toast.makeText(getContext(), R.string.previous_unavailable, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void toggleHistory() {
        navigation.toggleHistory(SystemClock.elapsedRealtime());
        render();
    }

    private void render() {
        boolean reviewingPrevious = navigation.previous();
        AnkiDroid.Card visible = reviewingPrevious ? previous : current;
        boolean answer = navigation.answer();
        Context context = getContext();
        String name = context.getString(R.string.template_name, visible.modelName(), visible.templateName());
        template.setText(reviewingPrevious ? context.getString(R.string.previous_template, visible.deckName(), name) : name);
        history.setText(reviewingPrevious ? R.string.return_current : R.string.previous_card);
        reveal.setText(reviewingPrevious && answer ? R.string.show_question : R.string.show_answer);
        reveal.setVisibility(reviewingPrevious || !answer ? View.VISIBLE : View.GONE);
        ratings.setVisibility(navigation.canGrade() ? View.VISIBLE : View.GONE);
        findViewById(R.id.native_review).setVisibility(reviewingPrevious ? View.GONE : View.VISIBLE);
        face.show(visible, answer);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) focusLostAt = -1;
        else if (focusLostAt < 0) focusLostAt = SystemClock.uptimeMillis();
    }

    boolean interrupted() {
        View decor = getWindow().getDecorView();
        long now = SystemClock.uptimeMillis();
        return !isShowing() || (now - shownAt >= 5_000 && (!decor.isAttachedToWindow() || !decor.isShown()))
                || (focusLostAt >= 0 && now - focusLostAt >= 10_000);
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
            face.close();
        }
    }

    void showQuestion() {
        render();
    }

    long answerMillis() { return navigation.answerMillis(SystemClock.elapsedRealtime()); }
    void mediaChanged() { face.mediaChanged(); }
    void interruptAudio() { face.interruptAudio(); }

    void saving() {
        saving = true;
        history.setEnabled(false);
        for (int i = 0; i < ratings.getChildCount(); i++) ratings.getChildAt(i).setEnabled(false);
        findViewById(R.id.snooze).setEnabled(false);
        findViewById(R.id.native_review).setEnabled(false);
        findViewById(R.id.media_setup).setEnabled(false);
    }
}
