package ankiforce.pingfanh.top;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class Plan {
    static final String RUN = "run", DUE = "due";
    private static final String MANUAL_LIGHT = "manual_light";
    static final long MINUTE = 60_000L;
    private static final int[] CONNECTION_RETRY_SECONDS = {3, 12, 30, 60, 300};
    final SharedPreferences prefs;

    private final Context app;
    Plan(Context context) {
        app = context.getApplicationContext();
        prefs = app.getSharedPreferences("plan", Context.MODE_PRIVATE);
    }

    String run() { return prefs.getString(RUN, ""); }
    boolean enabled() { return !run().isEmpty(); }
    long due() { return prefs.getLong(DUE, 0); }
    List<Long> deckIds() {
        if (prefs.contains("decks")) return parseIds(prefs.getString("decks", ""));
        List<Long> ids = new ArrayList<>();
        if (prefs.contains("deck")) {
            ids.add(prefs.getLong("deck", 0)); // Plans created by version 1.0.
        }
        return ids;
    }
    boolean random() { return prefs.getBoolean("random", false); }
    boolean light() { return prefs.getBoolean("light_reminders", false); }
    boolean manualLight() { return prefs.getBoolean(MANUAL_LIGHT, false); }
    boolean readLightAloud() { return prefs.getBoolean("light_read_aloud", false); }
    void setReadLightAloud(boolean enabled) { prefs.edit().putBoolean("light_read_aloud", enabled).apply(); }

    private static List<Long> parseIds(String text) {
        List<Long> ids = new ArrayList<>();
        for (String id : text.split(",")) if (!id.isEmpty()) ids.add(Long.parseLong(id));
        return ids;
    }
    List<Long> remaining() {
        String saved = prefs.getString("round_queue", null);
        return saved == null ? null : parseIds(saved);
    }
    void saveQueue(List<Long> remaining) {
        String queue = TextUtils.join(",", remaining);
        if (!queue.equals(prefs.getString("round_queue", null))) {
            prefs.edit().putString("round_queue", queue).putInt("round_target", done() + remaining.size()).apply();
        }
    }
    int roundTarget() { return prefs.getInt("round_target", goal()); }
    int goal() { return prefs.getInt("goal", 5); }
    int forceMinutes() {
        return prefs.getInt("force_minutes", light() ? 30 : prefs.getInt("minutes", 30));
    }

    int lightIntervalSeconds() {
        if (prefs.contains("light_interval_seconds")) return prefs.getInt("light_interval_seconds", 20);
        // Keep the interval of a running legacy plan and convert saved non-default minute settings.
        if (enabled() && light()) return prefs.getInt("minutes", 30) * 60;
        int oldMinutes = prefs.getInt("light_minutes", 30);
        return oldMinutes == 30 ? 20 : oldMinutes * 60;
    }

    private long intervalMillis() {
        return light() ? lightIntervalSeconds() * 1000L : forceMinutes() * MINUTE;
    }

    int configuredGoal(boolean forLight) {
        if (!forLight) return prefs.getInt("force_goal", light() ? 5 : goal());
        // Finish an existing legacy round with its original quota. A new light plan starts at two cards.
        return prefs.getInt("light_goal", enabled() && light() ? goal() : 2);
    }
    int lightSeconds() { return prefs.getInt("light_seconds", 20); }
    int done() { return prefs.getInt("done", 0); }
    String status() { return prefs.getString("status", ""); }

    void startForce(List<Long> decks, boolean random, int minutes, int goal) {
        start(decks, random, goal, false, minutes * MINUTE, prefs.edit().putInt("force_minutes", minutes));
    }

    void startLight(List<Long> decks, boolean random, int intervalSeconds, int goal, int staySeconds) {
        SharedPreferences.Editor edit = prefs.edit().putInt("light_interval_seconds", intervalSeconds)
                .putInt("light_seconds", staySeconds).remove("light_minutes");
        start(decks, random, goal, true, intervalSeconds * 1000L, edit);
    }

    private void start(List<Long> decks, boolean random, int goal, boolean light, long intervalMs, SharedPreferences.Editor edit) {
        if (light) edit.putInt("force_minutes", forceMinutes());
        clearPending(edit).putInt("force_goal", light ? configuredGoal(false) : goal)
                .putInt("light_goal", light ? goal : configuredGoal(true))
                .remove(MANUAL_LIGHT).remove("previous_note").remove("previous_ord").remove("previous_id")
                .remove("previous_reps").putString(RUN, UUID.randomUUID().toString())
                .putString("decks", TextUtils.join(",", decks)).putBoolean("random", random).putBoolean("light_reminders", light)
                .remove("last_deck").remove("deck").remove("name").remove("round_queue").remove("round_target")
                .remove("minutes").putInt("goal", goal).putInt("done", 0)
                .putLong(DUE, System.currentTimeMillis() + intervalMs)
                .remove("connection_retry").putString("status", "").apply();
        ReviewRecovery.schedule(app);
    }

    void pause(String message) {
        prefs.edit().remove(RUN).remove(DUE).remove(MANUAL_LIGHT).putString("status", message).apply();
        ReviewRecovery.schedule(app);
    }

    String handleAnkiFailure(RuntimeException error) {
        String reason = AnkiDroid.explain(error);
        if (error instanceof AnkiDroid.Unavailable) {
            int step = prefs.getInt("connection_retry", 0);
            int seconds = CONNECTION_RETRY_SECONDS[step];
            reason += "，" + (seconds >= 60 ? seconds / 60 + " 分钟" : seconds + " 秒") + "后重试";
            prefs.edit().putInt("connection_retry", Math.min(step + 1, CONNECTION_RETRY_SECONDS.length - 1))
                    .putLong(DUE, System.currentTimeMillis() + seconds * 1000L).putString("status", reason).apply();
            ReviewRecovery.schedule(app);
        } else {
            pause("计划已暂停。" + reason);
        }
        return reason;
    }

    void ankiConnected() {
        if (prefs.contains("connection_retry")) prefs.edit().remove("connection_retry").remove("status").apply();
    }

    void now() {
        if (!enabled()) return;
        prefs.edit().putBoolean(MANUAL_LIGHT, light()).remove("connection_retry")
                .putLong(DUE, System.currentTimeMillis()).putString("status", "").apply();
        ReviewRecovery.schedule(app);
    }

    void snooze() {
        snooze("本轮已推迟 5 分钟");
    }

    void snooze(String reason) {
        prefs.edit().remove(MANUAL_LIGHT).remove("connection_retry").putLong(DUE, System.currentTimeMillis() + 5 * MINUTE)
                .putString("status", reason).apply();
        ReviewRecovery.schedule(app);
    }

    void deferReminder() {
        prefs.edit().remove(MANUAL_LIGHT).putLong(DUE, System.currentTimeMillis() + intervalMillis())
                .remove("connection_retry").remove("status").apply();
        ReviewRecovery.schedule(app);
    }

    private SharedPreferences.Editor nextRound(SharedPreferences.Editor edit, String message) {
        return edit.remove("round_queue").remove("round_target").putInt("done", 0)
                .putLong(DUE, System.currentTimeMillis() + intervalMillis())
                .putString("status", message);
    }

    void empty() {
        String status = done() == 0 ? "所选牌组暂时没有可复习的卡片" : "本轮已答 " + done() + " 次";
        nextRound(prefs.edit().remove(MANUAL_LIGHT), status).apply();
        ReviewRecovery.schedule(app);
    }

    AnkiDroid.CardKey pending() {
        if (!prefs.contains("pending_id")) return null;
        return new AnkiDroid.CardKey(prefs.getLong("pending_note", 0), prefs.getInt("pending_ord", 0),
                prefs.getLong("pending_id", 0), prefs.getInt("pending_reps", 0));
    }

    AnkiDroid.CardKey previous() {
        if (!prefs.contains("previous_id")) return null;
        return new AnkiDroid.CardKey(prefs.getLong("previous_note", 0), prefs.getInt("previous_ord", 0),
                prefs.getLong("previous_id", 0), prefs.getInt("previous_reps", 0));
    }

    // Persist the pre-answer state before sending a write to another process.
    boolean beginGrade(AnkiDroid.CardKey key, long deck) {
        return prefs.edit().putLong("pending_note", key.note()).putInt("pending_ord", key.ord())
                .putLong("pending_deck", deck)
                .putLong("pending_id", key.id()).putInt("pending_reps", key.reps()).commit();
    }

    private SharedPreferences.Editor clearPending(SharedPreferences.Editor edit) {
        return edit.remove("pending_note").remove("pending_ord").remove("pending_id").remove("pending_reps")
                .remove("pending_deck");
    }

    boolean settle(boolean graded) {
        AnkiDroid.CardKey pending = pending();
        if (pending == null) return false;
        SharedPreferences.Editor edit = clearPending(prefs.edit());
        boolean complete = false;
        if (graded) {
            edit.putLong("previous_note", pending.note()).putInt("previous_ord", pending.ord())
                    .putLong("previous_id", pending.id()).putInt("previous_reps", pending.reps());
            List<Long> queue = remaining();
            if (queue != null) queue.remove(Long.valueOf(prefs.getLong("pending_deck", 0)));
            int answered = done() + 1;
            // A grade journal from an older APK may predate the per-round queue.
            complete = queue == null ? answered >= goal() : queue.isEmpty();
            if (complete) {
                nextRound(edit, "上一轮已完成");
                if (manualLight()) edit.putLong(DUE, System.currentTimeMillis());
            } else {
                edit.putInt("done", answered);
                if (queue != null) edit.putString("round_queue", TextUtils.join(",", queue));
                // A round covering more selected decks can span several timed batches.
                if (light() && !manualLight() && answered % goal() == 0)
                    edit.putLong(DUE, System.currentTimeMillis() + intervalMillis()).remove("status");
            }
        }
        edit.apply();
        if (complete || (graded && light())) ReviewRecovery.schedule(app);
        return complete;
    }
}
