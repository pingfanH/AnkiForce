package ankiforce.pingfanh.top;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.app.AlarmManager;

public final class PlanRestartReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!ReviewRecovery.RECOVER.equals(action) && !Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                && !AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) return;
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // Retire any due-card notification posted by version 1.8.
            context.getSystemService(android.app.NotificationManager.class).deleteNotificationChannel("review_due");
        }
        Plan plan = new Plan(context);
        if (ReviewRecovery.RECOVER.equals(action) && plan.enabled() && plan.pending() == null
                && System.currentTimeMillis() - plan.due() >= 5 * Plan.MINUTE
                && !Access.canRunService(context) && !ReviewController.hasReviewHost()
                && ScheduledReviewActivity.unlocked(context)) {
            plan.snooze(R.string.overlay_not_connected);
            return;
        }
        ReviewRecovery.schedule(context);
        if (!plan.enabled()) return;
        ReviewController.wakeConnected();
        EnhancedReviewService.restore(context);
    }
}
