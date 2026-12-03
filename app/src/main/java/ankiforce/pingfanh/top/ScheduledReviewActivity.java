package ankiforce.pingfanh.top;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/** Hosts a timed review in a normal application window. */
public final class ScheduledReviewActivity extends Activity {
    private final ReviewController review = new ReviewController(this, true);

    static Intent intent(Context c) {
        return new Intent(c, ScheduledReviewActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static boolean unlocked(Context c) {
        return c.getSystemService(PowerManager.class).isInteractive()
                && !c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    @Override protected void onStart() {
        super.onStart();
        Plan plan = new Plan(this);
        if (!plan.enabled() || plan.due() > System.currentTimeMillis() || !unlocked(this) || !Access.privileged(this)) {
            finishAndRemoveTask();
            return;
        }
        EnhancedReviewService.sync(this);
        review.attach();
    }

    @Override protected void onStop() {
        if (!isFinishing() && !isChangingConfigurations()) review.leavingActivity();
        review.detach();
        super.onStop();
    }
}
