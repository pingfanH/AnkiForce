package ankiforce.pingfanh.top;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.animation.Animation;
import android.view.animation.TranslateAnimation;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import java.util.Collections;
import java.util.Locale;
import java.util.function.IntConsumer;

final class LightReviewPopup extends ReviewWindow {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final long started = SystemClock.elapsedRealtime();
    private final Runnable later;
    private final Runnable autoCollapse;
    private final Plan plan;
    private final AnkiDroid.Card card;
    private final CardPlayback playback;
    private final OverlayFields fields;
    private VocabularyText vocabulary;
    private final LightOverlayPosition position;
    private final TextView text;
    private final LinearLayout ratings;
    private boolean mediaOnly, showVoice;
    private boolean answer, saving;

    LightReviewPopup(Context context, int type, Plan plan, AnkiDroid.Card card, MediaFiles media,
                     IntConsumer grade, Runnable later, Runnable openDeck) {
        super(context, R.style.LightOverlayTheme, type, R.layout.light_review);
        this.card = card;
        this.later = later;
        this.plan = plan;
        autoCollapse = () -> { if (!plan.manualLight()) later.run(); };
        Window window = getWindow();
        window.setTitle(context.getString(R.string.light_review));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        position = new LightOverlayPosition(window, findViewById(R.id.light_scroll), this::alignHandle);
        alignHandle();
        findViewById(R.id.light_strip).setBackgroundResource(R.drawable.light_strip);
        fields = new OverlayFields(context);
        text = findViewById(R.id.light_text);
        playback = new CardPlayback(context, media, (message, missing) ->
                Toast.makeText(getContext(), message, Toast.LENGTH_LONG).show());
        ratings = findViewById(R.id.ratings);
        for (int i = 0; i < RATINGS.length; i++) {
            int ease = i + 1;
            View choice = getLayoutInflater().inflate(R.layout.light_rating, ratings, false);
            String label = context.getString(RATINGS[i]);
            ((TextView) choice.findViewById(R.id.rating_label)).setText(label);
            String interval = ReviewInterval.label(context, card.intervals()[i]);
            ((TextView) choice.findViewById(R.id.light_interval)).setText(interval);
            choice.setContentDescription(context.getString(R.string.light_grade_interval, label, interval));
            choice.setOnClickListener(v -> { if (answer && !saving) grade.accept(ease); });
            ratings.addView(choice);
        }
        findViewById(R.id.light_strip).setOnClickListener(v -> collapse());
        text.setOnClickListener(v -> {
            if (saving) return;
            main.removeCallbacks(autoCollapse);
            if (mediaOnly && answer) openDeck.run();
            else if (answer) collapse();
            else {
                answer = true;
                render();
                autoplay();
                resetTimeout();
            }
        });
        findViewById(R.id.light_replay).setOnClickListener(v -> {
            resetTimeout();
            if (!saving && canPlay()) playback.play(0, true);
        });
        text.setOnLongClickListener(v -> {
            resetTimeout();
            if (saving) return false;
            if (canPlay()) playback.play(0, true);
            else if (mediaOnly && !answer) openDeck.run();
            return true;
        });
        text.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                int click = !answer ? R.string.light_answer : mediaOnly ? R.string.light_original : R.string.light_collapse;
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, context.getText(click)));
                if (view.isLongClickable()) {
                    int action = canPlay() ? R.string.read_aloud : R.string.light_original;
                    info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                            AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getText(action)));
                }
            }
        });
        findViewById(R.id.snooze).setOnClickListener(v -> collapse());
    }

    private void alignHandle() {
        findViewById(R.id.light_strip).setLayoutDirection(position.isLeft()
                ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
    }

    private void collapse() {
        if (saving) return;
        main.removeCallbacks(autoCollapse);
        playback.stop();
        later.run();
    }

    @Override void showQuestion() {
        render();
        View strip = findViewById(R.id.light_strip);
        float edge = position.isLeft() ? -1f : 1f;
        TranslateAnimation slide = new TranslateAnimation(Animation.RELATIVE_TO_SELF, edge,
                Animation.RELATIVE_TO_SELF, 0, Animation.ABSOLUTE, 0, Animation.ABSOLUTE, 0);
        slide.setDuration(180);
        // Animate the surface together with the content so the gray background slides in too.
        strip.startAnimation(slide);
        autoplay();
        resetTimeout();
    }

    private boolean canPlay() { return showVoice && playback.size() > 0; }

    private void autoplay() {
        if (canPlay() && fields.autoplay(card.deckLineage(), card.modelId(), answer, plan.readLightAloud())) {
            playback.play(0, true);
        }
    }

    private void resetTimeout() {
        main.removeCallbacks(autoCollapse);
        if (plan.manualLight() || saving || !isShowing()) return;
        int timeout = plan.lightSeconds() * 1000;
        AccessibilityManager manager = getContext().getSystemService(AccessibilityManager.class);
        if (Build.VERSION.SDK_INT >= 29) timeout = manager.getRecommendedTimeoutMillis(timeout,
                AccessibilityManager.FLAG_CONTENT_TEXT | AccessibilityManager.FLAG_CONTENT_CONTROLS);
        main.postDelayed(autoCollapse, timeout);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) main.removeCallbacks(autoCollapse);
        boolean handled = position.dispatch(event, super::dispatchTouchEvent);
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) resetTimeout();
        return handled;
    }

    private void render() {
        String html = answer ? card.back() : card.front();
        String custom = fields.face(card, answer);
        showVoice = fields.showVoice(card.deckLineage(), card.modelId(), answer);
        String voice = fields.voice(card, answer);
        playback.prepare(card, voice != null ? voice : custom != null ? custom : html, false);
        String visible;
        if (custom != null) {
            visible = VocabularyText.text(custom);
        } else {
            if (vocabulary == null) vocabulary = new VocabularyText(card);
            visible = answer ? vocabulary.back : vocabulary.front;
            if (visible.isEmpty() && voice == null) visible = VocabularyText.text(playback.speechHtml());
        }
        visible = OverlayFields.shortLabels(visible, card);
        mediaOnly = visible.isEmpty();
        if (playback.size() == 0) {
            boolean hasReading = voice == null && custom == null && !vocabulary.pronunciation.isEmpty();
            String spoken = voice != null ? VocabularyText.text(voice) : hasReading ? vocabulary.pronunciation : visible;
            if (!spoken.isEmpty()) playback.useSpeech(new SpeechTags.Line(TextUtils.htmlEncode(spoken),
                    hasReading ? "ja" : readingLanguage(spoken), Collections.emptyList(), 1f));
        }
        if (mediaOnly) text.setText(custom != null && playback.size() == 0 ? R.string.overlay_fields_empty
                : answer ? R.string.light_original : R.string.light_answer);
        else text.setText(visible);
        findViewById(R.id.light_replay).setVisibility(canPlay() ? View.VISIBLE : View.GONE);
        text.setLongClickable(canPlay() || (mediaOnly && !answer));
        ((HorizontalScrollView) findViewById(R.id.light_scroll)).scrollTo(0, 0);
        ratings.setVisibility(answer ? View.VISIBLE : View.GONE);
        var metrics = getContext().getResources().getDisplayMetrics();
        View strip = findViewById(R.id.light_strip);
        int unbounded = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        strip.measure(unbounded, unbounded);
        int minimum = Math.round((answer ? 284 : canPlay() ? 112 : 80) * metrics.density);
        int maximum = Math.round((answer ? 328 : 252) * metrics.density);
        int width = Math.min(maximum, Math.max(strip.getMeasuredWidth(), minimum));
        width = Math.min(metrics.widthPixels, width);
        strip.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), unbounded);
        position.resize(width, strip.getMeasuredHeight());
    }

    private static String readingLanguage(String text) {
        if (text.matches("(?s).*[ぁ-ヿ].*")) return "ja";
        if (text.matches("(?s).*[가-힣].*")) return "ko";
        if (text.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) return "zh";
        Locale locale = Locale.getDefault();
        boolean eastAsianLocale = switch (locale.getLanguage()) {
            case "zh", "ja", "ko" -> true;
            default -> false;
        };
        if (eastAsianLocale && text.matches("(?s).*[A-Za-z].*")) return "en";
        return locale.toLanguageTag();
    }

    @Override long answerMillis() { return SystemClock.elapsedRealtime() - started; }
    @Override void interruptAudio() { playback.stop(); }
    @Override void mediaChanged() { render(); }
    @Override void releaseCard() {
        main.removeCallbacks(autoCollapse);
        playback.close();
    }
    @Override void saving() {
        saving = true;
        main.removeCallbacks(autoCollapse);
        playback.stop();
        findViewById(R.id.snooze).setEnabled(false);
        text.setEnabled(false);
        findViewById(R.id.light_replay).setEnabled(false);
        for (int i = 0; i < ratings.getChildCount(); i++) ratings.getChildAt(i).setEnabled(false);
    }
}
