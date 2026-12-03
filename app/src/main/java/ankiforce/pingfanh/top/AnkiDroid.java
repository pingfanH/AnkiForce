package ankiforce.pingfanh.top;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** AnkiDroid's FlashCardsContract. All provider calls run on the same worker. */
final class AnkiDroid {
    static final String PACKAGE = "com.ichi2.anki";
    static final String PERMISSION = PACKAGE + ".permission.READ_WRITE_DATABASE";
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Uri BASE = Uri.parse("content://com.ichi2.anki.flashcards");
    private static final Uri SCHEDULE = Uri.withAppendedPath(BASE, "schedule");
    private static final Uri DECKS = Uri.withAppendedPath(BASE, "decks");
    private static final Uri NOTES = Uri.withAppendedPath(BASE, "notes");
    private static final Uri MODELS = Uri.withAppendedPath(BASE, "models");
    private final ContentResolver resolver;

    record Deck(long id, String name) {
        @Override public String toString() { return name; }
    }

    record CardKey(long note, int ord, long id, int reps) {
        Uri uri() {
            return BASE.buildUpon().appendPath("notes").appendPath(Long.toString(note))
                    .appendPath("cards").appendPath(Integer.toString(ord)).build();
        }
    }

    record Card(CardKey key, long sourceDeck, String deckName, String modelName, String templateName,
                String css, String front, String back, String[] intervals, boolean autoplay, Map<String, SpeechTags.Line> speech) {}

    static final class Problem extends RuntimeException {
        Problem(String message) { super(message); }
    }

    AnkiDroid(Context context) { resolver = context.getContentResolver(); }

    static boolean hasPermission(Context context) {
        return context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean installed(Context context) {
        try {
            context.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    static Intent reviewer(long deckId) {
        return new Intent(Intent.ACTION_VIEW)
                .setComponent(new ComponentName(PACKAGE, PACKAGE + ".Reviewer"))
                .putExtra("deckId", deckId);
    }

    private Cursor query(Uri uri, String[] columns, String selection, String[] args) {
        Cursor cursor = resolver.query(uri, columns, selection, args, null);
        if (cursor == null) throw new Problem("无法连接 AnkiDroid，请先在 AnkiDroid 中打开牌组，并确认已启用 API。");
        return cursor;
    }

    List<Deck> decks() {
        long selected = -1;
        try (Cursor c = query(Uri.withAppendedPath(BASE, "selected_deck"),
                new String[]{"deck_id"}, null, null)) {
            if (c.moveToFirst()) selected = c.getLong(0);
        }
        List<Deck> decks = new ArrayList<>();
        for (Map.Entry<Long, String> entry : deckNames(null).entrySet()) {
            Deck deck = new Deck(entry.getKey(), entry.getValue());
            if (deck.id() == selected) decks.add(0, deck);
            else decks.add(deck);
        }
        return decks;
    }

    private Map<Long, String> deckNames(Map<Long, Integer> counts) {
        Map<Long, String> names = new LinkedHashMap<>();
        String[] columns = counts == null ? new String[]{"deck_id", "deck_name"}
                : new String[]{"deck_id", "deck_name", "deck_count"};
        try (Cursor c = query(DECKS, columns, null, null)) {
            while (c.moveToNext()) {
                long id = c.getLong(0);
                names.put(id, c.getString(1));
                if (counts != null) {
                    JSONArray due = new JSONArray(c.getString(2));
                    int total = 0;
                    for (int i = 0; i < due.length(); i++) total += Math.min(100, Math.max(0, due.optInt(i)));
                    counts.put(id, total);
                }
            }
        } catch (JSONException e) {
            throw new Problem("无法读取 AnkiDroid 的牌组待学数量。");
        }
        return names;
    }

    DeckOrder.Draw<Card> next(List<Long> chosen, List<Long> remaining, int requested, boolean random) {
        Map<Long, Integer> counts = new HashMap<>();
        Map<Long, String> names = deckNames(counts);
        if (remaining == null) {
            List<Long> order = DeckOrder.groups(chosen, names, random);
            if (order.isEmpty()) throw new Problem("所选牌组已删除，请重新选择牌组。");
            // A learning-ahead card can be immediately available even with a zero due count.
            for (long id : order) {
                if (counts.getOrDefault(id, 0) > 0) continue;
                try (Cursor c = query(SCHEDULE, new String[]{"note_id"}, "deckID=?", new String[]{Long.toString(id)})) {
                    if (c.moveToFirst()) counts.put(id, 1);
                }
            }
            remaining = DeckOrder.allocate(order, counts, requested);
        }
        return DeckOrder.draw(remaining, counts, id -> names.containsKey(id) ? nextInDeck(id, names) : null);
    }

    private Card nextInDeck(long deckId, Map<Long, String> names) {
        long note;
        int ord;
        String[] intervals;
        try (Cursor c = query(SCHEDULE, new String[]{"note_id", "ord", "next_review_times"},
                "deckID=?", new String[]{Long.toString(deckId)})) {
            if (!c.moveToFirst()) return null;
            note = c.getLong(0);
            ord = c.getInt(1);
            try {
                JSONArray times = new JSONArray(c.getString(2));
                if (times.length() != 4) throw new Problem("请使用 AnkiDroid 2.25.3 或更新版本的调度器。");
                intervals = new String[4];
                for (int i = 0; i < 4; i++) intervals[i] = times.optString(i);
            } catch (org.json.JSONException e) {
                throw new Problem("无法读取 AnkiDroid 的评分选项。");
            }
        }
        return readCard(new CardKey(note, ord, 0, 0), deckId, names, intervals);
    }

    Card previous(CardKey key) {
        Card card = readCard(key, 0, deckNames(null), new String[0]);
        if (card.key().id() != key.id()) throw new Problem("上一张卡已被替换。");
        return card;
    }

    private Card readCard(CardKey address, long deckId, Map<Long, String> names, String[] intervals) {
        long note = address.note();
        int ord = address.ord();
        long mid;
        String values;
        try (Cursor c = query(Uri.withAppendedPath(NOTES, Long.toString(note)), new String[]{"mid", "flds"}, null, null)) {
            if (!c.moveToFirst()) throw new Problem("笔记已更改，请重新取卡。");
            mid = c.getLong(0);
            values = c.getString(1);
        }
        String name, css, fields;
        int templateOrd;
        Uri model = Uri.withAppendedPath(MODELS, Long.toString(mid));
        try (Cursor c = query(model, new String[]{"name", "css", "field_names", "type"}, null, null)) {
            if (!c.moveToFirst()) throw new Problem("无法读取这张卡的笔记类型。");
            name = c.getString(0);
            css = c.getString(1);
            fields = c.getString(2);
            templateOrd = c.getInt(3) == 1 ? 0 : ord;
        }
        String[] columns = {"_id", "reps", "question", "answer", "card_name", "deck_id"};
        try (Cursor c = query(address.uri(), columns, null, null)) {
            if (!c.moveToFirst()) throw new Problem("这张卡已更改，请重新开始复习。");
            CardKey key = new CardKey(note, ord, c.getLong(0), c.getInt(1));
            long actualDeck = c.getLong(5);
            String deckName = names.getOrDefault(actualDeck, names.get(deckId));
            String front = c.getString(2), back = c.getString(3), template = c.getString(4);
            Map<String, SpeechTags.Line> speech = Collections.emptyMap();
            if (front.contains("[anki:play:") || back.contains("[anki:play:")) {
                String[] keys = fields.split("\u001f", -1), data = values.split("\u001f", -1);
                Map<String, String> content = new HashMap<>();
                for (int i = 0; i < Math.min(keys.length, data.length); i++) content.put(keys[i], data[i]);
                content.put("Deck", deckName);
                content.put("Type", name);
                content.put("Card", template);
                content.put("FrontSide", front);
                Uri formats = model.buildUpon().appendPath("templates").appendPath(Integer.toString(templateOrd)).build();
                try (Cursor fmt = query(formats, new String[]{"question_format", "answer_format"}, null, null)) {
                    if (fmt.moveToFirst()) speech = SpeechTags.resolve(fmt.getString(0), fmt.getString(1), front, back, content, ord);
                }
            }
            return new Card(key, deckId, deckName, name, template, css, front, back, intervals, autoplay(actualDeck), speech);
        }
    }

    private boolean autoplay(long deck) {
        try (Cursor c = query(Uri.withAppendedPath(DECKS, Long.toString(deck)), new String[]{"options"}, null, null)) {
            return !c.moveToFirst() || new JSONObject(c.getString(0)).optBoolean("autoplay", true);
        } catch (JSONException e) {
            return true;
        }
    }

    private CardKey current(CardKey key) {
        try (Cursor c = query(key.uri(), new String[]{"_id", "reps"}, null, null)) {
            if (!c.moveToFirst()) return null;
            return new CardKey(key.note(), key.ord(), c.getLong(0), c.getInt(1));
        }
    }

    boolean advanced(CardKey key) {
        CardKey now = current(key);
        return now != null && now.id() == key.id() && now.reps() > key.reps();
    }

    boolean grade(CardKey key, int ease, long millis) {
        if (!key.equals(current(key))) return false;
        ContentValues values = new ContentValues();
        values.put("note_id", key.note());
        values.put("ord", key.ord());
        values.put("answer_ease", ease);
        values.put("time_taken", millis);
        resolver.update(SCHEDULE, values, null, null);
        // The provider can return an updated row even when its scheduler rejects the answer.
        if (!advanced(key)) throw new Problem("AnkiDroid 未确认本次评分，请在原牌组中查看后重新开启计划。");
        return true;
    }

    static String explain(RuntimeException error) {
        if (error instanceof Problem) return error.getMessage();
        if (error instanceof SecurityException) return "请允许访问 AnkiDroid 数据库，并在 AnkiDroid 设置中启用 API。";
        if (error instanceof UnsupportedOperationException) return "请将 AnkiDroid 更新至 2.25.3 或更新版本。";
        return "无法读取或更新卡片。请打开 AnkiDroid 确认牌组可用，再重新开启计划。";
    }
}
