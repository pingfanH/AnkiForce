package ankiforce.pingfanh.top;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

final class ReviewRecovery {
    static final String RECOVER = "ankiforce.pingfanh.top.RECOVER_PLAN";

    // The foreground timer owns the deadline. This independent alarm survives normal process death.
    static void schedule(Context c) {
        Plan plan = new Plan(c);
        AlarmManager alarms = c.getSystemService(AlarmManager.class);
        PendingIntent recovery = PendingIntent.getBroadcast(c, 0, new Intent(c, PlanRestartReceiver.class).setAction(RECOVER),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (!plan.enabled() || !Access.privileged(c)) {
            alarms.cancel(recovery);
            return;
        }
        long now = System.currentTimeMillis();
        long time = plan.due() > now ? plan.due() : now + 5 * Plan.MINUTE;
        alarms.setAndAllowWhileIdle(AlarmManager.RTC, time, recovery);
    }
}
