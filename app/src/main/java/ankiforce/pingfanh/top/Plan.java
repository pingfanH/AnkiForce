package ankiforce.pingfanh.top;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class Plan {
    static final String RUN = "run", DUE = "due";
    static final long MINUTE = 60_000L;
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
    int minutes() { return prefs.getInt("minutes", 30); }
    int goal() { return prefs.getInt("goal", 5); }
    int done() { return prefs.getInt("done", 0); }
    String status() { return prefs.getString("status", ""); }

    void start(List<Long> decks, boolean random, int minutes, int goal) {
        clearPending(prefs.edit()).remove("previous_note").remove("previous_ord").remove("previous_id")
                .remove("previous_reps").putString(RUN, UUID.randomUUID().toString())
                .putString("decks", TextUtils.join(",", decks)).putBoolean("random", random)
                .remove("last_deck").remove("deck").remove("name").remove("round_queue").remove("round_target")
                .putInt("minutes", minutes).putInt("goal", goal).putInt("done", 0)
                .putLong(DUE, System.currentTimeMillis() + minutes * MINUTE)
                .putString("status", "").apply();
        ReviewRecovery.schedule(app);
    }

    void pause(String message) {
        prefs.edit().remove(RUN).remove(DUE).putString("status", message).apply();
        ReviewRecovery.schedule(app);
    }

    void now() {
        prefs.edit().putLong(DUE, System.currentTimeMillis()).putString("status", "").apply();
        ReviewRecovery.schedule(app);
    }

    void snooze() {
        snooze("本轮已推迟 5 分钟");
    }

    void snooze(String reason) {
        prefs.edit().putLong(DUE, System.currentTimeMillis() + 5 * MINUTE)
                .putString("status", reason).apply();
        ReviewRecovery.schedule(app);
    }

    private SharedPreferences.Editor nextRound(SharedPreferences.Editor edit, String message) {
        return edit.remove("round_queue").remove("round_target").putInt("done", 0)
                .putLong(DUE, System.currentTimeMillis() + minutes() * MINUTE)
                .putString("status", message);
    }

    void empty() {
        String status = done() == 0 ? "所选牌组暂时没有可复习的卡片" : "本轮已答 " + done() + " 次";
        nextRound(prefs.edit(), status).apply();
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
            if (complete) nextRound(edit, "上一轮已完成");
            else {
                edit.putInt("done", answered);
                if (queue != null) edit.putString("round_queue", TextUtils.join(",", queue));
            }
        }
        edit.apply();
        if (complete) ReviewRecovery.schedule(app);
        return complete;
    }
}
