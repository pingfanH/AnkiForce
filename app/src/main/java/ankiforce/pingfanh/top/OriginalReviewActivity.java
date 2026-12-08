package ankiforce.pingfanh.top;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/** Keeps one native review attached to this round, including AnkiDroid's own TTS and template APIs. */
public final class OriginalReviewActivity extends Activity {
    private static final int REVIEW = 1;
    private static OriginalReviewActivity active;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable check = this::checkAnswer;
    private Plan plan;
    private AnkiDroid anki;
    private AnkiDroid.CardKey key;
    private String run;
    private boolean checking, returned;

    static Intent intent(Context context, String run, AnkiDroid.Card card) {
        return new Intent(context, OriginalReviewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("run", run).putExtra("id", card.key().id()).putExtra("reps", card.key().reps())
                .putExtra("deck", card.sourceDeck());
    }

    static boolean owns(String run, AnkiDroid.CardKey key) {
        return active != null && run.equals(active.run) && key.equals(active.key);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        plan = new Plan(this);
        anki = new AnkiDroid(this);
        run = getIntent().getStringExtra("run");
        key = plan.pending();
        if (key == null || !plan.run().equals(run) || key.id() != getIntent().getLongExtra("id", 0)
                || key.reps() != getIntent().getIntExtra("reps", -1)) {
            finishAndRemoveTask();
            return;
        }
        active = this;
        returned = saved != null && saved.getBoolean("returned");
        if (saved == null) {
            try {
                startActivityForResult(AnkiDroid.reviewer(getIntent().getLongExtra("deck", 0)), REVIEW);
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                returned = true;
                Toast.makeText(this, R.string.original_card_failed, Toast.LENGTH_SHORT).show();
            }
        }
        main.post(check);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("returned", returned);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REVIEW) {
            returned = true;
            main.removeCallbacks(check);
            main.post(check);
        }
    }

    private boolean valid() {
        return !isFinishing() && active == this && plan.run().equals(run) && key.equals(plan.pending());
    }

    private void checkAnswer() {
        if (!valid()) { closeReview(); return; }
        if (checking) return;
        checking = true;
        boolean finalRead = returned;
        AnkiDroid.IO.execute(() -> {
            try {
                boolean graded = anki.advanced(key);
                main.post(() -> {
                    checking = false;
                    if (!valid()) { closeReview(); return; }
                    plan.ankiConnected();
                    if (graded || finalRead) {
                        boolean complete = plan.settle(graded);
                        if (!graded) plan.snooze();
                        if (complete) Toast.makeText(this, R.string.round_complete, Toast.LENGTH_SHORT).show();
                        closeReview();
                    } else main.postDelayed(check, returned ? 0 : 600);
                });
            } catch (RuntimeException e) {
                main.post(() -> {
                    if (valid()) plan.handleAnkiFailure(e);
                    closeReview();
                });
            }
        });
    }

    private void closeReview() {
        if (isDestroyed() || isFinishing() || (active != null && active != this)) return;
        if (!returned) finishActivity(REVIEW);
        finishAndRemoveTask();
    }

    @Override protected void onDestroy() {
        if (active == this) active = null;
        main.removeCallbacks(check);
        super.onDestroy();
    }
}
