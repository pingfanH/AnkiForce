package ankiforce.pingfanh.top;

import android.app.Application;
import android.os.PowerManager;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowSettings;

import java.io.File;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = RootWindowSetupTest.Grants.class, instrumentedPackages = "ankiforce.pingfanh.top")
public class RootWindowSetupTest {
    @Implements(value = RootMedia.class, isInAndroidSdk = false)
    public static class Grants {
        static int overlayCalls, batteryCalls;
        static boolean allowBattery;

        @Implementation protected static void allowReviewOverlay(File cache) {
            overlayCalls++;
            ShadowSettings.setCanDrawOverlays(true);
        }

        @Implementation protected static void allowBackgroundReview(File cache) {
            batteryCalls++;
            if (allowBattery) setBattery(true);
        }
    }

    private static void setBattery(boolean exempt) {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app.getSystemService(PowerManager.class)).setIgnoringBatteryOptimizations(app.getPackageName(), exempt);
    }

    @Before public void resetGrants() {
        Grants.overlayCalls = 0;
        Grants.batteryCalls = 0;
        Grants.allowBattery = true;
    }

    @Test public void activeRootPlanCanApplyTheNewExemptionOnServiceRestart() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        Access.state(app).edit().putString("window_mode", "ROOT").putBoolean("root", true).apply();
        ShadowSettings.setCanDrawOverlays(true);
        setBattery(false);
        new Plan(app).startForce(List.of(1L), false, 30, 2);
        var host = Robolectric.buildService(EnhancedReviewService.class).create();
        try {
            host.get().onStartCommand(null, 0, 1);
            Access.IO.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertTrue(Access.batteryExempt(app));
            assertEquals(0, Grants.overlayCalls);
            assertEquals(1, Grants.batteryCalls);
        } finally { host.destroy(); }
    }

    @Test public void partialGrantIsRetriedAndAnExplicitSelectionCanRestoreRevokedAccess() {
        Application app = RuntimeEnvironment.getApplication();
        Access.state(app).edit().putString("window_mode", "ROOT").putBoolean("root_overlay_checked", true).apply();
        ShadowSettings.setCanDrawOverlays(false);
        setBattery(false);
        Grants.allowBattery = false;
        Access.prepareRootWindow(app, Access.RootWindowSetup.REAPPLY);
        assertTrue(Settings.canDrawOverlays(app));
        assertFalse(Access.batteryExempt(app));
        Grants.allowBattery = true;
        Access.prepareRootWindow(app, Access.RootWindowSetup.IF_NEEDED);
        assertTrue(Access.batteryExempt(app));
        assertEquals(1, Grants.overlayCalls);
        assertEquals(2, Grants.batteryCalls);
        ShadowSettings.setCanDrawOverlays(false);
        setBattery(false);
        Access.prepareRootWindow(app, Access.RootWindowSetup.IF_NEEDED);
        assertFalse(Settings.canDrawOverlays(app));
        assertFalse(Access.batteryExempt(app));
        Access.prepareRootWindow(app, Access.RootWindowSetup.REAPPLY);
        assertTrue(Settings.canDrawOverlays(app));
        assertTrue(Access.batteryExempt(app));
    }

    @Test public void mediaSetupAndAccessibilityModeDoNotConfigureRootWindowPermissions() {
        Application app = RuntimeEnvironment.getApplication();
        Access.prepareRootWindow(app, Access.RootWindowSetup.SKIP);
        Access.state(app).edit().putString("window_mode", "ACCESSIBILITY").apply();
        Access.prepareRootWindow(app, Access.RootWindowSetup.REAPPLY);
        assertEquals(0, Grants.overlayCalls);
        assertEquals(0, Grants.batteryCalls);
    }
}
