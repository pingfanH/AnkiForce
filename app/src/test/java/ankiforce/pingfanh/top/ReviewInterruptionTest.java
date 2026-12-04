package ankiforce.pingfanh.top;

import android.app.Activity;
import android.app.Application;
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

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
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
        plan.start(List.of(1L), false, 30, 2);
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

        @Override public boolean onCreate() { return true; }

        @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String sort) {
            MatrixCursor cursor = new MatrixCursor(columns);
            switch (uri.getPath()) {
                case "/decks" -> cursor.addRow(new Object[]{1L, "Deck", "[1,0,0]"});
                case "/decks/1" -> cursor.addRow(new Object[]{"{}"});
                case "/schedule" -> cursor.addRow(new Object[]{2L, 0, "[1,2,3,4]"});
                case "/notes/2" -> cursor.addRow(new Object[]{3L, "word"});
                case "/models/3" -> cursor.addRow(new Object[]{"Basic", "", "Word", 0});
                case "/notes/2/cards/0" -> cursor.addRow(columns.length == 2
                        ? new Object[]{4L, grades} : new Object[]{4L, grades, "front", "back", "Card", 1L});
                default -> throw new AssertionError(uri);
            }
            return cursor;
        }

        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
            assertEquals("/schedule", uri.getPath());
            grading.countDown();
            try {
                assertTrue(finishGrade.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            grades++;
            return 1;
        }

        @Override public String getType(Uri uri) { return null; }
        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    }
}
