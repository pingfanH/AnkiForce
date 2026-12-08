package ankiforce.pingfanh.top;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Looper;
import android.os.PowerManager;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.speech.tts.TextToSpeech;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;
import org.robolectric.shadows.ShadowSettings;
import org.robolectric.shadows.ShadowTextToSpeech;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "zh-rCN")
public class ReviewInterruptionTest {
    private Application app;
    private Plan plan;
    private ReviewService service;
    private final Cards cards = new Cards();

    @Before public void startRound() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(AnkiDroid.PERMISSION);
        shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(false);
        shadowOf(app.getSystemService(PowerManager.class)).setIsInteractive(true);
        ShadowContentResolver.registerProviderInternal("com.ichi2.anki.flashcards", cards);
        plan = new Plan(app);
        plan.startForce(List.of(1L), false, 30, 2);
        // One confirmed answer and one remaining card in this round.
        plan.prefs.edit().putInt("done", 1).apply();
        plan.saveQueue(List.of(1L));
        plan.now();
    }

    @After public void releaseHost() {
        cards.finishGrade.countDown();
        if (service != null) service.onUnbind(new Intent());
        Access.moduleInThisProcess = false;
    }

    private void settle() throws Exception {
        shadowOf(Looper.getMainLooper()).idle();
        AnkiDroid.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private ReviewPopup openOverlay() throws Exception {
        service = Robolectric.buildService(ReviewService.class).create().get();
        service.onServiceConnected();
        settle();
        ReviewPopup popup = (ReviewPopup) ShadowDialog.getLatestDialog();
        assertTrue(popup.isShowing());
        popup.onWindowFocusChanged(true);
        return popup;
    }

    private void assertRetry() {
        long delay = plan.due() - System.currentTimeMillis();
        assertTrue("expected a five-minute retry, got " + delay, delay > 299_000 && delay <= 300_000);
        assertTrue(plan.enabled());
        assertEquals(1, plan.done());
        assertEquals(List.of(1L), plan.remaining());
        assertEquals(0, cards.grades);
    }

    private void startLightPlan() {
        plan.startLight(List.of(1L), false, 20, 2, 20);
        plan.saveQueue(List.of(1L, 1L));
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
    }

    private LightReviewPopup lightOverlay() throws Exception {
        startLightPlan();
        service = Robolectric.buildService(ReviewService.class).create().get();
        service.onServiceConnected();
        settle();
        return (LightReviewPopup) ShadowDialog.getLatestDialog();
    }

    private Dialog currentEntry() {
        Dialog entry = ShadowDialog.getLatestDialog();
        assertTrue(entry.isShowing());
        assertNotNull(entry.findViewById(R.id.light_entry));
        return entry;
    }

    private void touch(Dialog dialog, int action, float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
        try { dialog.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private void drag(Dialog dialog, int dx, int dy) {
        touch(dialog, MotionEvent.ACTION_DOWN, 16, 16);
        touch(dialog, MotionEvent.ACTION_MOVE, 16 + dx, 16 + dy);
        touch(dialog, MotionEvent.ACTION_UP, 16 + dx, 16 + dy);
    }

    @Test public void handleAndStripShareDockAndDraggingNeverRevealsOrGrades() throws Exception {
        plan.startLight(List.of(1L), false, 1800, 1, 20);
        service = Robolectric.buildService(ReviewService.class).create().get();
        service.onServiceConnected();
        settle();
        Dialog entry = currentEntry();
        int originalY = entry.getWindow().getAttributes().y;
        drag(entry, -2000, -38);
        settle();
        assertSame(entry, currentEntry());
        WindowManager.LayoutParams idle = entry.getWindow().getAttributes();
        assertEquals(Gravity.TOP | Gravity.LEFT, idle.gravity);
        assertTrue(idle.y < originalY);
        float center = idle.y + idle.height / 2f;
        entry.findViewById(R.id.light_entry).performClick();
        settle();
        LightReviewPopup card = (LightReviewPopup) ShadowDialog.getLatestDialog();
        WindowManager.LayoutParams shown = card.getWindow().getAttributes();
        assertEquals(Gravity.TOP | Gravity.LEFT, shown.gravity);
        assertEquals(center, shown.y + shown.height / 2f, 1f);

        drag(card, 2000, 55);
        assertEquals(Gravity.TOP | Gravity.RIGHT, shown.gravity);
        assertEquals(View.GONE, card.findViewById(R.id.ratings).getVisibility());
        card.findViewById(R.id.light_text).performClick();
        drag(card, -2000, -2000);
        assertEquals(0, shown.y);
        assertEquals(Gravity.TOP | Gravity.LEFT, shown.gravity);
        assertEquals(View.VISIBLE, card.findViewById(R.id.ratings).getVisibility());
        assertEquals(0, cards.grades);
        card.findViewById(R.id.snooze).performClick();
        settle();
        assertEquals(Gravity.TOP | Gravity.LEFT, currentEntry().getWindow().getAttributes().gravity);
    }

    @Test public void horizontalSwipeOnLongAnswerScrollsTextAndKeepsDock() throws Exception {
        cards.back = "a long definition with more than one meaning ".repeat(10);
        LightReviewPopup card = lightOverlay();
        card.findViewById(R.id.light_text).performClick();
        settle();
        View scroll = card.findViewById(R.id.light_scroll);
        assertTrue(scroll.canScrollHorizontally(1));
        int[] xy = new int[2];
        scroll.getLocationInWindow(xy);
        int x = xy[0] + scroll.getWidth() * 3 / 4, y = xy[1] + scroll.getHeight() / 2;
        touch(card, MotionEvent.ACTION_DOWN, x, y);
        touch(card, MotionEvent.ACTION_MOVE, x - 40, y);
        touch(card, MotionEvent.ACTION_MOVE, x - 90, y);
        touch(card, MotionEvent.ACTION_UP, x - 90, y);
        assertTrue(scroll.getScrollX() > 0);
        assertEquals(Gravity.TOP | Gravity.RIGHT, card.getWindow().getAttributes().gravity);
        assertTrue(card.isShowing());
        assertEquals(0, cards.grades);
    }

    @Test public void tappingPersistentEntryStartsUntimedContinuousReview() throws Exception {
        plan.startLight(List.of(1L), false, 1800, 1, 20);
        service = Robolectric.buildService(ReviewService.class).create().get();
        service.onServiceConnected();
        settle();
        Dialog entry = currentEntry();
        assertTrue(plan.due() > System.currentTimeMillis() + 29 * Plan.MINUTE);
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, entry.getWindow().getAttributes().type);
        entry.findViewById(R.id.light_entry).performClick();
        settle();
        assertFalse(entry.isShowing());
        LightReviewPopup first = (LightReviewPopup) ShadowDialog.getLatestDialog();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2));
        assertTrue(first.isShowing());
        assertTrue(new Plan(app).manualLight());
        assertEquals(0, cards.grades);
        first.findViewById(R.id.light_text).performClick();
        cards.finishGrade.countDown();
        ((LinearLayout) first.findViewById(R.id.ratings)).getChildAt(2).performClick();
        settle();
        settle();
        LightReviewPopup second = (LightReviewPopup) ShadowDialog.getLatestDialog();
        assertNotSame(first, second);
        assertTrue(second.isShowing());
        assertEquals(1, cards.grades);
        second.findViewById(R.id.snooze).performClick();
        settle();
        Dialog idle = currentEntry();
        assertFalse(plan.manualLight());
        assertTrue(plan.due() > System.currentTimeMillis() + 29 * Plan.MINUTE);
        plan.pause();
        settle();
        assertFalse(idle.isShowing());
    }

    @Test public void idleOverlayRestoresAfterUnlockAndOnServiceReconnect() throws Exception {
        plan.startLight(List.of(1L), false, 600, 1, 20);
        ShadowSettings.setCanDrawOverlays(true);
        var host = Robolectric.buildService(EnhancedReviewService.class).create();
        try {
            host.get().onStartCommand(new Intent(), 0, 1);
            settle();
            Dialog entry = currentEntry();
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, entry.getWindow().getAttributes().type);
            assertEquals(0, entry.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(true);
            app.sendBroadcast(new Intent(Intent.ACTION_SCREEN_OFF));
            settle();
            assertFalse(entry.isShowing());
            shadowOf(app.getSystemService(KeyguardManager.class)).setKeyguardLocked(false);
            app.sendBroadcast(new Intent(Intent.ACTION_USER_PRESENT));
            settle();
            entry = currentEntry();
            host.destroy();
            assertFalse(entry.isShowing());
            host = Robolectric.buildService(EnhancedReviewService.class).create();
            host.get().onStartCommand(new Intent(), 0, 1);
            settle();
            assertNotSame(entry, currentEntry());
            assertNull(shadowOf(app).getNextStartedActivity());
        } finally { host.destroy(); }
    }

    @Test public void untouchedLightOverlayDefersWithoutGradingThenReturnsWhenDue() throws Exception {
        LightReviewPopup first = lightOverlay();
        int flags = first.getWindow().getAttributes().flags;
        assertEquals(0, flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        assertTrue((flags & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0);
        assertTrue((flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16));
        assertTrue(first.isShowing());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertFalse(first.isShowing());
        currentEntry();
        assertEquals(0, cards.grades);
        assertEquals(List.of(1L, 1L), plan.remaining());
        long delay = plan.due() - System.currentTimeMillis();
        assertTrue(delay > 19_000 && delay <= 20_000);
        // Android's simulated looper and the JVM wall clock advance independently.
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
        settle();
        LightReviewPopup next = (LightReviewPopup) ShadowDialog.getLatestDialog();
        assertNotSame(first, next);
        assertTrue(next.isShowing());
        next.findViewById(R.id.snooze).performClick();
        settle();
        assertFalse(next.isShowing());
        assertEquals(0, plan.done());
        assertNull(plan.pending());
        assertTrue(plan.due() - System.currentTimeMillis() > 19_000 && plan.due() - System.currentTimeMillis() <= 20_000);
    }

    @Test public void lightOverlayReadsPlainTextAndGradesOnlyAfterReveal() throws Exception {
        cards.front = "<style>.card{color:red}</style><script>broken()</script><b>front &amp; back</b>";
        LightReviewPopup popup = lightOverlay();
        TextView face = popup.findViewById(R.id.light_text);
        assertEquals("front & back", face.getText().toString());
        LinearLayout ratings = popup.findViewById(R.id.ratings);
        assertEquals(View.GONE, ratings.getVisibility());
        ratings.getChildAt(2).performClick();
        assertNull(plan.pending());
        ShadowTextToSpeech.addLanguageAvailability(java.util.Locale.ENGLISH);
        face.performLongClick();
        var engine = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance());
        engine.getOnInitListener().onInit(TextToSpeech.SUCCESS);
        settle();
        assertEquals("front & back", engine.getLastSpokenText());
        popup.findViewById(R.id.light_text).performClick();
        assertEquals("back", face.getText().toString());
        assertEquals(View.VISIBLE, ratings.getVisibility());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertTrue(popup.isShowing());
        ratings.getChildAt(2).performClick();
        ratings.getChildAt(0).performClick();
        cards.finishGrade.countDown();
        settle();
        assertEquals(1, cards.grades);
        assertEquals(1, plan.done());
        assertEquals(List.of(1L), plan.remaining());
        assertNull(plan.pending());
        assertFalse(popup.isShowing());
        assertTrue(plan.due() <= System.currentTimeMillis());
    }

    @Test public void stripShowsOnlyTheWordAndThenOriginalReadingAndTranslation() throws Exception {
        cards.deck = "语言::日语::基础词汇";
        cards.front = "彼";
        cards.back = "彼<hr id='answer'>kare<br>【代 名】<div>他 男朋友</div>";
        LightReviewPopup popup = lightOverlay();
        assertNull(popup.findViewById(R.id.round));
        assertNull(popup.findViewById(R.id.reveal));
        assertEquals("彼", ((TextView) popup.findViewById(R.id.light_text)).getText().toString());
        assertEquals(android.view.Gravity.RIGHT | android.view.Gravity.TOP, popup.getWindow().getAttributes().gravity);
        assertEquals(View.GONE, popup.findViewById(R.id.ratings).getVisibility());
        int frontWidth = popup.getWindow().getAttributes().width;
        View strip = popup.findViewById(R.id.light_strip);
        strip.measure(View.MeasureSpec.makeMeasureSpec(frontWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        float density = strip.getResources().getDisplayMetrics().density;
        assertTrue("strip=" + strip.getMeasuredHeight() / density + "dp, text="
                        + popup.findViewById(R.id.light_text).getMeasuredHeight() / density + "dp, handle="
                        + popup.findViewById(R.id.snooze).getMeasuredHeight() / density + "dp",
                strip.getMeasuredHeight() <= Math.round(40 * density));
        popup.findViewById(R.id.light_text).performClick();
        assertEquals("kare　他 男朋友", ((TextView) popup.findViewById(R.id.light_text)).getText().toString());
        assertTrue(popup.getWindow().getAttributes().width >= frontWidth);
        LinearLayout grades = popup.findViewById(R.id.ratings);
        assertEquals(4, grades.getChildCount());
        String[] intervals = {"1 分钟", "5 分钟", "1 天", "4 天"};
        for (int i = 0; i < intervals.length; i++) {
            TextView label = grades.getChildAt(i).findViewById(R.id.light_interval);
            assertEquals(intervals[i], label.getText().toString());
        }
        popup.findViewById(R.id.light_text).performClick();
        settle();
        assertFalse(popup.isShowing());
        currentEntry();
        assertEquals(0, cards.grades);
        assertEquals(List.of(1L, 1L), plan.remaining());
    }

    @Test public void editorSavesCustomFieldsForBothFacesAndPopupUsesOnlyTheirValues() throws Exception {
        cards.deck = "语言::日语::基础词汇";
        cards.fieldNames = "表题\u001f发音 A\u001f译文 B\u001f场景";
        cards.fieldValues = "あれ\u001fare\u001f那个；那时\u001f那是什么？";
        cards.front = "额外内容";
        cards.back = "整段模板和例句";
        var controller = Robolectric.buildActivity(OverlayEditorActivity.class).setup();
        try {
            settle();
            settle();
            var editor = controller.get();
            assertEquals("牌组\n基础词汇 · 计划内", ((TextView) editor.findViewById(R.id.editor_deck)).getText().toString());
            editor.findViewById(R.id.editor_front).performClick();
            chooseFields(0);
            editor.findViewById(R.id.editor_back).performClick();
            chooseFields(1, 2);
        } finally { controller.pause().stop().destroy(); }
        LightReviewPopup popup = lightOverlay();
        TextView face = popup.findViewById(R.id.light_text);
        assertEquals("あれ", face.getText().toString());
        face.performClick();
        assertEquals("are　那个；那时", face.getText().toString());
        assertEquals(View.VISIBLE, popup.findViewById(R.id.ratings).getVisibility());
    }

    @Test public void editorPinsAllPlannedDecksAndSavesFaceVisibility() throws Exception {
        cards.extraDecks = true;
        Intent intent = new Intent(app, OverlayEditorActivity.class).putExtra("planned_decks", new long[]{1, 3});
        var controller = Robolectric.buildActivity(OverlayEditorActivity.class, intent).setup();
        try {
            settle();
            settle();
            var editor = controller.get();
            editor.findViewById(R.id.editor_deck).performClick();
            var dialog = (androidx.appcompat.app.AlertDialog) ShadowDialog.getLatestDialog();
            var choices = dialog.getListView().getAdapter();
            assertEquals(3, choices.getCount());
            for (int i = 0; i < 2; i++) {
                var label = (android.text.Spanned) choices.getItem(i);
                assertTrue(label.toString().endsWith("计划内"));
                assertEquals(1, label.getSpans(0, label.length(), android.text.style.ForegroundColorSpan.class).length);
            }
            assertEquals("其他", choices.getItem(2).toString());
            dialog.dismiss();
            editor.findViewById(R.id.editor_front_voice).performClick();
            assertTrue(((android.widget.CheckBox) editor.findViewById(R.id.editor_back_voice)).isChecked());
        } finally { controller.pause().stop().destroy(); }
        cards.front = "word [sound:front.mp3]";
        cards.back = "answer [sound:back.mp3]";
        plan.setReadLightAloud(true);
        LightReviewPopup popup = lightOverlay();
        settle();
        assertEquals(View.GONE, popup.findViewById(R.id.light_replay).getVisibility());
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        popup.findViewById(R.id.light_text).performClick();
        settle();
        assertEquals(View.VISIBLE, popup.findViewById(R.id.light_replay).getVisibility());
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("back.mp3"));
    }

    @Test public void reopeningDeckPickerStartsAtFirstRowAndKeepsOffscreenDeckChecked() throws Exception {
        cards.additionalDecks = 30;
        var editor = Robolectric.buildActivity(OverlayEditorActivity.class).setup();
        try {
            settle();
            settle();
            View button = editor.get().findViewById(R.id.editor_deck);
            button.performClick();
            var dialog = (androidx.appcompat.app.AlertDialog) ShadowDialog.getLatestDialog();
            var list = dialog.getListView();
            int last = list.getCount() - 1;
            assertEquals(30, last);
            list.performItemClick(list.getAdapter().getView(last, null, list), last, last);
            settle();
            button.performClick();
            dialog = (androidx.appcompat.app.AlertDialog) ShadowDialog.getLatestDialog();
            list = dialog.getListView();
            list.measure(View.MeasureSpec.makeMeasureSpec(450, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY));
            list.layout(0, 0, 450, 240);
            assertEquals(last, list.getCheckedItemPosition());
            assertEquals(0, list.getFirstVisiblePosition());
            assertTrue(list.getLastVisiblePosition() < last);
            dialog.dismiss();
        } finally { editor.pause().stop().destroy(); }
    }

    @Test public void legacyMinuteSettingsAndNewSecondsKeepSeparateUnits() {
        plan.prefs.edit().clear().putBoolean("light_reminders", true).putString(Plan.RUN, "old")
                .putInt("minutes", 4).putInt("light_minutes", 4).putInt("goal", 3).apply();
        assertEquals(240, plan.lightIntervalSeconds());
        plan.pause();
        assertEquals(240, plan.lightIntervalSeconds());
        plan.prefs.edit().putInt("light_minutes", 30).apply();
        assertEquals(20, plan.lightIntervalSeconds());
        plan.startLight(List.of(1L), false, 9, 2, 53);
        long delay = plan.due() - System.currentTimeMillis();
        assertTrue(delay > 8000 && delay <= 9000);
        plan.empty();
        delay = plan.due() - System.currentTimeMillis();
        assertTrue(delay > 8000 && delay <= 9000);
        plan.startForce(List.of(1L), false, 9, 5);
        delay = plan.due() - System.currentTimeMillis();
        assertTrue(delay > 8 * Plan.MINUTE && delay <= 9 * Plan.MINUTE);
        assertEquals(9, new Plan(app).lightIntervalSeconds());
    }

    private void chooseFields(int... which) {
        var dialog = (androidx.appcompat.app.AlertDialog) ShadowDialog.getLatestDialog();
        var list = dialog.getListView();
        for (int index : which) {
            list.performItemClick(list.getAdapter().getView(index, null, list), index, index);
        }
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void emptyCustomFieldsDoNotExposeTheTemplateAnswer() throws Exception {
        cards.back = "完整答案";
        new OverlayFields(app).save(1L, 3L, true, java.util.Set.of("已删除字段"));
        LightReviewPopup popup = lightOverlay();
        TextView face = popup.findViewById(R.id.light_text);
        face.performClick();
        assertEquals(app.getString(R.string.overlay_fields_empty), face.getText().toString());
    }

    @Test public void popupUsesLastComponentOfReviewTitle() throws Exception {
        cards.deck = "语言::日语::基础词汇";
        ReviewPopup card = openOverlay();
        String title = ((TextView) card.findViewById(R.id.round)).getText().toString();
        assertTrue(title.startsWith("基础词汇"));
        assertFalse(title.contains("::"));
    }

    @Test public void lightOverlayFlipsBundledJapaneseCardWithoutRepeatingExamples() throws Exception {
        String meaning = "（表示离双方都有距离的）那个；（指之前发生过的，你和对方都熟悉的事情）那时";
        String entry = String.join("\n", "あれ", "あれ", meaning, "あれは何ですか", "那是什么？",
                "あれから十年経った", "从那以后已经过了十年了 。");
        cards.front = "<div class='entry'>" + entry + "</div>";
        cards.back = cards.front;
        LightReviewPopup popup = lightOverlay();
        TextView face = popup.findViewById(R.id.light_text);
        assertEquals("あれ", face.getText().toString());
        face.performClick();
        assertEquals("あれ　" + meaning, face.getText().toString());
        assertEquals(View.VISIBLE, popup.findViewById(R.id.ratings).getVisibility());
    }

    @Test public void sameNoteOnDifferentTemplatesKeepsItsOwnQuestionAndAnswer() throws Exception {
        cards.fieldNames = "单词\u001f假名\u001f中文释义\u001f词性\u001f例句";
        cards.fieldValues = "彼\u001fかれ\u001f他；男朋友\u001f代名词\u001f彼が来た。";
        cards.front = "<div>生词</div><ruby>彼<rt>かれ</rt></ruby><div>听发音</div>";
        cards.back = "彼<hr id=answer>kare【代 名】他；男朋友<br>例句：彼が来た。";
        LightReviewPopup popup = lightOverlay();
        TextView face = popup.findViewById(R.id.light_text);
        assertEquals("彼", face.getText().toString());
        ShadowTextToSpeech.addLanguageAvailability(java.util.Locale.JAPANESE);
        face.performLongClick();
        var engine = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance());
        engine.getOnInitListener().onInit(TextToSpeech.SUCCESS);
        settle();
        assertEquals("かれ", engine.getLastSpokenText());
        face.performClick();
        assertEquals("かれ　他；男朋友", face.getText().toString());

        popup.findViewById(R.id.snooze).performClick();
        settle();
        cards.front = "他；男朋友";
        cards.back = "他；男朋友<hr id=answer>彼";
        plan.now();
        settle();
        LightReviewPopup reverse = (LightReviewPopup) ShadowDialog.getLatestDialog();
        TextView other = reverse.findViewById(R.id.light_text);
        assertEquals("他；男朋友", other.getText().toString());
        other.performClick();
        assertEquals("彼", other.getText().toString());
        assertEquals(0, cards.grades);
    }

    @Test public void previewAndVoiceFieldUseTheFirstNoteAndTheExactJapaneseRecording() throws Exception {
        String file = "なか_ナ＼カ_1_NHK-2016-local-a520913257c84817a20d50855f17abb517db4b85.mp3";
        cards.fieldNames = "字\u001f释\u001f声";
        cards.fieldValues = "中\u001f里面\u001f[sound:" + file + "]";
        var editor = Robolectric.buildActivity(OverlayEditorActivity.class).setup();
        try {
            settle();
            settle();
            editor.get().findViewById(R.id.editor_voice).performClick();
            var dialog = (androidx.appcompat.app.AlertDialog) ShadowDialog.getLatestDialog();
            var list = dialog.getListView();
            assertEquals("字\n中", list.getAdapter().getItem(0).toString());
            assertEquals("声\n" + file, list.getAdapter().getItem(2).toString());
            list.performItemClick(list.getAdapter().getView(2, null, list), 2, 2);
            editor.get().findViewById(R.id.editor_front_autoplay).performClick();
        } finally { editor.pause().stop().destroy(); }
        OverlayFields fields = new OverlayFields(app);
        fields.save(1, 3, false, java.util.Set.of("字"));
        fields.save(1, 3, true, java.util.Set.of("释"));
        var popup = lightOverlay();
        settle();
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains(file));
        TextView face = popup.findViewById(R.id.light_text);
        assertEquals("中", face.getText().toString());
        face.performClick();
        assertEquals("里面", face.getText().toString());
        var imports = new java.io.File(app.getFilesDir(), "imported-media");
        ImportedMedia.copy(imports, app.getCacheDir(), file, new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}));
        List<android.media.MediaPlayer> plays = new java.util.ArrayList<>();
        DataSource.setFileDescriptorTransform((fd, offset) -> "selected-recording-" + offset);
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(new java.io.FileDescriptor()),
                new ShadowMediaPlayer.MediaInfo(10000, 0));
        ShadowMediaPlayer.setCreateListener((player, shadow) -> plays.add(player));
        for (int i = 1; i <= 2; i++) {
            popup.findViewById(R.id.light_replay).performClick();
            settle();
            assertEquals(i, plays.size());
            assertTrue(plays.get(i - 1).isPlaying());
        }
        assertEquals(0, cards.grades);
    }

    @Test public void timedLightBatchShowsSecondCardThenWaitsForTheInterval() throws Exception {
        LightReviewPopup first = lightOverlay();
        cards.finishGrade.countDown();
        for (int i = 0; i < 2; i++) {
            var popup = (LightReviewPopup) ShadowDialog.getLatestDialog();
            if (i == 1) assertNotSame(first, popup);
            popup.findViewById(R.id.light_text).performClick();
            ((LinearLayout) popup.findViewById(R.id.ratings)).getChildAt(2).performClick();
            settle();
            settle();
        }
        assertEquals(2, cards.grades);
        assertEquals(0, plan.done());
        assertTrue(plan.due() - System.currentTimeMillis() > 19_000 && plan.due() - System.currentTimeMillis() <= 20_000);
        currentEntry();
    }

    @Test public void lightDurationAndQuotaAreIndependentFromForcePlan() throws Exception {
        assertEquals(20, plan.lightSeconds());
        assertEquals(2, plan.configuredGoal(true));
        plan.startForce(List.of(1L), false, 45, 12);
        plan.startLight(List.of(1L), false, 7, 2, 3);
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
        service = Robolectric.buildService(ReviewService.class).create().get();
        service.onServiceConnected();
        settle();
        var popup = (LightReviewPopup) ShadowDialog.getLatestDialog();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertTrue(popup.isShowing());
        popup.findViewById(R.id.light_text).performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertTrue(popup.isShowing());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertFalse(popup.isShowing());
        assertEquals(0, cards.grades);
        assertEquals(45, plan.forceMinutes());
        assertEquals(12, plan.configuredGoal(false));
        assertEquals(7, plan.lightIntervalSeconds());
        assertEquals(2, plan.configuredGoal(true));
    }

    @Test public void lightAutoplayUsesTheDeckRecordingWhenPresent() throws Exception {
        plan.setReadLightAloud(true);
        cards.front = "orchard [sound:orchard-original.mp3]";
        cards.back = "果园 [sound:back.mp3]";
        LightReviewPopup popup = lightOverlay();
        assertEquals("orchard", ((TextView) popup.findViewById(R.id.light_text)).getText().toString());
        settle();
        // With no corresponding media file, playback identifies the exact recording it attempted.
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("orchard-original.mp3"));
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance());
        popup.findViewById(R.id.light_text).performClick();
        settle();
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("back.mp3"));
    }

    @Test public void backOnlyAutoplayStillAllowsManualFrontReplay() throws Exception {
        cards.front = "彼 [sound:front.mp3]";
        cards.back = "他 [sound:back.mp3]";
        var editor = Robolectric.buildActivity(OverlayEditorActivity.class).setup();
        try {
            settle();
            settle();
            editor.get().findViewById(R.id.editor_back_autoplay).performClick();
        } finally { editor.pause().stop().destroy(); }
        var popup = lightOverlay();
        settle();
        assertNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        View replay = popup.findViewById(R.id.light_replay);
        assertEquals(View.VISIBLE, replay.getVisibility());
        replay.performClick();
        settle();
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("front.mp3"));
        popup.findViewById(R.id.light_text).performClick();
        settle();
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("back.mp3"));
    }

    @Test public void lightPlanUsesGrantedOverlayWithoutLaunchingAnActivity() throws Exception {
        ShadowSettings.setCanDrawOverlays(true);
        startLightPlan();
        assertFalse(Access.root(app));
        assertTrue(Access.canRunService(app));
        var host = Robolectric.buildService(EnhancedReviewService.class).create();
        try {
            host.get().onStartCommand(new Intent(), 0, 1);
            settle();
            LightReviewPopup popup = (LightReviewPopup) ShadowDialog.getLatestDialog();
            assertTrue(popup.isShowing());
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, popup.getWindow().getAttributes().type);
            assertNull(shadowOf(app).getNextStartedActivity());
        } finally { host.destroy(); }
    }

    @Test public void unexpectedDismissReschedulesAndShowsAnotherWindowWhenDue() throws Exception {
        ReviewPopup first = openOverlay();
        String run = plan.run();
        first.dismiss();
        settle();
        assertRetry();
        assertEquals(run, plan.run());
        plan.now();
        settle();
        ReviewPopup second = (ReviewPopup) ShadowDialog.getLatestDialog();
        assertNotSame(first, second);
        assertTrue(second.isShowing());
        assertEquals(1, plan.done());
    }

    @Test public void briefFocusLossKeepsCardButProlongedLossDefersIt() throws Exception {
        ReviewPopup popup = openOverlay();
        popup.onWindowFocusChanged(false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
        popup.onWindowFocusChanged(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(12));
        assertTrue(popup.isShowing());
        popup.onWindowFocusChanged(false);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15));
        assertFalse(popup.isShowing());
        assertRetry();
    }

    @Test public void losingSoleAccessibilityHostPersistsRetryAcrossRebind() throws Exception {
        ReviewPopup first = openOverlay();
        service.onUnbind(new Intent());
        assertFalse(first.isShowing());
        assertRetry();
        service.onServiceConnected();
        settle();
        assertFalse(first.isShowing());
        assertRetry();
    }

    @Test public void unansweredBackgroundLaunchExpires() throws Exception {
        Access.moduleInThisProcess = true;
        EnhancedReviewService host = Robolectric.buildService(EnhancedReviewService.class).create().get();
        try {
            host.onStartCommand(new Intent(), 0, 1);
            settle();
            assertEquals(ScheduledReviewActivity.class.getName(),
                    shadowOf(app).getNextStartedActivity().getComponent().getClassName());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            assertRetry();
            assertTrue(plan.status().contains("未打开"));
        } finally {
            host.onDestroy();
        }
    }

    @Test public void rootReviewNowStaysAboveOtherAppsWhenHomeStops() throws Exception {
        Access.rootGranted(app);
        Access.selectWindow(app, Access.WindowMode.ROOT);
        ShadowSettings.setCanDrawOverlays(true);
        var home = Robolectric.buildActivity(Activity.class).setup();
        ReviewController.reviewFromHome(home.get());
        assertNull(shadowOf(home.get()).getNextStartedActivity());
        var service = Robolectric.buildService(EnhancedReviewService.class).create();
        ReviewController host = new ReviewController(service.get(), true);
        try {
            host.attach();
            settle();
            ReviewPopup card = (ReviewPopup) ShadowDialog.getLatestDialog();
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, card.getWindow().getAttributes().type);
            card.onWindowFocusChanged(true);
            home.pause().stop();
            card.onWindowFocusChanged(false);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16));
            assertTrue(card.isShowing());
            assertSame(card, ShadowDialog.getLatestDialog());
            assertTrue(plan.due() <= System.currentTimeMillis());
            card.findViewById(R.id.snooze).performClick();
            settle();
            assertRetry();
            assertFalse(card.isShowing());
            assertNull(shadowOf(app).getNextStartedActivity());
        } finally {
            host.detach();
            service.destroy();
        }
    }

    @Test public void rootWithoutOverlayPermissionDefersTheRoundAndExplainsThePermission() throws Exception {
        Access.rootGranted(app);
        Access.selectWindow(app, Access.WindowMode.ROOT);
        ShadowSettings.setCanDrawOverlays(false);
        var service = Robolectric.buildService(EnhancedReviewService.class).create();
        ReviewController host = new ReviewController(service.get(), true);
        try {
            host.attach();
            settle();
            assertRetry();
            assertEquals(app.getString(R.string.review_overlay_unavailable), plan.status());
            assertNull(shadowOf(app).getNextStartedActivity());
        } finally {
            host.detach();
            service.destroy();
        }
    }

    @Test public void finishingActivityWhileLoadingDoesNotLeaveAnOverdueRound() throws Exception {
        var activity = Robolectric.buildActivity(ScheduledReviewActivity.class,
                ScheduledReviewActivity.fromHome(app)).setup();
        activity.get().finish();
        activity.pause().stop().destroy();
        settle();
        assertRetry();
    }

    @Test public void recoveryAlarmReschedulesOverdueRoundWithNoConnectedService() {
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis() - 6 * Plan.MINUTE).apply();
        new PlanRestartReceiver().onReceive(app, new Intent(ReviewRecovery.RECOVER));
        assertRetry();
        assertTrue(plan.status().contains("尚未连接"));
    }

    @Test public void recoveryUsesOneAlarmAndUpgradesItAfterExactAlarmGrant() {
        var alarms = shadowOf(app.getSystemService(android.app.AlarmManager.class));
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false);
        plan.startLight(List.of(1L), false, 60, 2, 20);
        assertEquals(1, alarms.getScheduledAlarms().size());
        var fallback = alarms.getScheduledAlarms().get(0);
        assertEquals(plan.due(), fallback.triggerAtTime);
        assertTrue(fallback.allowWhileIdle);
        assertNotEquals(0L, fallback.getWindowLengthMs());
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true);
        new PlanRestartReceiver().onReceive(app, new Intent(android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED));
        assertEquals(1, alarms.getScheduledAlarms().size());
        var exact = alarms.getScheduledAlarms().get(0);
        assertEquals(plan.due(), exact.triggerAtTime);
        assertEquals(0L, exact.getWindowLengthMs());
        assertEquals(android.app.AlarmManager.RTC, exact.type);
        plan.pause();
        assertTrue(alarms.getScheduledAlarms().isEmpty());
    }

    @Test public void rootStickyRestartShowsDueReviewUsingGrantedWindow() throws Exception {
        ShadowSettings.setCanDrawOverlays(true);
        Access.rootGranted(app);
        Access.selectWindow(app, Access.WindowMode.ROOT);
        var host = Robolectric.buildService(EnhancedReviewService.class).create();
        try {
            assertEquals(android.app.Service.START_STICKY, host.get().onStartCommand(null, 0, 1));
            settle();
            var popup = (ReviewPopup) ShadowDialog.getLatestDialog();
            assertTrue(popup.isShowing());
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, popup.getWindow().getAttributes().type);
            assertNull(shadowOf(app).getNextStartedActivity());
        } finally { host.destroy(); }
    }

    @Test public void hiddenLightEntryReappearsAfterIdleExitWithTheSameDeadline() throws Exception {
        plan.startLight(List.of(1L), false, 600, 2, 20);
        long due = plan.due();
        ShadowSettings.setCanDrawOverlays(true);
        var host = Robolectric.buildService(EnhancedReviewService.class).create();
        try {
            host.get().onStartCommand(null, 0, 1);
            settle();
            Dialog entry = currentEntry();
            entry.getWindow().getDecorView().setVisibility(View.INVISIBLE);
            app.sendBroadcast(new Intent(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED));
            settle();
            assertFalse(entry.isShowing());
            assertNotSame(entry, currentEntry());
            assertEquals(due, plan.due());
        } finally { host.destroy(); }
    }

    @Test public void unavailableAnkiRetriesTheSameRound() throws Exception {
        String run = plan.run();
        cards.offline = true;
        service = Robolectric.buildService(ReviewService.class).create().get();
        service.onServiceConnected();
        settle();
        assertTrue(plan.enabled());
        assertEquals(1, plan.done());
        assertEquals(List.of(1L), plan.remaining());
        long delay = plan.due() - System.currentTimeMillis();
        assertTrue(delay > 0 && delay <= 3000);
        assertEquals(run, plan.run());
        assertTrue(plan.status().contains("3 秒"));
        // A second failure uses the next delay even when a new Plan instance reads the saved round.
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
        settle();
        assertTrue(new Plan(app).status().contains("12 秒"));
        cards.offline = false;
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
        settle();
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
        assertEquals("", plan.status());
    }

    @Test public void reconnectAfterGradeReadsConfirmationWithoutWritingAgain() throws Exception {
        ReviewPopup popup = openOverlay();
        popup.findViewById(R.id.reveal).performClick();
        ((LinearLayout) popup.findViewById(R.id.ratings)).getChildAt(2).performClick();
        assertTrue(cards.grading.await(5, TimeUnit.SECONDS));
        cards.offline = true;
        cards.finishGrade.countDown();
        settle();
        assertTrue(plan.enabled());
        assertNotNull(plan.pending());
        assertEquals(1, plan.done());
        assertTrue(plan.due() > System.currentTimeMillis());
        cards.offline = false;
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
        settle();
        assertNull(plan.pending());
        assertEquals(1, cards.grades);
        assertEquals("上一轮已完成", plan.status());
    }

    @Test public void delayedLightGradeIsConfirmedOnceAfterTheServiceReconnects() throws Exception {
        var popup = lightOverlay();
        String run = plan.run();
        cards.delayGradeVisibility = true;
        cards.finishGrade.countDown();
        popup.findViewById(R.id.light_text).performClick();
        ((LinearLayout) popup.findViewById(R.id.ratings)).getChildAt(2).performClick();
        settle();
        assertEquals(1, cards.gradeRequests);
        assertEquals(0, plan.done());
        assertFalse(popup.isShowing());
        assertNotNull(new Plan(app).pending());
        assertTrue(plan.due() > System.currentTimeMillis());
        service.onUnbind(new Intent());
        service.onServiceConnected();
        cards.delayGradeVisibility = false;
        plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
        settle();
        assertEquals(run, plan.run());
        assertEquals(1, plan.done());
        assertEquals(List.of(1L), plan.remaining());
        assertNull(plan.pending());
        assertEquals("", plan.status());
        assertEquals(1, cards.gradeRequests);
    }

    @Test public void rejectedGradePreservesQueueAndFetchesAnotherCardAfterBoundedChecks() throws Exception {
        ReviewPopup popup = openOverlay();
        String run = plan.run();
        cards.rejectGrade = true;
        cards.finishGrade.countDown();
        popup.findViewById(R.id.reveal).performClick();
        ((LinearLayout) popup.findViewById(R.id.ratings)).getChildAt(2).performClick();
        settle();
        for (int seconds : new int[]{3, 10}) {
            assertEquals(run, plan.run());
            assertNotNull(plan.pending());
            assertTrue(plan.status().contains(seconds + " 秒"));
            assertEquals(1, cards.gradeRequests);
            plan.prefs.edit().putLong(Plan.DUE, System.currentTimeMillis()).apply();
            settle();
        }
        settle();
        assertEquals(run, plan.run());
        assertEquals("", plan.status());
        assertEquals(List.of(1L), plan.remaining());
        assertEquals(1, plan.done());
        assertNull(plan.pending());
        assertEquals(0, cards.grades);
        assertEquals(1, cards.gradeRequests);
        assertNotSame(popup, ShadowDialog.getLatestDialog());
        assertTrue(ShadowDialog.getLatestDialog().isShowing());
    }

    @Test public void returningFromMediaPickerRestoresTheSameWindow() throws Exception {
        ReviewPopup popup = openOverlay();
        popup.findViewById(R.id.media_setup).performClick();
        Intent intent = shadowOf(app).getNextStartedActivity();
        ResultReceiver result = intent.getParcelableExtra(MediaFolderActivity.RESULT);
        result.send(MediaFolderActivity.VISIBLE, null);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(6));
        result.send(Activity.RESULT_CANCELED, null);
        settle();
        assertTrue(popup.isShowing());
        assertSame(popup, ShadowDialog.getLatestDialog());
        assertTrue(plan.due() <= System.currentTimeMillis());
    }

    @Test public void interruptedFinalGradeSettlesOnceAndEndsRound() throws Exception {
        ReviewPopup popup = openOverlay();
        popup.findViewById(R.id.reveal).performClick();
        ((LinearLayout) popup.findViewById(R.id.ratings)).getChildAt(2).performClick();
        assertTrue(cards.grading.await(5, TimeUnit.SECONDS));
        popup.dismiss();
        service.onInterrupt();
        shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(plan.pending());
        cards.finishGrade.countDown();
        settle();
        ReviewController.wakeConnected();
        settle();
        assertNull(plan.pending());
        assertEquals(1, cards.grades);
        assertEquals("上一轮已完成", plan.status());
        assertNull(plan.remaining());
        assertTrue(plan.due() > System.currentTimeMillis() + 29 * Plan.MINUTE);
    }

    @Test public void abandonedPickerCannotRestoreOldCardAfterRetry() throws Exception {
        ReviewPopup popup = openOverlay();
        popup.findViewById(R.id.media_setup).performClick();
        Intent intent = shadowOf(app).getNextStartedActivity();
        ResultReceiver result = intent.getParcelableExtra(MediaFolderActivity.RESULT);
        result.send(MediaFolderActivity.VISIBLE, null);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(6));
        assertTrue(plan.due() <= System.currentTimeMillis());
        result.send(MediaFolderActivity.AWAY, null);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(5));
        assertRetry();
        result.send(Activity.RESULT_OK, null);
        settle();
        assertFalse(popup.isShowing());
        assertRetry();
    }

    private static final class Cards extends ContentProvider {
        final CountDownLatch grading = new CountDownLatch(1);
        final CountDownLatch finishGrade = new CountDownLatch(1);
        volatile int grades;
        volatile int gradeRequests;
        volatile boolean delayGradeVisibility, rejectGrade;
        volatile boolean offline;
        boolean extraDecks;
        int additionalDecks;
        String front = "front", back = "back", deck = "Deck";
        String fieldNames = "Front\u001fBack", fieldValues;

        @Override public boolean onCreate() { return true; }

        @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String sort) {
            if (offline) return null;
            MatrixCursor cursor = new MatrixCursor(columns);
            switch (uri.getPath()) {
                case "/selected_deck" -> cursor.addRow(new Object[]{1L});
                case "/decks" -> {
                    if (extraDecks && columns.length == 2) {
                        cursor.addRow(new Object[]{2L, "其他"});
                        cursor.addRow(new Object[]{3L, "第二"});
                    }
                    cursor.addRow(columns.length == 2 ? new Object[]{1L, deck} : new Object[]{1L, deck, "[1,0,0]"});
                    if (columns.length == 2) {
                        for (int i = 0; i < additionalDecks; i++) cursor.addRow(new Object[]{10L + i, "牌组 " + i});
                    }
                }
                case "/notes" -> {
                    if (additionalDecks > 0 && !"did:1".equals(selection)) return cursor;
                    assertEquals("did:1", selection);
                    cursor.addRow(new Object[]{3L, 9L});
                    cursor.addRow(new Object[]{3L, 2L});
                }
                case "/models" -> {
                    cursor.addRow(new Object[]{3L, "Basic", fieldNames});
                    cursor.addRow(new Object[]{4L, "Other", "Unused"});
                }
                case "/decks/1" -> cursor.addRow(new Object[]{"{}"});
                case "/schedule" -> cursor.addRow(new Object[]{2L, 0, "[\"1 分\",\"5 分\",\"1 天\",\"4 天\"]"});
                case "/notes/2" -> cursor.addRow(new Object[]{3L, fieldValues == null ? front + "\u001f" + back : fieldValues});
                case "/models/3" -> cursor.addRow(new Object[]{"Basic", "", fieldNames, 0});
                case "/notes/2/cards/0" -> cursor.addRow(columns.length == 2
                        ? new Object[]{4L, delayGradeVisibility ? 0 : grades} : new Object[]{4L, grades, front, back, "Card", 1L});
                default -> throw new AssertionError(uri);
            }
            return cursor;
        }

        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
            assertEquals("/schedule", uri.getPath());
            gradeRequests++;
            grading.countDown();
            try {
                assertTrue(finishGrade.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            if (!rejectGrade) grades++;
            return 1;
        }

        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    }
}
