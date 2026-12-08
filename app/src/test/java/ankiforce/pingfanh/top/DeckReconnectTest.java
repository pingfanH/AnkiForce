package ankiforce.pingfanh.top;

import android.app.Application;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.net.Uri;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "zh-rCN")
public class DeckReconnectTest {
    private Application app;
    private final Decks decks = new Decks();
    private ActivityController<MainActivity> activity;

    @Before public void installAnki() {
        app = RuntimeEnvironment.getApplication();
        PackageInfo pkg = new PackageInfo();
        pkg.packageName = AnkiDroid.PACKAGE;
        pkg.applicationInfo = new ApplicationInfo();
        pkg.applicationInfo.packageName = pkg.packageName;
        ProviderInfo provider = new ProviderInfo();
        provider.packageName = pkg.packageName;
        provider.name = pkg.packageName + ".provider.CardContentProvider";
        provider.authority = "com.ichi2.anki.flashcards";
        provider.applicationInfo = pkg.applicationInfo;
        pkg.providers = new ProviderInfo[]{provider};
        shadowOf(app.getPackageManager()).installPackage(pkg);
        ResolveInfo launcher = new ResolveInfo();
        launcher.activityInfo = new ActivityInfo();
        launcher.activityInfo.packageName = pkg.packageName;
        launcher.activityInfo.name = pkg.packageName + ".IntentHandler";
        launcher.activityInfo.applicationInfo = pkg.applicationInfo;
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg.packageName), launcher);
        shadowOf(app).grantPermissions(AnkiDroid.PERMISSION);
        Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                new ComponentName(app, ReviewService.class).flattenToString());
        Access.selectWindow(app, Access.WindowMode.ACCESSIBILITY);
        ShadowContentResolver.registerProviderInternal("com.ichi2.anki.flashcards", decks);
    }

    @After public void close() {
        if (activity != null) activity.pause().stop().destroy();
    }

    private MainActivity home() throws Exception {
        activity = Robolectric.buildActivity(MainActivity.class).setup();
        settle();
        return activity.get();
    }

    private void settle() throws Exception {
        AnkiDroid.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void retry() throws Exception {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500));
        settle();
    }

    @Test public void lightModeCanStartFromHomeWithStandardOverlayPermission() throws Exception {
        Access.selectWindow(app, Access.WindowMode.AUTO);
        Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "");
        decks.online = true;
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false);
        MainActivity home = home();
        home.findViewById(R.id.light_review).performClick();
        assertEquals(View.VISIBLE, home.findViewById(R.id.light_autoplay).getVisibility());
        home.findViewById(R.id.light_autoplay).performClick();
        assertFalse(home.findViewById(R.id.toggle).isEnabled());
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true);
        activity.pause().resume();
        settle();
        home.findViewById(R.id.toggle).performClick();
        Plan plan = new Plan(app);
        assertTrue(plan.enabled());
        assertTrue(plan.light());
        assertTrue(plan.readLightAloud());
        assertFalse(home.findViewById(R.id.force_review).isEnabled());
        home.findViewById(R.id.toggle).performClick();
        assertFalse(plan.enabled());
    }

    @Test public void aboutLinksOpenAuthorAndProjectSeparately() throws Exception {
        decks.online = true;
        MainActivity home = home();
        home.findViewById(R.id.nav_about).performClick();
        home.findViewById(R.id.author_profile).performClick();
        Intent author = shadowOf(home).getNextStartedActivity();
        assertEquals(Intent.ACTION_VIEW, author.getAction());
        assertEquals("https://github.com/pingfanH", author.getDataString());
        var project = (TextView) home.findViewById(R.id.about_github);
        var rows = (android.view.ViewGroup) project.getParent();
        int index = rows.indexOfChild(project);
        var authorRow = (android.widget.LinearLayout) rows.getChildAt(index + 1);
        assertSame(home.findViewById(R.id.author_profile), authorRow);
        assertSame(home.findViewById(R.id.check_update), rows.getChildAt(index + 2));
        assertNotNull(project.getCompoundDrawablesRelative()[0]);
        assertEquals("pingfanH/AnkiForce", project.getText());
        assertEquals("pingfanh", ((TextView) authorRow.getChildAt(1)).getText());
        assertEquals("Anki Force", home.getTitle().toString());
        project.performClick();
        Intent repo = shadowOf(home).getNextStartedActivity();
        assertEquals(Intent.ACTION_VIEW, repo.getAction());
        assertEquals("https://github.com/pingfanH/AnkiForce", repo.getDataString());
    }

    @Test public void savedPlanStatusUsesTheCurrentLanguage() {
        var plan = new Plan(app);
        plan.pauseFor(R.string.anki_card_failed);
        assertTrue(plan.status().startsWith("计划已暂停"));

        RuntimeEnvironment.setQualifiers("ja");
        assertTrue(new Plan(app).status().startsWith("プランを一時停止しました"));
        assertTrue(new Plan(app).status().contains("カードの読み込み"));

        RuntimeEnvironment.setQualifiers("en");
        assertTrue(new Plan(app).status().startsWith("Plan paused."));
        assertTrue(new Plan(app).status().contains("Couldn’t read or update the card"));
    }

    @Test @Config(qualifiers = "zh-rCN-w410dp-h1000dp")
    public void timedPlanShowsPauseToastOnlyForTapsOnLockedControls() throws Exception {
        decks.online = true;
        MainActivity home = home();
        home.findViewById(R.id.light_review).performClick();
        assertEquals("20", ((TextView) home.findViewById(R.id.light_interval_seconds)).getText().toString());
        home.findViewById(R.id.toggle).performClick();
        settle();
        Plan plan = new Plan(app);
        assertTrue(plan.enabled());
        assertTrue(plan.light());
        View button = home.findViewById(R.id.force_review);
        int[] xy = new int[2];
        button.getLocationOnScreen(xy);
        int x = xy[0] + button.getWidth() / 2, y = xy[1] + button.getHeight() / 2;
        int before = org.robolectric.shadows.ShadowToast.shownToastCount();
        sendTouch(home, android.view.MotionEvent.ACTION_DOWN, x, y);
        sendTouch(home, android.view.MotionEvent.ACTION_MOVE, x, y - 45);
        sendTouch(home, android.view.MotionEvent.ACTION_UP, x, y - 45);
        assertEquals(before, org.robolectric.shadows.ShadowToast.shownToastCount());
        button.getLocationOnScreen(xy);
        x = xy[0] + button.getWidth() / 2;
        y = xy[1] + button.getHeight() / 2;
        sendTouch(home, android.view.MotionEvent.ACTION_DOWN, x, y);
        sendTouch(home, android.view.MotionEvent.ACTION_UP, x, y);
        assertEquals(home.getString(R.string.pause_to_edit), org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertTrue(plan.light());
    }

    private static void sendTouch(MainActivity home, int action, int x, int y) {
        long now = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent event = android.view.MotionEvent.obtain(now, now, action, x, y, 0);
        try { home.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    @Test public void temporaryFailureRecoversWithoutUserAction() throws Exception {
        MainActivity home = home();
        assertFalse(home.findViewById(R.id.toggle).isEnabled());
        decks.online = true;
        retry();
        assertTrue(home.findViewById(R.id.toggle).isEnabled());
        assertEquals("单词", ((Button) home.findViewById(R.id.decks)).getText());
        assertEquals(View.GONE, home.findViewById(R.id.open_anki).getVisibility());
    }

    @Test public void sleepingProviderIsWokenWithoutLaunchingAnkiActivity() throws Exception {
        decks.wakeOnType = true;
        MainActivity home = home();
        assertEquals("单词", ((Button) home.findViewById(R.id.decks)).getText());
        assertTrue(home.findViewById(R.id.toggle).isEnabled());
        assertNull(shadowOf(home).getNextStartedActivity());
    }

    @Test public void availableMimeTypeDoesNotEndRetriesUntilDecksAreReadable() throws Exception {
        decks.advertiseType = true;
        MainActivity home = home();
        retry();
        assertTrue(home.findViewById(R.id.open_anki).isShown());
        decks.online = true;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        settle();
        assertEquals("单词", ((Button) home.findViewById(R.id.decks)).getText());
        assertFalse(home.findViewById(R.id.open_anki).isShown());
        assertNull(shadowOf(home).getNextStartedActivity());
    }

    @Test public void temporarilyLockedCollectionRetriesTheRead() throws Exception {
        decks.online = true;
        decks.lockNextRead = true;
        MainActivity home = home();
        assertEquals("单词", ((Button) home.findViewById(R.id.decks)).getText());
        assertFalse(home.findViewById(R.id.open_anki).isShown());
    }

    @Test public void stoppedPackageGetsActionableMessageOnlyWhenReadingFails() throws Exception {
        PackageInfo pkg = app.getPackageManager().getPackageInfo(AnkiDroid.PACKAGE, PackageManager.GET_PROVIDERS);
        pkg.applicationInfo.flags |= ApplicationInfo.FLAG_STOPPED;
        shadowOf(app.getPackageManager()).installPackage(pkg);
        var error = assertThrows(AnkiDroid.Unavailable.class, () -> new AnkiDroid(app).decks());
        assertEquals(R.string.anki_stopped, AnkiDroid.explanation(error));
        decks.online = true;
        assertEquals(1, new AnkiDroid(app).decks().size());
    }

    @Test public void explicitlyDisabledApiShowsItsSetting() throws Exception {
        app.getPackageManager().setComponentEnabledSetting(
                new ComponentName(AnkiDroid.PACKAGE, AnkiDroid.PACKAGE + ".provider.CardContentProvider"),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        MainActivity home = home();
        assertTrue(((TextView) home.findViewById(R.id.status)).getText().toString().contains("API 已关闭"));
        assertTrue(home.findViewById(R.id.open_anki).isShown());
        assertFalse(home.findViewById(R.id.grant_window_access).isShown());
    }

    @Test public void persistentFailureOffersAnkiAndRechecksBothCapabilitiesIndependently() throws Exception {
        Plan plan = new Plan(app);
        plan.pause();
        plan.prefs.edit().remove("status_message")
                .putString("status", "计划已暂停。无法连接 AnkiDroid，请先在 AnkiDroid 中打开牌组，并确认已启用 API。").apply();
        MainActivity home = home();
        retry();
        TextView status = home.findViewById(R.id.status);
        assertTrue(status.getText().toString().contains("暂时无法连接 AnkiDroid"));
        assertFalse(status.getText().toString().contains("缺少权限"));
        assertTrue(home.findViewById(R.id.open_anki).isShown());
        assertFalse(home.findViewById(R.id.grant_window_access).isShown());
        Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "");
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(home.findViewById(R.id.grant_window_access).isShown());
        home.findViewById(R.id.open_anki).performClick();
        assertEquals(AnkiDroid.PACKAGE, shadowOf(home).getNextStartedActivity().getComponent().getPackageName());
        activity.pause();
        decks.online = true;
        activity.resume();
        settle();
        assertFalse(status.getText().toString().contains("无法连接"));
        assertFalse(home.findViewById(R.id.open_anki).isShown());
        assertTrue(home.findViewById(R.id.grant_window_access).isShown());
        assertFalse(plan.enabled());
    }

    private static final class Decks extends ContentProvider {
        volatile boolean online;
        boolean wakeOnType;
        boolean advertiseType;
        boolean lockNextRead;
        @Override public boolean onCreate() { return true; }
        @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
            if (lockNextRead) {
                lockNextRead = false;
                throw new SQLiteDatabaseLockedException();
            }
            if (!online) return null;
            MatrixCursor cursor = new MatrixCursor(columns);
            if ("selected_deck".equals(uri.getLastPathSegment())) cursor.addRow(new Object[]{7L});
            else cursor.addRow(new Object[]{7L, "单词"});
            return cursor;
        }
        @Override public String getType(Uri uri) {
            if (!wakeOnType && !advertiseType) return null;
            assertEquals("/decks", uri.getPath());
            if (wakeOnType) online = true;
            return "vnd.android.cursor.dir/vnd.com.ichi2.anki.deck";
        }
        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
        @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    }
}
