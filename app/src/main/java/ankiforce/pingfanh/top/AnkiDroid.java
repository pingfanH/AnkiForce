package ankiforce.pingfanh.top;

import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteTableLockedException;
import android.net.Uri;
import android.os.RemoteException;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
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
    private final PackageManager packages;
    private final Context app;
    // All deck, card and grade calls share IO, including calls from different review hosts.
    private static long nextRootWakeAt;

    record Deck(long id, String name) {
        @Override public String toString() { return name; }
    }

    static String shortName(String name) {
        if (name == null) return "";
        int separator = name.lastIndexOf("::");
        return separator < 0 ? name : name.substring(separator + 2).trim();
    }

    static String[] choiceLabels(Context context, List<String> paths) {
        Map<String, Integer> counts = new HashMap<>();
        for (String path : paths) counts.merge(shortName(path), 1, Integer::sum);
        String[] labels = new String[paths.size()];
        for (int i = 0; i < paths.size(); i++) {
            String path = paths.get(i);
            String leaf = shortName(path);
            int parent = path.lastIndexOf("::");
            labels[i] = parent >= 0 && counts.get(leaf) > 1
                    ? context.getString(R.string.deck_parent_label, leaf, path.substring(0, parent).replace("::", " › ")) : leaf;
        }
        return labels;
    }

    record NoteType(long id, String name, List<String> fields, List<String> examples) {}

    record CardKey(long note, int ord, long id, int reps) {
        Uri uri() {
            return BASE.buildUpon().appendPath("notes").appendPath(Long.toString(note))
                    .appendPath("cards").appendPath(Integer.toString(ord)).build();
        }
    }

    record Card(CardKey key, long sourceDeck, String deckName, String modelName, String templateName,
                String css, String front, String back, String[] intervals, boolean autoplay, Map<String, SpeechTags.Line> speech,
                Map<String, String> fields, long modelId, boolean cloze, List<Long> deckLineage) {}

    static final class Problem extends RuntimeException {
        final int message;
        Problem(int message) { this.message = message; }
    }

    static final class Unavailable extends RuntimeException {
        Unavailable() { this(R.string.anki_unavailable); }
        final int message;
        Unavailable(int message) { this.message = message; }
    }

    AnkiDroid(Context context) {
        app = context.getApplicationContext();
        resolver = context.getContentResolver();
        packages = context.getPackageManager();
    }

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

    // Hold one provider reference until the whole operation, including grade confirmation, finishes.
    private <T> T withProvider(boolean readOnly, Function<ContentProviderClient, T> operation) {
        for (int attempt = 0; ; attempt++) {
            boolean started = false;
            try (ContentProviderClient client = resolver.acquireUnstableContentProviderClient(BASE)) {
                if (client == null) throw new Unavailable();
                started = true;
                return operation.apply(client);
            } catch (Unavailable | SQLiteDatabaseLockedException | SQLiteTableLockedException e) {
                // Once a grade has started, only the persisted grade journal may reconcile it.
                if (attempt == 1 || (started && !readOnly)) throw connectionFailure();
                wakeProvider();
            }
        }
    }

    private Unavailable connectionFailure() {
        try {
            if ((packages.getApplicationInfo(PACKAGE, 0).flags & ApplicationInfo.FLAG_STOPPED) != 0)
                return new Unavailable(R.string.anki_stopped);
        } catch (PackageManager.NameNotFoundException ignored) { }
        return new Unavailable();
    }

    private Cursor query(ContentProviderClient client, Uri uri, String[] columns, String selection, String[] args) {
        try {
            Cursor cursor = client.query(uri, columns, selection, args, null);
            if (cursor == null) throw new Unavailable();
            return cursor;
        } catch (RemoteException e) {
            throw new Unavailable();
        }
    }

    private void wakeProvider() {
        if (!hasPermission(app)) throw new SecurityException(PERMISSION);
        android.content.pm.ProviderInfo provider = packages.resolveContentProvider(
                BASE.getAuthority(), PackageManager.MATCH_DISABLED_COMPONENTS);
        if (provider != null && packages.getComponentEnabledSetting(new ComponentName(provider.packageName, provider.name))
                == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
            throw new Problem(R.string.anki_api_off);
        }
        long now = SystemClock.elapsedRealtime();
        if (Access.root(app) && now >= nextRootWakeAt) {
            nextRootWakeAt = now + 10_000;
            try {
                if (RootMedia.wakeAnki(app.getCacheDir())) return;
            } catch (java.io.IOException ignored) { }
        }
        resolver.getType(DECKS);
    }

    List<Deck> decks() {
        return withProvider(true, this::decks);
    }

    private List<Deck> decks(ContentProviderClient client) {
        long selected = -1;
        try (Cursor c = query(client, Uri.withAppendedPath(BASE, "selected_deck"),
                new String[]{"deck_id"}, null, null)) {
            if (c.moveToFirst()) selected = c.getLong(0);
        }
        List<Deck> decks = new ArrayList<>();
        for (Map.Entry<Long, String> entry : deckNames(client, null).entrySet()) {
            Deck deck = new Deck(entry.getKey(), entry.getValue());
            if (deck.id() == selected) decks.add(0, deck);
            else decks.add(deck);
        }
        return decks;
    }

    List<NoteType> noteTypes(Deck deck, List<Deck> decks) {
        List<String> ids = new ArrayList<>();
        for (Deck entry : decks) {
            if (entry.id() == deck.id() || entry.name().startsWith(deck.name() + "::")) ids.add(Long.toString(entry.id()));
        }
        return withProvider(true, client -> {
            Map<Long, Long> firstNotes = new HashMap<>();
            // The notes endpoint takes Anki browser searches and returns null for an empty result.
            try (Cursor notes = client.query(NOTES, new String[]{"mid", "_id"}, "did:" + String.join(",", ids), null, null)) {
                if (notes != null) while (notes.moveToNext()) firstNotes.merge(notes.getLong(0), notes.getLong(1), Math::min);
            } catch (RemoteException e) {
                throw new Unavailable();
            }
            List<NoteType> types = new ArrayList<>();
            try (Cursor c = query(client, MODELS, new String[]{"_id", "name", "field_names"}, null, null)) {
                while (c.moveToNext()) {
                    long mid = c.getLong(0);
                    Long first = firstNotes.get(mid);
                    if (first == null) continue;
                    List<String> examples = new ArrayList<>();
                    try (Cursor sample = query(client, Uri.withAppendedPath(NOTES, first.toString()),
                            new String[]{"mid", "flds"}, null, null)) {
                        if (sample.moveToFirst() && sample.getLong(0) == mid) {
                            for (String value : sample.getString(1).split("\u001f", -1))
                                examples.add(OverlayFields.preview(app, value));
                        }
                    }
                    types.add(new NoteType(mid, c.getString(1), Arrays.asList(c.getString(2).split("\u001f", -1)), examples));
                }
            }
            return types;
        });
    }

    static List<Long> deckLineage(long actual, String name, Map<Long, String> names) {
        List<Long> ids = new ArrayList<>();
        if (name != null) {
            names.forEach((id, parent) -> { if (name.startsWith(parent + "::")) ids.add(id); });
            ids.sort((a, b) -> Integer.compare(names.get(b).length(), names.get(a).length()));
        }
        ids.add(0, actual);
        return ids;
    }

    private Map<Long, String> deckNames(ContentProviderClient client, Map<Long, Integer> counts) {
        Map<Long, String> names = new LinkedHashMap<>();
        String[] columns = counts == null ? new String[]{"deck_id", "deck_name"}
                : new String[]{"deck_id", "deck_name", "deck_count"};
        try (Cursor c = query(client, DECKS, columns, null, null)) {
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
            throw new Problem(R.string.anki_due_count_failed);
        }
        return names;
    }

    DeckOrder.Draw<Card> next(List<Long> chosen, List<Long> remaining, int requested, boolean random) {
        return withProvider(true, client -> next(client, chosen, remaining, requested, random));
    }

    private DeckOrder.Draw<Card> next(ContentProviderClient client, List<Long> chosen, List<Long> remaining, int requested, boolean random) {
        Map<Long, Integer> counts = new HashMap<>();
        Map<Long, String> names = deckNames(client, counts);
        if (remaining == null) {
            List<Long> order = DeckOrder.groups(chosen, names, random);
            if (order.isEmpty()) throw new Problem(R.string.anki_decks_deleted);
            // A learning-ahead card can be immediately available even with a zero due count.
            for (long id : order) {
                if (counts.getOrDefault(id, 0) > 0) continue;
                try (Cursor c = query(client, SCHEDULE, new String[]{"note_id"}, "deckID=?", new String[]{Long.toString(id)})) {
                    if (c.moveToFirst()) counts.put(id, 1);
                }
            }
            remaining = DeckOrder.allocate(order, counts, requested);
        }
        return DeckOrder.draw(remaining, counts, id -> names.containsKey(id) ? nextInDeck(client, id, names) : null);
    }

    private Card nextInDeck(ContentProviderClient client, long deckId, Map<Long, String> names) {
        long note;
        int ord;
        String[] intervals;
        try (Cursor c = query(client, SCHEDULE, new String[]{"note_id", "ord", "next_review_times"},
                "deckID=?", new String[]{Long.toString(deckId)})) {
            if (!c.moveToFirst()) return null;
            note = c.getLong(0);
            ord = c.getInt(1);
            try {
                JSONArray times = new JSONArray(c.getString(2));
                if (times.length() != 4) throw new Problem(R.string.anki_scheduler_too_old);
                intervals = new String[4];
                for (int i = 0; i < 4; i++) intervals[i] = times.optString(i);
            } catch (org.json.JSONException e) {
                throw new Problem(R.string.anki_rating_failed);
            }
        }
        return readCard(client, new CardKey(note, ord, 0, 0), deckId, names, intervals);
    }

    Card previous(CardKey key) {
        return withProvider(true, client -> previous(client, key));
    }

    private Card previous(ContentProviderClient client, CardKey key) {
        Card card = readCard(client, key, 0, deckNames(client, null), new String[0]);
        if (card.key().id() != key.id()) throw new Problem(R.string.anki_previous_changed);
        return card;
    }

    private Card readCard(ContentProviderClient client, CardKey address, long deckId, Map<Long, String> names, String[] intervals) {
        long note = address.note();
        int ord = address.ord();
        long mid;
        String values;
        try (Cursor c = query(client, Uri.withAppendedPath(NOTES, Long.toString(note)), new String[]{"mid", "flds"}, null, null)) {
            if (!c.moveToFirst()) throw new Problem(R.string.anki_note_changed);
            mid = c.getLong(0);
            values = c.getString(1);
        }
        String name, css, fields;
        boolean cloze;
        Uri model = Uri.withAppendedPath(MODELS, Long.toString(mid));
        try (Cursor c = query(client, model, new String[]{"name", "css", "field_names", "type"}, null, null)) {
            if (!c.moveToFirst()) throw new Problem(R.string.anki_note_type_failed);
            name = c.getString(0);
            css = c.getString(1);
            fields = c.getString(2);
            cloze = c.getInt(3) == 1;
        }
        String[] columns = {"_id", "reps", "question", "answer", "card_name", "deck_id"};
        try (Cursor c = query(client, address.uri(), columns, null, null)) {
            if (!c.moveToFirst()) throw new Problem(R.string.anki_card_changed);
            CardKey key = new CardKey(note, ord, c.getLong(0), c.getInt(1));
            long actualDeck = c.getLong(5);
            String deckName = names.getOrDefault(actualDeck, names.get(deckId));
            String front = c.getString(2), back = c.getString(3), template = c.getString(4);
            Map<String, SpeechTags.Line> speech = Collections.emptyMap();
            String[] keys = fields.split("\u001f", -1), data = values.split("\u001f", -1);
            Map<String, String> noteFields = new LinkedHashMap<>();
            for (int i = 0; i < Math.min(keys.length, data.length); i++) noteFields.put(keys[i], data[i]);
            if (front.contains("[anki:play:") || back.contains("[anki:play:")) {
                Map<String, String> content = new HashMap<>(noteFields);
                content.put("Deck", deckName);
                content.put("Type", name);
                content.put("Card", template);
                content.put("FrontSide", front);
                Uri formats = model.buildUpon().appendPath("templates").appendPath(Integer.toString(cloze ? 0 : ord)).build();
                try (Cursor fmt = query(client, formats, new String[]{"question_format", "answer_format"}, null, null)) {
                    if (fmt.moveToFirst()) speech = SpeechTags.resolve(fmt.getString(0), fmt.getString(1), front, back, content, ord);
                }
            }
            return new Card(key, deckId, deckName, name, template, css, front, back, intervals, autoplay(client, actualDeck), speech, noteFields, mid, cloze, deckLineage(actualDeck, deckName, names));
        }
    }

    private boolean autoplay(ContentProviderClient client, long deck) {
        try (Cursor c = query(client, Uri.withAppendedPath(DECKS, Long.toString(deck)), new String[]{"options"}, null, null)) {
            return !c.moveToFirst() || new JSONObject(c.getString(0)).optBoolean("autoplay", true);
        } catch (JSONException e) {
            return true;
        }
    }

    private CardKey current(ContentProviderClient client, CardKey key) {
        try (Cursor c = query(client, key.uri(), new String[]{"_id", "reps"}, null, null)) {
            if (!c.moveToFirst()) return null;
            return new CardKey(key.note(), key.ord(), c.getLong(0), c.getInt(1));
        }
    }

    boolean advanced(CardKey key) {
        return withProvider(true, client -> advanced(client, key));
    }

    private boolean advanced(ContentProviderClient client, CardKey key) {
        CardKey now = current(client, key);
        return now != null && now.id() == key.id() && now.reps() > key.reps();
    }

    enum GradeResult { CONFIRMED, STALE_CARD, AWAITING_CONFIRMATION }

    GradeResult grade(CardKey key, int ease, long millis) {
        return withProvider(false, client -> grade(client, key, ease, millis));
    }

    private GradeResult grade(ContentProviderClient client, CardKey key, int ease, long millis) {
        if (!key.equals(current(client, key))) return GradeResult.STALE_CARD;
        ContentValues values = new ContentValues();
        values.put("note_id", key.note());
        values.put("ord", key.ord());
        values.put("answer_ease", ease);
        values.put("time_taken", millis);
        try {
            client.update(SCHEDULE, values, null, null);
        } catch (RemoteException e) {
            // The write may already have reached AnkiDroid. The grade journal reconciles it on reconnect.
            throw new Unavailable();
        }
        // The provider can return an updated row even when its scheduler rejects the answer.
        return advanced(client, key) ? GradeResult.CONFIRMED : GradeResult.AWAITING_CONFIRMATION;
    }

    static int explanation(RuntimeException error) {
        if (error instanceof Problem problem) return problem.message;
        if (error instanceof Unavailable unavailable) return unavailable.message;
        if (error instanceof SecurityException) return R.string.anki_database_permission;
        if (error instanceof UnsupportedOperationException) return R.string.anki_update_required;
        return R.string.anki_card_failed;
    }
}
