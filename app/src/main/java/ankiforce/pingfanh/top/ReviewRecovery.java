package ankiforce.pingfanh.top;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

final class ReviewRecovery {
    static final String RECOVER = "ankiforce.pingfanh.top.RECOVER_PLAN";

    static boolean exactAllowed(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    // The foreground timer owns the deadline. This independent alarm survives normal process death.
    static void schedule(Context c) {
        Plan plan = new Plan(c);
        AlarmManager alarms = c.getSystemService(AlarmManager.class);
        PendingIntent recovery = PendingIntent.getBroadcast(c, 0, new Intent(c, PlanRestartReceiver.class).setAction(RECOVER),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (!plan.enabled()) {
            alarms.cancel(recovery);
            return;
        }
        long now = System.currentTimeMillis();
        long time = plan.due() > now ? plan.due() : now + 5 * Plan.MINUTE;
        // A non-wakeup alarm can recover the foreground service at the next wake without
        // waking the phone to present a card that cannot be reviewed while locked.
        if (exactAllowed(c)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC, time, recovery);
                return;
            } catch (SecurityException ignored) {
                // The grant can change between checking and scheduling.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC, time, recovery);
    }
}
