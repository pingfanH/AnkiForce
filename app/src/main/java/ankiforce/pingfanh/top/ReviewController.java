package ankiforce.pingfanh.top;

import android.content.ContextWrapper;
import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.provider.Settings;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.IntConsumer;
import java.util.List;

final class ReviewController extends ContextWrapper implements SharedPreferences.OnSharedPreferenceChangeListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timer = this::tick;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { wake(); }
    };
    private Plan plan;
    private AnkiDroid anki;
    private MediaFiles media;
    private ReviewAudio audio;
    private static long nativeStartupUntil;
    private static ReviewController accessibility, enhanced, activity, active;
    private static MediaPick mediaPick;
    private final boolean enhancedWindow;
    private boolean connected, busy;
    private long entryDeadline;
    private PendingIntent hostEntry;
    private int generation;

    ReviewController(Context service, boolean enhancedWindow) {
        super(service);
        this.enhancedWindow = enhancedWindow;
    }

    void attach() {
        if (getBaseContext() instanceof ScheduledReviewActivity) activity = this;
        else if (enhancedWindow) enhanced = this;
        else accessibility = this;
        route();
    }

    void detach() {
        if (activity == this) activity = null;
        if (accessibility == this) accessibility = null;
        if (enhanced == this) enhanced = null;
        route();
    }

    static void route() {
        ReviewController next = null;
        if (hasAccessibilityWindow()) next = accessibility;
        else if (enhanced != null && Access.serviceOverlay(enhanced)) next = enhanced;
        else if (activity != null && ((ScheduledReviewActivity) activity.getBaseContext()).canHostReview()) next = activity;
        else if (enhanced != null && Access.privileged(enhanced)) next = enhanced;
        if (activity != null && next != activity) activity.finishActivityHost();
        if (active == next) return;
        if (active != null) {
            if (next == null && active.getBaseContext() instanceof ReviewService) active.interrupt();
            active.disconnect();
        }
        active = next;
        if (next != null) next.connect();
    }
    private ReviewWindow popup;
    private Dialog lightEntry;

    private void connect() {
        if (connected) return;
        plan = new Plan(this);
        anki = new AnkiDroid(this);
        media = new MediaFiles(this);
        audio = new ReviewAudio(this, () -> { if (popup != null) popup.interruptAudio(); });
        connected = true;
        plan.prefs.registerOnSharedPreferenceChangeListener(this);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen, filter);
        wake();
    }

    void leavingActivity() {
        if (connected && mediaPick == null && unlocked()) retryDueRound(R.string.review_interrupted);
    }

    void interrupt() {
        if (popup != null && mediaPick == null && unlocked()) retryDueRound(R.string.review_interrupted);
    }

    private void retryDueRound(int reason) {
        if (plan.enabled() && plan.due() <= System.currentTimeMillis() && plan.pending() == null) {
            plan.snooze(reason);
        }
        wake();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (Plan.RUN.equals(key) || Plan.DUE.equals(key)) {
            cancelEntry();
            wake();
        } else if ("pending_id".equals(key)) wake();
    }

    private void wake() {
        main.removeCallbacks(timer);
        if (connected) main.post(timer);
    }

    private boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void tick() {
        if (mediaPick != null && !mediaPick.run.equals(plan.run())) mediaPick.clear();
        if (!connected || !plan.enabled()) {
            hide();
            finishActivityHost();
            return;
        }
        long delay = plan.due() - System.currentTimeMillis();
        if (delay > 0) {
            hideCard();
            finishActivityHost();
            if (plan.light() && !(getBaseContext() instanceof Activity)) {
                if (unlocked()) {
                    // Some window managers hide the entry without detaching its decor.
                    delay = Math.min(delay, showLightEntry() ? Plan.MINUTE : 15_000);
                } else {
                    dismissLightEntry();
                    // Some devices finish unlocking after delivering USER_PRESENT.
                    if (getSystemService(PowerManager.class).isInteractive()) delay = Math.min(delay, 5_000);
                }
            } else dismissLightEntry();
            main.postDelayed(timer, delay);
            return;
        }
        if (!unlocked()) {
            hide();
            finishActivityHost();
            // Keyguard may still be locked when the unlock broadcast reaches this process.
            // Handler timeouts use uptime and do not wake a sleeping device.
            if (!(getBaseContext() instanceof Activity) && getSystemService(PowerManager.class).isInteractive())
                main.postDelayed(timer, 5_000);
            return;
        }
        if (busy || mediaPick != null) return;
        if (popup != null) {
            if (popup.interrupted()) {
                hide();
                retryDueRound(R.string.review_interrupted);
            } else main.postDelayed(timer, 5_000);
            return;
        }
        if (entryDeadline != 0) {
            long wait = entryDeadline - SystemClock.elapsedRealtime();
            if (wait > 0) main.postDelayed(timer, wait);
            else {
                cancelEntry();
                retryDueRound(R.string.review_did_not_open);
            }
            return;
        }
        if (!AnkiDroid.hasPermission(this)) {
            fail(R.string.anki_permission_revoked);
            return;
        }
        AnkiDroid.CardKey pending = plan.pending();
        if (pending != null) {
            if (SystemClock.elapsedRealtime() < nativeStartupUntil || OriginalReviewActivity.owns(plan.run(), pending)) {
                main.postDelayed(timer, 1000);
                return;
            }
            // The service may have died after AnkiDroid saved a grade. Read, never replay, that write.
            work(() -> anki.advanced(pending), this::confirmPendingGrade);
            return;
        }
        List<Long> decks = plan.deckIds();
        List<Long> remaining = plan.remaining();
        int requested = plan.goal() - plan.done();
        boolean random = plan.random();
        work(() -> {
            if (remaining == null) {
                ModuleMedia.probe(this, false);
                Access.state(this).edit().putBoolean("module", ModuleMedia.active()).apply();
                if (!enhancedWindow && Access.privileged(this)) main.post(() -> EnhancedReviewService.sync(this));
            }
            return anki.next(decks, remaining, requested, random);
        }, draw -> {
            if (plan.due() > System.currentTimeMillis() || !unlocked()) return;
            if (draw.card() == null) {
                hide();
                plan.empty();
                toast(plan.status());
            } else {
                plan.saveQueue(draw.remaining());
                if (this == enhanced && !Access.serviceOverlay(this)) requestEntry();
                else show(draw.card());
            }
        });
    }

    private int windowType() {
        if (getBaseContext() instanceof Activity) return WindowManager.LayoutParams.TYPE_APPLICATION;
        return this == enhanced ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
    }

    private Context windowContext(int type) {
        Context visual = getBaseContext();
        if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
            if (!Settings.canDrawOverlays(this)) return null;
            if (Build.VERSION.SDK_INT >= 30) {
                Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
                if (display == null) return null;
                return visual.createDisplayContext(display).createWindowContext(type, null);
            }
        }
        return visual;
    }

    private boolean showLightEntry() {
        if (lightEntry != null) {
            View decor = lightEntry.getWindow().getDecorView();
            if (lightEntry.isShowing() && decor.isAttachedToWindow() && decor.isShown()
                    && decor.getWindowVisibility() == View.VISIBLE) return true;
            dismissLightEntry();
        }
        int type = windowType();
        Context visual = windowContext(type);
        if (visual == null) return false;
        int size = visual.getResources().getDimensionPixelSize(R.dimen.light_handle_size);
        Dialog entry = new Dialog(visual, R.style.LightOverlayTheme) {
            final LightOverlayPosition position = new LightOverlayPosition(getWindow(), null, null);

            @Override public void show() {
                position.resize(size, size);
                super.show();
            }

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                return position.dispatch(event, super::dispatchTouchEvent);
            }
        };
        entry.setCancelable(false);
        entry.setContentView(R.layout.light_entry);
        Window window = entry.getWindow();
        window.setType(type);
        window.setTitle(getString(R.string.light_entry));
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        window.setBackgroundDrawableResource(R.drawable.light_strip);
        entry.findViewById(R.id.light_entry).setOnClickListener(v -> {
            if (!connected || lightEntry != entry || !plan.light() || !unlocked()) return;
            if (plan.manualLight() && plan.due() <= System.currentTimeMillis() && plan.pending() == null) {
                plan.deferReminder();
            } else plan.now();
        });
        window.getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { if (lightEntry == entry) wake(); }
        });
        entry.setOnDismissListener(dialog -> { if (lightEntry == entry) wake(); });
        try {
            entry.show();
            lightEntry = entry;
            return true;
        } catch (WindowManager.BadTokenException | SecurityException e) {
            return false;
        }
    }

    private void dismissLightEntry() {
        if (lightEntry == null) return;
        Dialog entry = lightEntry;
        lightEntry = null;
        try {
            entry.dismiss();
        } catch (IllegalArgumentException e) {
            if (entry.getWindow().getDecorView().isAttachedToWindow()) throw e;
        }
    }

    private void show(AnkiDroid.Card card) {
        dismissLightEntry();
        int type = windowType();
        Context visual = windowContext(type);
        if (visual == null) {
            if (!Settings.canDrawOverlays(this)) overlayUnavailable();
            else retryDueRound(R.string.display_unavailable);
            return;
        }
        AnkiDroid.CardKey previous = plan.previous();
        IntConsumer rate = ease -> grade(card, ease, popup.answerMillis());
        popup = plan.light()
                ? new LightReviewPopup(visual, type, plan, card, media, rate, plan::deferReminder, () -> openDeck(card))
                : new ReviewPopup(visual, type, plan, card, media, previous == null ? null : () -> anki.previous(previous),
                        rate, plan::snooze, () -> openDeck(card), this::chooseMedia);
        popup.setOnDismissListener(dialog -> { if (dialog == popup) wake(); });
        try {
            popup.show();
            if (!plan.light()) audio.enter();
            popup.showQuestion();
        } catch (WindowManager.BadTokenException | SecurityException e) {
            if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) overlayUnavailable();
            else fail(getBaseContext() instanceof Activity ? R.string.review_host_closed : R.string.enable_accessibility_again);
        }
    }

    private void overlayUnavailable() {
        hide();
        retryDueRound(R.string.review_overlay_unavailable);
        toast(R.string.review_overlay_unavailable);
    }

    private void finishActivityHost() {
        if (getBaseContext() instanceof ScheduledReviewActivity host && !host.isFinishing()) host.finishAndRemoveTask();
    }

    static boolean hasAccessibilityWindow() {
        return accessibility != null && Access.windowMode(accessibility) != Access.WindowMode.ROOT;
    }

    static boolean hasReviewHost() {
        return active != null || mediaPick != null;
    }

    static void wakeConnected() {
        if (active != null) active.wake();
    }

    static void homeVisible(Activity home) {
        wakeConnected();
        if (active != null && active == enhanced && !Access.serviceOverlay(home) && active.entryDeadline != 0 && active.plan.enabled()
                && active.plan.due() <= System.currentTimeMillis() && active.unlocked()) {
            home.startActivity(ScheduledReviewActivity.intent(home));
        }
    }

    private void requestEntry() {
        entryDeadline = SystemClock.elapsedRealtime() + 30_000;
        try { startActivity(ScheduledReviewActivity.intent(this)); } catch (SecurityException ignored) { }
        hostEntry = PendingIntent.getActivity(this, 2, ScheduledReviewActivity.intent(this),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_ONE_SHOT);
        PendingIntent entry = hostEntry;
        AnkiDroid.IO.execute(() -> ModuleMedia.showWhenAnkiVisible(entry));
    }

    private void cancelEntry() {
        entryDeadline = 0;
        if (hostEntry != null) {
            hostEntry.cancel();
            hostEntry = null;
        }
    }

    private final class MediaPick extends ResultReceiver implements Runnable {
        final ReviewWindow target = popup;
        final String run = plan.run();

        MediaPick() { super(main); }

        void clear() {
            main.removeCallbacks(this);
            mediaPick = null;
        }

        @Override public void run() {
            if (mediaPick != this) return;
            clear();
            if (run.equals(plan.run())) retryDueRound(R.string.media_picker_interrupted);
            wakeConnected();
        }

        @Override protected void onReceiveResult(int resultCode, Bundle data) {
            if (mediaPick != this) return;
            main.removeCallbacks(this);
            if (resultCode == MediaFolderActivity.VISIBLE) return;
            if (resultCode == MediaFolderActivity.AWAY) {
                main.postDelayed(this, 5 * Plan.MINUTE);
                return;
            }
            clear();
            wakeConnected();
            if (!connected || popup != target) return;
            if (run.equals(plan.run()) && unlocked() && plan.due() <= System.currentTimeMillis()) {
                try {
                    target.show();
                    audio.enter();
                    if (resultCode == Activity.RESULT_OK) target.mediaChanged();
                } catch (WindowManager.BadTokenException | SecurityException e) {
                    hide();
                    retryDueRound(R.string.review_interrupted);
                }
            } else hide();
        }
    }

    private void chooseMedia() {
        if (busy || mediaPick != null || popup == null) return;
        MediaPick receiver = new MediaPick();
        mediaPick = receiver;
        main.postDelayed(receiver, 30_000);
        try {
            startActivity(new Intent(this, MediaFolderActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MediaFolderActivity.RESULT, receiver));
            popup.interruptAudio();
            popup.hide();
            audio.leave();
            wake();
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            receiver.send(Activity.RESULT_CANCELED, null);
            toast(R.string.system_picker_failed);
        }
    }

    static void reviewFromHome(Activity home) {
        if (mediaPick != null) {
            mediaPick.clear();
            if (active != null) active.hide();
        }
        if (new Plan(home).light() || Access.serviceOverlay(home) || hasAccessibilityWindow()) {
            EnhancedReviewService.sync(home);
            route();
            wakeConnected();
        } else home.startActivity(ScheduledReviewActivity.fromHome(home));
    }

    private void grade(AnkiDroid.Card card, int ease, long millis) {
        if (busy || popup == null || !plan.enabled()) return;
        popup.saving();
        if (!plan.beginGrade(card.key(), card.sourceDeck(), true)) {
            fail(R.string.save_progress_failed);
            return;
        }
        work(() -> anki.grade(card.key(), ease, millis), result -> {
            if (result == AnkiDroid.GradeResult.STALE_CARD) {
                toast(R.string.card_changed_reloading);
                settle(false);
            } else confirmPendingGrade(result == AnkiDroid.GradeResult.CONFIRMED);
        });
    }

    private void confirmPendingGrade(boolean confirmed) {
        if (!confirmed && plan.submittedGrade()) {
            if (plan.scheduleGradeCheck()) {
                hideCard();
                return;
            }
            toast(R.string.grade_unconfirmed_reloading);
        }
        settle(confirmed);
    }

    private void settle(boolean confirmed) {
        dismissCard();
        if (plan.settle(confirmed)) {
            audio.leave();
            if (!plan.manualLight()) toast(R.string.round_complete);
        }
    }

    private void openDeck(AnkiDroid.Card card) {
        if (busy || popup == null || !plan.enabled()) return;
        if (!plan.beginGrade(card.key(), card.sourceDeck(), false)) {
            fail(R.string.save_progress_failed);
            return;
        }
        nativeStartupUntil = SystemClock.elapsedRealtime() + 3500;
        try {
            startActivity(OriginalReviewActivity.intent(this, plan.run(), card));
            hide();
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            nativeStartupUntil = 0;
            plan.settle(false);
            toast(R.string.open_deck_failed);
        }
    }

    private <T> void work(Supplier<T> operation, Consumer<T> success) {
        busy = true;
        String run = plan.run();
        int token = generation;
        AnkiDroid.IO.execute(() -> {
            try {
                T result = operation.get();
                main.post(() -> {
                    if (generation != token) return;
                    busy = false;
                    if (connected && run.equals(plan.run())) {
                        plan.ankiConnected();
                        success.accept(result);
                    }
                    wake();
                });
            } catch (RuntimeException e) {
                main.post(() -> {
                    if (generation != token) return;
                    busy = false;
                    if (connected && run.equals(plan.run())) {
                        hide();
                        toast(plan.handleAnkiFailure(e));
                    }
                    wake();
                });
            }
        });
    }

    private void hide() {
        dismissLightEntry();
        hideCard();
    }

    private void hideCard() {
        cancelEntry();
        dismissCard();
        if (audio != null) audio.leave();
    }

    private void dismissCard() {
        if (popup != null) {
            popup.dismiss();
            popup = null;
        }
    }

    private void fail(int reason) {
        hide();
        plan.pauseFor(reason);
        toast(reason);
    }

    private void toast(int message) { toast(getString(message)); }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    void configurationChanged() {
        dismissLightEntry();
        dismissCard();
        wake();
    }

    private void disconnect() {
        if (!connected) return;
        connected = false;
        generation++;
        busy = false;
        main.removeCallbacks(timer);
        plan.prefs.unregisterOnSharedPreferenceChangeListener(this);
        unregisterReceiver(screen);
        hide();
    }

}
