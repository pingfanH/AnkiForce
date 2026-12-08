package ankiforce.pingfanh.top;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/** Hosts a timed review in a normal application window. */
public final class ScheduledReviewActivity extends Activity {
    private static final String FROM_HOME = "from_home";
    private final ReviewController review = new ReviewController(this, true);

    static Intent intent(Context c) {
        return new Intent(c, ScheduledReviewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static Intent fromHome(Context c) {
        return intent(c).putExtra(FROM_HOME, true);
    }

    boolean canHostReview() {
        return !new Plan(this).light() && (getIntent().getBooleanExtra(FROM_HOME, false) || Access.privileged(this));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    static boolean unlocked(Context c) {
        return c.getSystemService(PowerManager.class).isInteractive()
                && !c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    @Override protected void onStart() {
        super.onStart();
        Plan plan = new Plan(this);
        if (!plan.enabled() || plan.due() > System.currentTimeMillis() || !unlocked(this) || !canHostReview()) {
            finishAndRemoveTask();
            return;
        }
        EnhancedReviewService.sync(this);
        review.attach();
    }

    @Override protected void onStop() {
        if (!isChangingConfigurations()) review.leavingActivity();
        review.detach();
        super.onStop();
    }
}
