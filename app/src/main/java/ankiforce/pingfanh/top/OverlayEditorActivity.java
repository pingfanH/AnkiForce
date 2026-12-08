package ankiforce.pingfanh.top;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.widget.TextView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class OverlayEditorActivity extends Activity {
    private AnkiDroid anki;
    private OverlayFields config;
    private Plan plan;
    private Button deckButton, modelButton, frontButton, backButton, voiceButton, retry;
    private TextView status;
    private CheckBox frontVoice, backVoice, frontAutoplay, backAutoplay;
    private final Set<Long> planned = new HashSet<>();
    private final Map<Long, String> deckNames = new HashMap<>();
    private List<Long> lineage = Collections.emptyList();
    private List<AnkiDroid.Deck> decks = Collections.emptyList();
    private List<AnkiDroid.NoteType> types = Collections.emptyList();
    private AnkiDroid.Deck deck;
    private AnkiDroid.NoteType model;
    private int request;
    private long initialDeck, initialModel;
    private int editingSide = -1;
    private Set<String> draft;
    private boolean waitingForGrant, askedPermission;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.overlay_editor);
        ((MaterialToolbar) findViewById(R.id.toolbar)).setNavigationOnClickListener(v -> finish());
        anki = new AnkiDroid(this);
        config = new OverlayFields(this);
        deckButton = findViewById(R.id.editor_deck);
        modelButton = findViewById(R.id.editor_model);
        frontButton = findViewById(R.id.editor_front);
        backButton = findViewById(R.id.editor_back);
        voiceButton = findViewById(R.id.editor_voice);
        plan = new Plan(this);
        voiceButton.setOnClickListener(v -> editVoice());
        status = findViewById(R.id.editor_status);
        retry = findViewById(R.id.editor_retry);
        long[] ids = getIntent().getLongArrayExtra("planned_decks");
        if (ids == null) planned.addAll(plan.deckIds()); else for (long id : ids) planned.add(id);
        initialDeck = saved == null ? (ids != null && ids.length > 0 ? ids[0] : -1) : saved.getLong("deck");
        frontVoice = findViewById(R.id.editor_front_voice);
        backVoice = findViewById(R.id.editor_back_voice);
        frontAutoplay = findViewById(R.id.editor_front_autoplay);
        backAutoplay = findViewById(R.id.editor_back_autoplay);
        bindVoiceControls(false, frontVoice, frontAutoplay);
        bindVoiceControls(true, backVoice, backAutoplay);
        if (saved != null) {
            initialModel = saved.getLong("model");
            editingSide = saved.getInt("side", -1);
            ArrayList<String> restored = saved.getStringArrayList("draft");
            if (restored != null) draft = new HashSet<>(restored);
            askedPermission = saved.getBoolean("asked");
        }
        deckButton.setOnClickListener(v -> chooseDeck());
        modelButton.setOnClickListener(v -> chooseModel());
        frontButton.setOnClickListener(v -> editFields(false));
        backButton.setOnClickListener(v -> editFields(true));
        loadDecks();
    }

    private void loadDecks() {
        if (!AnkiDroid.hasPermission(this)) {
            waitingForGrant = true;
            message(getString(R.string.deck_authorize), () -> {
                if (askedPermission && !shouldShowRequestPermissionRationale(AnkiDroid.PERMISSION)) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                } else {
                    askedPermission = true;
                    requestPermissions(new String[]{AnkiDroid.PERMISSION}, 1);
                }
            });
            return;
        }
        waitingForGrant = false;
        int ticket = ++request;
        message(getString(R.string.deck_loading), null);
        AnkiDroid.IO.execute(() -> {
            try {
                List<AnkiDroid.Deck> loaded = anki.decks();
                runOnUiThread(() -> {
                    if (stale(ticket)) return;
                    decks = new ArrayList<>(loaded);
                    decks.sort(java.util.Comparator.comparing(d -> !planned.contains(d.id())));
                    deckNames.clear();
                    for (AnkiDroid.Deck item : decks) deckNames.put(item.id(), item.name());
                    if (decks.isEmpty()) { message(getString(R.string.no_decks), this::loadDecks); return; }
                    deck = decks.stream().filter(d -> d.id() == initialDeck).findFirst().orElse(decks.get(0));
                    loadModels();
                });
            } catch (RuntimeException e) { failed(ticket, e, this::loadDecks); }
        });
    }

    private void bindVoiceControls(boolean answer, CheckBox voice, CheckBox autoplay) {
        voice.setOnClickListener(v -> {
            config.setShowVoice(lineage, model.id(), answer, voice.isChecked());
            autoplay.setEnabled(voice.isChecked());
        });
        autoplay.setOnClickListener(v -> config.setAutoplay(deck.id(), model.id(), answer, autoplay.isChecked()));
    }

    private void refreshVoiceControls(boolean answer, CheckBox voice, CheckBox autoplay) {
        voice.setVisibility(model == null ? View.GONE : View.VISIBLE);
        autoplay.setVisibility(voice.getVisibility());
        if (model == null) return;
        voice.setChecked(config.showVoice(lineage, model.id(), answer));
        autoplay.setEnabled(voice.isChecked());
        autoplay.setChecked(config.autoplay(lineage, model.id(), answer, plan.readLightAloud()));
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingForGrant && AnkiDroid.hasPermission(this)) loadDecks();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] result) {
        super.onRequestPermissionsResult(code, permissions, result);
        if (code == 1 && waitingForGrant) loadDecks();
    }

    private void loadModels() {
        int ticket = ++request;
        AnkiDroid.Deck selected = deck;
        lineage = AnkiDroid.deckLineage(deck.id(), deck.name(), deckNames);
        List<AnkiDroid.Deck> available = decks;
        types = Collections.emptyList();
        model = null;
        message(getString(R.string.loading_note_types), null);
        AnkiDroid.IO.execute(() -> {
            try {
                List<AnkiDroid.NoteType> loaded = anki.noteTypes(selected, available);
                runOnUiThread(() -> {
                    if (stale(ticket)) return;
                    types = loaded;
                    if (loaded.isEmpty()) { message(getString(R.string.overlay_no_cards), this::loadModels); return; }
                    model = types.stream().filter(m -> m.id() == initialModel).findFirst().orElse(types.get(0));
                    message("", null);
                    if (editingSide >= 0 && model.id() == initialModel && deck.id() == initialDeck) {
                        if (editingSide == 2) editVoice(); else editFields(editingSide == 1);
                    }
                    else clearDraft();
                });
            } catch (RuntimeException e) { failed(ticket, e, this::loadModels); }
        });
    }

    private boolean stale(int ticket) { return isFinishing() || isDestroyed() || request != ticket; }

    private void failed(int ticket, RuntimeException e, Runnable action) {
        runOnUiThread(() -> { if (!stale(ticket)) message(getString(AnkiDroid.explanation(e)), action); });
    }

    private void message(String text, Runnable action) {
        status.setText(text);
        status.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        retry.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) {
            retry.setText(waitingForGrant ? getString(R.string.tap_to_grant) : getString(R.string.retry));
            retry.setOnClickListener(v -> action.run());
        }
        deckButton.setVisibility(deck == null ? View.GONE : View.VISIBLE);
        modelButton.setVisibility(model == null ? View.GONE : View.VISIBLE);
        frontButton.setVisibility(model == null ? View.GONE : View.VISIBLE);
        voiceButton.setVisibility(model == null ? View.GONE : View.VISIBLE);
        backButton.setVisibility(model == null ? View.GONE : View.VISIBLE);
        refreshVoiceControls(false, frontVoice, frontAutoplay);
        refreshVoiceControls(true, backVoice, backAutoplay);
        if (deck != null) label(deckButton, R.string.overlay_deck, deckLabel(deck, AnkiDroid.shortName(deck.name())));
        if (model != null) {
            label(modelButton, R.string.overlay_model, AnkiDroid.shortName(model.name()));
            label(frontButton, R.string.overlay_front, summary(false));
            String voice = config.voiceName(deck.id(), model.id());
            label(voiceButton, R.string.overlay_voice, voice == null ? getString(R.string.overlay_auto) : voice);
            label(backButton, R.string.overlay_back, summary(true));
        }
    }

    private void label(Button button, int title, CharSequence value) {
        button.setText(OptionText.describe(this, getText(title), value));
    }

    private String summary(boolean answer) {
        Set<String> fields = config.selected(deck.id(), model.id(), answer);
        if (fields.isEmpty()) return getString(R.string.overlay_auto);
        List<String> names = model.fields().stream().filter(fields::contains).collect(Collectors.toList());
        for (String name : fields) if (!model.fields().contains(name)) names.add(getString(R.string.field_removed, name));
        return String.join("、", names);
    }

    private CharSequence deckLabel(AnkiDroid.Deck deck, String name) {
        if (!planned.contains(deck.id())) return name;
        SpannableString label = new SpannableString(getString(R.string.deck_in_plan, name));
        label.setSpan(new ForegroundColorSpan(getColor(R.color.home_accent)), 0, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 0, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }

    private void chooseDeck() {
        String[] names = AnkiDroid.choiceLabels(this, decks.stream().map(AnkiDroid.Deck::name).collect(Collectors.toList()));
        CharSequence[] labels = new CharSequence[names.length];
        for (int i = 0; i < labels.length; i++) labels[i] = deckLabel(decks.get(i), names[i]);
        var picker = new MaterialAlertDialogBuilder(this).setTitle(R.string.overlay_deck)
                .setSingleChoiceItems(labels, -1, (dialog, i) -> {
                    dialog.dismiss();
                    deck = decks.get(i);
                    initialModel = -1;
                    loadModels();
                }).setNegativeButton(android.R.string.cancel, null).show();
        // Passing a checked index to the builder would also scroll the list to that row.
        picker.getListView().setItemChecked(decks.indexOf(deck), true);
    }

    private void chooseModel() {
        String[] labels = AnkiDroid.choiceLabels(this, types.stream().map(AnkiDroid.NoteType::name).collect(Collectors.toList()));
        new MaterialAlertDialogBuilder(this).setTitle(R.string.overlay_model)
                .setSingleChoiceItems(labels, types.indexOf(model), (dialog, i) -> {
                    dialog.dismiss();
                    model = types.get(i);
                    message("", null);
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void clearDraft() { editingSide = -1; draft = null; }

    private CharSequence[] fieldLabels() {
        CharSequence[] labels = new CharSequence[model.fields().size()];
        for (int i = 0; i < labels.length; i++) {
            String example = i < model.examples().size() ? model.examples().get(i) : getString(R.string.no_example);
            labels[i] = OptionText.describe(this, model.fields().get(i), example);
        }
        return labels;
    }

    private void editVoice() {
        editingSide = 2;
        String selected = config.voiceName(deck.id(), model.id());
        new MaterialAlertDialogBuilder(this).setTitle(R.string.overlay_voice)
                .setSingleChoiceItems(fieldLabels(), model.fields().indexOf(selected), (dialog, i) -> {
                    config.saveVoice(deck.id(), model.id(), model.fields().get(i));
                    dialog.dismiss();
                    message("", null);
                }).setNeutralButton(R.string.overlay_auto, (dialog, i) -> {
                    config.saveVoice(deck.id(), model.id(), null);
                    message("", null);
                }).setNegativeButton(android.R.string.cancel, null).setOnDismissListener(d -> clearDraft()).show();
    }

    private void editFields(boolean answer) {
        String[] labels = model.fields().toArray(new String[0]);
        editingSide = answer ? 1 : 0;
        if (draft == null) draft = new HashSet<>(config.selected(deck.id(), model.id(), answer));
        draft.retainAll(model.fields());
        boolean[] checked = new boolean[labels.length];
        for (int i = 0; i < labels.length; i++) checked[i] = draft.contains(labels[i]);
        new MaterialAlertDialogBuilder(this).setTitle(answer ? R.string.overlay_back : R.string.overlay_front)
                .setMultiChoiceItems(fieldLabels(), checked, (dialog, i, on) -> {
                    if (on) draft.add(labels[i]); else draft.remove(labels[i]);
                }).setPositiveButton(android.R.string.ok, (dialog, i) -> save(answer, draft))
                .setNeutralButton(R.string.overlay_auto, (dialog, i) -> save(answer, Collections.emptySet()))
                .setNegativeButton(android.R.string.cancel, null).setOnDismissListener(d -> clearDraft()).show();
    }

    private void save(boolean answer, Set<String> names) {
        config.save(deck.id(), model.id(), answer, names);
        message("", null);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("deck", deck == null ? initialDeck : deck.id());
        out.putLong("model", model == null ? initialModel : model.id());
        out.putInt("side", editingSide);
        out.putBoolean("asked", askedPermission);
        if (draft != null) out.putStringArrayList("draft", new ArrayList<>(draft));
    }
}
