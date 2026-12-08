package ankiforce.pingfanh.top;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

public final class EnhancedReviewService extends Service implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String CHANNEL = "scheduled_review";
    private static boolean running;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ReviewController review = new ReviewController(this, true);
    private Plan plan;
    private boolean verified, checking, destroyed;

    static void sync(Context c) {
        Intent service = new Intent(c, EnhancedReviewService.class);
        if (!new Plan(c).enabled() || !Access.canRunService(c)) {
            if (running) c.stopService(service);
        } else startIfNeeded(c, service);
    }

    static void restore(Context c) {
        if (new Plan(c).enabled() && Access.canRunService(c)) startIfNeeded(c, new Intent(c, EnhancedReviewService.class));
    }

    private static void startIfNeeded(Context c, Intent service) {
        if (running) return;
        try { c.startForegroundService(service); }
        catch (IllegalStateException | SecurityException e) { Log.w("AnkiForce", "Cannot start enhanced review", e); }
    }

    @Override public void onCreate() {
        super.onCreate();
        running = true;
        ReviewRecovery.schedule(this);
        plan = new Plan(this);
        plan.prefs.registerOnSharedPreferenceChangeListener(this);
        Access.state(this).registerOnSharedPreferenceChangeListener(this);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "定时背词", NotificationManager.IMPORTANCE_LOW));
        PendingIntent settings = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_review_card)
                .setContentTitle("背词计划运行中").setContentText("点此查看或暂停复习计划")
                .setOngoing(true).setContentIntent(settings).build();
        startForeground(1, notification);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!plan.enabled()) { stopSelf(); return START_NOT_STICKY; }
        if (Access.windowMode(this) == Access.WindowMode.AUTO
                && ((!Access.root(this) && (Access.moduleInThisProcess || ModuleMedia.active()))
                    || (plan.light() && Settings.canDrawOverlays(this)))) verified = true;
        if (!checking && !verified) {
            checking = true;
            Context app = getApplicationContext();
            Access.IO.execute(() -> {
                Access.refresh(app, false);
                main.post(() -> { checking = false; verified = true; check(); });
            });
        } else check();
        return START_STICKY;
    }

    private void check() {
        if (destroyed) return;
        if (!plan.enabled() || (verified && !Access.canRunService(this))) stopSelf();
        else if (verified) review.attach();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) { check(); }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        review.configurationChanged();
    }
    @Override public void onDestroy() {
        destroyed = true;
        running = false;
        plan.prefs.unregisterOnSharedPreferenceChangeListener(this);
        Access.state(this).unregisterOnSharedPreferenceChangeListener(this);
        review.detach();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
