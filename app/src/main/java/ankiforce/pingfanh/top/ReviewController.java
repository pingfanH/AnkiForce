package ankiforce.pingfanh.top;

import android.content.ContextWrapper;
import android.app.Activity;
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
import android.view.WindowManager;
import android.widget.Toast;

import java.util.function.Consumer;
import java.util.function.Supplier;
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
    private static boolean pickingMedia;
    private final boolean enhancedWindow;
    private boolean connected, busy, entryRequested;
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
        if (activity != null && Access.privileged(activity)) next = activity;
        else if (hasAccessibilityWindow()) next = accessibility;
        else if (enhanced != null && Access.privileged(enhanced)) next = enhanced;
        if (activity != null && next != activity) activity.finishActivityHost();
        if (active == next) return;
        if (active != null) active.disconnect();
        active = next;
        if (next != null) next.connect();
    }
    private ReviewPopup popup;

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
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen, filter);
        wake();
    }

    void leavingActivity() {
        if (connected && popup != null && !busy && !pickingMedia && plan.pending() == null
                && plan.enabled() && plan.due() <= System.currentTimeMillis() && unlocked()) plan.snooze();
    }

    void interrupt() {
        if (popup != null && !busy) plan.snooze();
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
        if (!connected || !plan.enabled() || !unlocked()) {
            hide();
            finishActivityHost();
            return;
        }
        long delay = plan.due() - System.currentTimeMillis();
        if (delay > 0) {
            hide();
            finishActivityHost();
            main.postDelayed(timer, delay);
            return;
        }
        if (busy || pickingMedia || popup != null || entryRequested) return;
        if (!AnkiDroid.hasPermission(this)) {
            fail("访问 AnkiDroid 的权限已关闭，请重新授权。");
            return;
        }
        AnkiDroid.CardKey pending = plan.pending();
        if (pending != null) {
            if (SystemClock.elapsedRealtime() < nativeStartupUntil || OriginalReviewActivity.owns(plan.run(), pending)) {
                main.postDelayed(timer, 1000);
                return;
            }
            // The service may have died after AnkiDroid saved a grade. Read, never replay, that write.
            work(() -> anki.advanced(pending), this::settle);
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
                if (this == enhanced) requestEntry();
                else show(draw.card());
            }
        });
    }

    private void show(AnkiDroid.Card card) {
        boolean inActivity = getBaseContext() instanceof Activity;
        int type = inActivity ? WindowManager.LayoutParams.TYPE_APPLICATION : WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        Context visual = getBaseContext();
        AnkiDroid.CardKey previous = plan.previous();
        popup = new ReviewPopup(visual, type, plan, card, media, previous == null ? null : () -> anki.previous(previous),
                ease -> grade(card, ease, popup.answerMillis()),
                plan::snooze, () -> openDeck(card), this::chooseMedia);
        try {
            popup.show();
            audio.enter();
            popup.showQuestion();
        } catch (WindowManager.BadTokenException | SecurityException e) {
            fail(inActivity ? "复习页面已关闭，请重新打开本轮复习。" : "请在系统设置中重新开启背词无障碍服务。");
        }
    }

    private void finishActivityHost() {
        if (getBaseContext() instanceof ScheduledReviewActivity host && !host.isFinishing()) host.finishAndRemoveTask();
    }

    static boolean hasAccessibilityWindow() {
        return accessibility != null && Access.windowMode(accessibility) != Access.WindowMode.ROOT;
    }

    static void homeVisible(Activity home) {
        if (active != null && active == enhanced && active.entryRequested && active.plan.enabled()
                && active.plan.due() <= System.currentTimeMillis() && active.unlocked()) {
            home.startActivity(ScheduledReviewActivity.intent(home));
        }
    }

    private void requestEntry() {
        entryRequested = true;
        if (Access.root(this)) {
            Access.IO.execute(() -> {
                try { RootMedia.openReview(getCacheDir()); } catch (java.io.IOException ignored) { }
            });
        } else {
            try { startActivity(ScheduledReviewActivity.intent(this)); } catch (SecurityException ignored) { }
            hostEntry = PendingIntent.getActivity(this, 2, ScheduledReviewActivity.intent(this),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_ONE_SHOT);
            PendingIntent entry = hostEntry;
            AnkiDroid.IO.execute(() -> ModuleMedia.showWhenAnkiVisible(entry));
        }
    }

    private void cancelEntry() {
        entryRequested = false;
        if (hostEntry != null) {
            hostEntry.cancel();
            hostEntry = null;
        }
    }

    private void chooseMedia() {
        if (busy || pickingMedia || popup == null) return;
        ReviewPopup target = popup;
        String run = plan.run();
        ResultReceiver receiver = new ResultReceiver(main) {
            @Override protected void onReceiveResult(int resultCode, Bundle data) {
                pickingMedia = false;
                if (active != null) active.wake();
                if (!connected) return;
                if (popup == target && plan.enabled() && run.equals(plan.run()) && unlocked()
                        && plan.due() <= System.currentTimeMillis()) {
                    target.show();
                    audio.enter();
                    if (resultCode == Activity.RESULT_OK) target.mediaChanged();
                } else if (popup == target) hide();
                wake();
            }
        };
        pickingMedia = true;
        try {
            startActivity(new Intent(this, MediaFolderActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MediaFolderActivity.RESULT, receiver));
            target.interruptAudio();
            target.hide();
            audio.leave();
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            receiver.send(Activity.RESULT_CANCELED, null);
            toast("无法打开系统文件选择器");
        }
    }

    private void grade(AnkiDroid.Card card, int ease, long millis) {
        if (busy || popup == null || !plan.enabled()) return;
        popup.saving();
        if (!plan.beginGrade(card.key(), card.sourceDeck())) {
            fail("无法保存本轮进度，请检查设备存储空间。");
            return;
        }
        work(() -> anki.grade(card.key(), ease, millis), confirmed -> {
            if (!confirmed) {
                toast("卡片已在 AnkiDroid 中更改，正在重新取卡");
            }
            settle(confirmed);
        });
    }

    private void settle(boolean confirmed) {
        dismissCard();
        if (plan.settle(confirmed)) {
            audio.leave();
            toast("本轮复习已完成");
        }
    }

    private void openDeck(AnkiDroid.Card card) {
        if (busy || popup == null || !plan.enabled()) return;
        if (!plan.beginGrade(card.key(), card.sourceDeck())) {
            fail("无法保存本轮进度，请检查设备存储空间。");
            return;
        }
        nativeStartupUntil = SystemClock.elapsedRealtime() + 3500;
        try {
            startActivity(OriginalReviewActivity.intent(this, plan.run(), card));
            hide();
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            nativeStartupUntil = 0;
            plan.settle(false);
            toast("无法打开原牌组，请检查 AnkiDroid 是否可用");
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
                    if (connected && run.equals(plan.run())) success.accept(result);
                    wake();
                });
            } catch (RuntimeException e) {
                main.post(() -> {
                    if (generation != token) return;
                    busy = false;
                    if (connected && run.equals(plan.run())) fail(AnkiDroid.explain(e));
                    wake();
                });
            }
        });
    }

    private void hide() {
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

    private void fail(String reason) {
        hide();
        plan.pause("计划已暂停。" + reason);
        toast(reason);
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    void configurationChanged() {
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
