package ankiforce.pingfanh.top;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.text.TextUtils;
import android.view.View;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;

import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final int HOME = 0, ABOUT = 1;
    private static final int REQUEST_ANKI = 1;
    private enum DeckState { INSTALL, AUTHORIZE, LOADING, READY, EMPTY, RETRY }
    private ViewFlipper pages;
    private MaterialToolbar toolbar;
    private ReviewDrawer drawer;
    private AlertDialog windowDialog;
    private android.window.OnBackInvokedCallback pageBack;
    private Plan plan;
    private AnkiDroid anki;
    private Button deckButton, mediaFolder;
    private MaterialButtonToggleGroup mode, reminderMode;
    private android.widget.CheckBox readLightAloud;
    private List<AnkiDroid.Deck> available = Collections.emptyList();
    private final Set<Long> selected = new LinkedHashSet<>();
    private EditText minutes, goal, lightIntervalSeconds, lightGoal, lightSeconds;
    private TextView status;
    private View planEditHint;
    private Button grantDeckAccess, grantWindowAccess, openAnki;
    private Button toggle, now, ankiAccess, overlayAccess;
    private static boolean checkedRootOnEntry;
    private static final AtomicBoolean restartInProgress = new AtomicBoolean();
    private GestureDetector lockedTap;
    private Toast lockHint;
    private boolean checkingAccess, resumed;
    private int accessRequest;
    private DeckState deckState = DeckState.LOADING;
    private boolean accessible, requestingPermission, pickWhenReady;
    private int loadNumber;
    private String deckError;
    private static final long[] DECK_RETRY_MS = {1500, 5000, 15_000, 30_000};
    private int deckRetryStep;
    private final Runnable retryDecks = this::loadDecks;
    private final ContentObserver accessibilityChanges = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) { if (resumed) render(); }
    };
    private final Runnable refreshDueStatus = () -> updatePlanStatus(plan.enabled(), Access.windowMode(this));

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.main);
        pages = findViewById(R.id.pages);
        toolbar = findViewById(R.id.toolbar);
        drawer = findViewById(R.id.drawer);
        drawer.onStateChange(() -> {
            if (drawer.isOpen()) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(pages.getWindowToken(), 0);
            updateBack();
        });
        drawer.findViewById(R.id.nav_about).setOnClickListener(v -> {
            drawer.slide(false, true);
            showPage(ABOUT);
        });
        grantDeckAccess = findViewById(R.id.grant_deck_access);
        grantDeckAccess.setOnClickListener(v -> connectAnki(true));
        openAnki = findViewById(R.id.open_anki);
        openAnki.setOnClickListener(v -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(AnkiDroid.PACKAGE);
            if (launch != null) {
                try { startActivity(launch); return; }
                catch (android.content.ActivityNotFoundException | SecurityException ignored) { }
            }
            Toast.makeText(this, R.string.anki_open_manually, Toast.LENGTH_LONG).show();
        });
        grantWindowAccess = findViewById(R.id.grant_window_access);
        grantWindowAccess.setOnClickListener(v -> {
            if (needsOverlayPermission()) {
                openOverlaySettings();
                return;
            }
            switch (Access.windowMode(this)) {
                case AUTO -> chooseWindow();
                case ACCESSIBILITY -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                case ROOT -> refreshAccess(true);
            }
        });
        planEditHint = findViewById(R.id.plan_edit_hint);
        ((TextView) findViewById(R.id.about_version)).setText(getString(R.string.about_version, BuildConfig.VERSION_NAME));
        findViewById(R.id.check_update).setOnClickListener(v -> checkUpdate((Button) v));
        findViewById(R.id.about_github).setOnClickListener(v -> openUrl(getString(R.string.github_url)));
        findViewById(R.id.author_profile).setOnClickListener(v -> openUrl(getString(R.string.author_url)));
        toolbar.setNavigationOnClickListener(v -> {
            if (pages.getDisplayedChild() == HOME) drawer.slide(true, true);
            else returnHome();
        });
        View page = findViewById(R.id.page);
        View panel = findViewById(R.id.drawer_panel);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
            getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            drawer.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
                page.setPadding(bars.left, bars.top, bars.right, bottom);
                panel.setPadding(bars.left, bars.top, 0, bars.bottom);
                return insets;
            });
        } else {
            getWindow().getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
            getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            drawer.setOnApplyWindowInsetsListener((view, insets) -> {
                page.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                panel.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
                return insets;
            });
        }
        plan = new Plan(this);
        anki = new AnkiDroid(this);
        pickWhenReady = saved != null && saved.getBoolean("pick_when_ready");
        long[] draft = saved == null ? null : saved.getLongArray("decks");
        if (draft == null) selected.addAll(plan.deckIds());
        else for (long id : draft) selected.add(id);
        deckButton = findViewById(R.id.decks);
        mode = findViewById(R.id.mode);
        mode.check(plan.random() ? R.id.random_decks : R.id.sequential_decks);
        reminderMode = findViewById(R.id.reminder_mode);
        reminderMode.check(plan.light() ? R.id.light_review : R.id.force_review);
        readLightAloud = findViewById(R.id.light_autoplay);
        readLightAloud.setChecked(plan.readLightAloud());
        readLightAloud.setOnCheckedChangeListener((button, checked) -> plan.setReadLightAloud(checked));
        Button editor = drawer.findViewById(R.id.edit_overlay);
        OptionText.describe(editor, R.string.edit_overlay_summary);
        editor.setOnClickListener(v -> {
            drawer.slide(false, false);
            Intent intent = new Intent(this, OverlayEditorActivity.class);
            java.util.Collection<Long> planned = plan.enabled() ? plan.deckIds() : selected;
            intent.putExtra("planned_decks", planned.stream().mapToLong(Long::longValue).toArray());
            startActivity(intent);
        });
        mediaFolder = drawer.findViewById(R.id.media_folder);
        mediaFolder.setOnClickListener(v -> chooseMedia());
        deckButton.setOnClickListener(v -> connectAnki(true));
        minutes = findViewById(R.id.minutes);
        goal = findViewById(R.id.goal);
        lightIntervalSeconds = findViewById(R.id.light_interval_seconds);
        lightGoal = findViewById(R.id.light_goal);
        lightSeconds = findViewById(R.id.light_seconds);
        lightIntervalSeconds.setText(getString(R.string.number, plan.lightIntervalSeconds()));
        lightGoal.setText(getString(R.string.number, plan.configuredGoal(true)));
        lightSeconds.setText(getString(R.string.number, plan.lightSeconds()));
        status = findViewById(R.id.status);
        toggle = findViewById(R.id.toggle);
        now = findViewById(R.id.review_now);
        installLockedTapHints();
        ankiAccess = drawer.findViewById(R.id.anki_access);
        overlayAccess = drawer.findViewById(R.id.overlay_access);
        OptionText.describe(overlayAccess, R.string.window_summary);
        OptionText.describe(mediaFolder, R.string.media_summary);
        OptionText.describe(drawer.findViewById(R.id.nav_about), R.string.about_summary);
        minutes.setText(getString(R.string.number, plan.forceMinutes()));
        goal.setText(getString(R.string.number, plan.configuredGoal(false)));
        reminderMode.addOnButtonCheckedListener((group, id, checked) -> { if (checked) render(); });
        toggle.setOnClickListener(v -> toggle());
        now.setOnClickListener(v -> {
            if (needsOverlayPermission()) {
                openOverlaySettings();
                return;
            }
            if (plan.light() || plan.due() > System.currentTimeMillis()) plan.now();
            ReviewController.reviewFromHome(this);
        });
        ankiAccess.setOnClickListener(v -> connectAnki(false));
        overlayAccess.setOnClickListener(v -> chooseWindow());
        updateDeckLabel();
        showPage(saved != null && saved.getBoolean("about_open", saved.getInt("page") == 2) ? ABOUT : HOME);
        if (saved != null && saved.getBoolean("menu_open")) drawer.slide(true, false);
        if (saved != null && saved.getBoolean("window_dialog")) chooseWindow();
    }

    private void installLockedTapHints() {
        int[] ids = {R.id.decks, R.id.review_now, R.id.force_review, R.id.light_review,
                R.id.sequential_decks, R.id.random_decks, R.id.interval_field, R.id.count_field,
                R.id.light_interval_field, R.id.light_seconds_field, R.id.light_count_field};
        View[] controls = new View[ids.length];
        for (int i = 0; i < ids.length; i++) controls[i] = findViewById(ids[i]);
        lockedTap = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            private View pressed;
            private final android.graphics.Rect bounds = new android.graphics.Rect();
            private final int[] location = new int[2];

            private boolean hits(View v, MotionEvent e) {
                if (v.isEnabled() || !v.isShown() || !v.getLocalVisibleRect(bounds)) return false;
                v.getLocationOnScreen(location);
                return bounds.contains((int) (e.getRawX() - location[0]), (int) (e.getRawY() - location[1]));
            }

            @Override public boolean onDown(MotionEvent e) {
                pressed = null;
                for (View v : controls) if (hits(v, e)) { pressed = v; break; }
                return pressed != null;
            }

            @Override public boolean onSingleTapUp(MotionEvent e) {
                if (pressed == null || !hits(pressed, e)) return false;
                String hint = getString(R.string.pause_to_edit);
                if ((pressed == now || pressed == deckButton) && deckState != DeckState.READY) {
                    hint = switch (deckState) {
                        case LOADING -> getString(R.string.deck_loading);
                        case AUTHORIZE -> "请先授权读取 AnkiDroid 牌组";
                        case INSTALL -> "请先安装 AnkiDroid";
                        case EMPTY -> "AnkiDroid 中暂无牌组";
                        default -> "请先重新连接 AnkiDroid";
                    };
                }
                if (lockHint != null) lockHint.cancel();
                lockHint = Toast.makeText(MainActivity.this, hint, Toast.LENGTH_SHORT);
                lockHint.show();
                return true;
            }
        });
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (lockedTap != null && plan.enabled() && pages.getDisplayedChild() == HOME && !drawer.isOpen())
            lockedTap.onTouchEvent(event);
        // Leave scrolling, drawer swipes and all enabled controls to their normal dispatch chain.
        return super.dispatchTouchEvent(event);
    }

    private void checkUpdate(Button button) {
        button.setEnabled(false);
        button.setText("正在检查…");
        new Thread(() -> {
            ReleaseUpdate.Release latest = null;
            boolean failed = false;
            try { latest = ReleaseUpdate.latest(); }
            catch (java.io.IOException | org.json.JSONException e) { failed = true; }
            ReleaseUpdate.Release release = latest;
            boolean error = failed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                button.setEnabled(true);
                button.setText(R.string.check_update);
                if (pages.getDisplayedChild() != ABOUT) return;
                MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this).setTitle(R.string.check_update)
                        .setNegativeButton(android.R.string.cancel, null);
                String url = release == null ? ReleaseUpdate.RELEASES : release.link();
                if (error) dialog.setMessage("无法读取 GitHub Release，请检查网络或打开发行页。");
                else if (release == null) dialog.setMessage("暂无正式发布的版本。");
                else if (ReleaseUpdate.compare(release.tag(), BuildConfig.VERSION_NAME) > 0)
                    dialog.setMessage("发现新版本 " + release.tag() + "，当前为 " + BuildConfig.VERSION_NAME + "。");
                else {
                    dialog.setMessage("暂无更新。当前版本 " + BuildConfig.VERSION_NAME + "，最新正式版 " + release.tag() + "。")
                            .setPositiveButton(android.R.string.ok, null).setNegativeButton(null, null).show();
                    return;
                }
                dialog.setPositiveButton(release != null && release.apk() ? "下载 APK" : "打开发行页",
                        (d, w) -> openUrl(url)).show();
            });
        }, "release-check").start();
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void chooseWindow() {
        CharSequence[] choices = {
                OptionText.describe(this, "自动选择", R.string.window_auto_summary),
                OptionText.describe(this, serviceEnabled() ? "无障碍 · 已开启" : "无障碍 · 待开启", R.string.window_access_summary),
                OptionText.describe(this, Access.root(this) ? "Root · 已获取" : "Root · 待授权", R.string.window_root_summary)};
        Access.WindowMode[] modes = Access.WindowMode.values();
        AlertDialog.Builder builder = new MaterialAlertDialogBuilder(this).setTitle(R.string.drawer_window)
                .setSingleChoiceItems(choices, Access.windowMode(this).ordinal(), (d, which) -> {
                    Access.WindowMode selectedMode = modes[which];
                    d.dismiss();
                    Access.selectWindow(this, selectedMode);
                    render();
                    if (selectedMode == Access.WindowMode.ACCESSIBILITY && !serviceEnabled())
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    if (selectedMode == Access.WindowMode.ROOT) refreshAccess(true);
                }).setNegativeButton(android.R.string.cancel, null);
        if (Access.root(this) && AnkiDroid.installed(this) && plan.pending() == null && !restartInProgress.get())
            builder.setNeutralButton(R.string.restart_anki, (d, w) -> restartAnkiDroid());
        windowDialog = builder.show();
        windowDialog.setOnDismissListener(d -> windowDialog = null);
    }

    private void showPage(int page) {
        pages.setDisplayedChild(page);
        drawer.setHome(page == HOME);
        int title = page == ABOUT ? R.string.about : R.string.app_name;
        toolbar.setTitle(title);
        toolbar.setNavigationIcon(page == HOME ? R.drawable.ic_menu : R.drawable.ic_back);
        toolbar.setNavigationContentDescription(page == HOME ? R.string.more_menu : R.string.back_to_home);
        if (Build.VERSION.SDK_INT >= 28) pages.setAccessibilityPaneTitle(getString(title));
        updateBack();
    }

    private void updateBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (pageBack != null) getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(pageBack);
            pageBack = drawer.isOpen() ? () -> drawer.slide(false, true) : pages.getDisplayedChild() == HOME ? null : this::returnHome;
            if (pageBack != null) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, pageBack);
        }
    }

    private void returnHome() {
        showPage(HOME);
    }

    @Override @SuppressWarnings("deprecation") public void onBackPressed() {
        if (drawer.isOpen()) drawer.slide(false, true);
        else if (pages.getDisplayedChild() == HOME) super.onBackPressed();
        else returnHome();
    }

    @Override protected void onDestroy() {
        if (windowDialog != null) windowDialog.dismiss();
        if (Build.VERSION.SDK_INT >= 33 && pageBack != null)
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(pageBack);
        super.onDestroy();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        ReviewController.homeVisible(this);
    }

    private void refreshAccess(boolean retryRoot) {
        if (checkingAccess && !retryRoot) return;
        int request = ++accessRequest;
        boolean askRoot = retryRoot || (!checkedRootOnEntry && Access.usesRoot(this));
        checkedRootOnEntry = true;
        checkingAccess = true;
        render();
        android.content.Context app = getApplicationContext();
        Access.IO.execute(() -> {
            Access.refresh(app, askRoot);
            runOnUiThread(() -> {
                if (isDestroyed() || request != accessRequest) return;
                checkingAccess = false;
                render();
                if (resumed) {
                    EnhancedReviewService.sync(this);
                    if (retryRoot && !Access.root(this)) Toast.makeText(this, "未获得 Root，请检查超级用户授权。", Toast.LENGTH_LONG).show();
                    else if (retryRoot && needsOverlayPermission()) openOverlaySettings();
                }
            });
        });
    }

    private boolean needsOverlayPermission() {
        boolean lightOverlay = lightSelected() && !serviceEnabled() && Access.windowMode(this) == Access.WindowMode.AUTO;
        return (Access.rootWindow(this) || lightOverlay) && !Settings.canDrawOverlays(this);
    }

    private boolean lightSelected() {
        return reminderMode.getCheckedButtonId() == R.id.light_review;
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.review_overlay_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void restartAnkiDroid() {
        if (!Access.root(this) || !restartInProgress.compareAndSet(false, true)) return;
        android.content.Context app = getApplicationContext();
        render();
        // Share the provider queue so a restart cannot interrupt a grade write.
        AnkiDroid.IO.execute(() -> {
            String result;
            try {
                if (new Plan(app).pending() != null) {
                    result = "请先完成当前评分，再重启 AnkiDroid。";
                } else {
                    RootMedia.restartAnki(app.getCacheDir());
                    result = "AnkiDroid 已重启";
                }
            } catch (java.io.IOException e) {
                result = "重启失败，请确认 AnkiDroid 已安装并允许 AnkiForce 使用 Root。";
            }
            String message = result;
            runOnUiThread(() -> {
                restartInProgress.set(false);
                Toast.makeText(app, message, Toast.LENGTH_LONG).show();
                if (!isDestroyed() && resumed) {
                    reload();
                    refreshAccess(false);
                }
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("about_open", pages.getDisplayedChild() == ABOUT);
        out.putBoolean("menu_open", drawer.isOpen());
        out.putBoolean("window_dialog", windowDialog != null && windowDialog.isShowing());
        out.putBoolean("pick_when_ready", pickWhenReady);
        out.putLongArray("decks", selected.stream().mapToLong(Long::longValue).toArray());
    }

    @Override protected void onRestart() {
        super.onRestart();
        // The user may have enabled this app in their superuser manager while we were away.
        // A manager returning from the current su request should finish that request first.
        if (!checkingAccess) checkedRootOnEntry = false;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        readLightAloud.setChecked(plan.readLightAloud());
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false, accessibilityChanges);
        plan.prefs.registerOnSharedPreferenceChangeListener(this);
        Access.state(this).registerOnSharedPreferenceChangeListener(this);
        reload();
        refreshAccess(false);
    }

    @Override protected void onPause() {
        resumed = false;
        getContentResolver().unregisterContentObserver(accessibilityChanges);
        status.removeCallbacks(retryDecks);
        status.removeCallbacks(refreshDueStatus);
        plan.prefs.unregisterOnSharedPreferenceChangeListener(this);
        Access.state(this).unregisterOnSharedPreferenceChangeListener(this);
        super.onPause();
    }

    private boolean serviceEnabled() {
        // Android can take a moment to rebind an enabled service after an APK update.
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName own = new ComponentName(this, ReviewService.class);
        if (enabled != null) {
            for (String item : enabled.split(":")) if (own.equals(ComponentName.unflattenFromString(item))) return true;
        }
        AccessibilityManager manager = getSystemService(AccessibilityManager.class);
        for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            android.content.pm.ServiceInfo service = info.getResolveInfo().serviceInfo;
            if (getPackageName().equals(service.packageName) && ReviewService.class.getName().equals(service.name)) return true;
        }
        return false;
    }

    private void reload() {
        status.removeCallbacks(retryDecks);
        deckRetryStep = 0;
        loadDecks();
    }

    private void loadDecks() {
        int request = ++loadNumber;
        boolean installed = AnkiDroid.installed(this);
        if (!installed || !AnkiDroid.hasPermission(this)) {
            deckState = installed ? DeckState.AUTHORIZE : DeckState.INSTALL;
            setDecks(Collections.emptyList());
            render();
            return;
        }
        if (deckRetryStep == 0) deckState = DeckState.LOADING;
        updateDeckLabel();
        render();
        AnkiDroid.IO.execute(() -> {
            try {
                List<AnkiDroid.Deck> decks = anki.decks();
                runOnUiThread(() -> {
                    if (isDestroyed() || request != loadNumber) return;
                    deckState = decks.isEmpty() ? DeckState.EMPTY : DeckState.READY;
                    setDecks(decks);
                    render();
                    if (resumed && pickWhenReady) {
                        pickWhenReady = false;
                        if (deckState == DeckState.READY && !plan.enabled()) chooseDecks();
                    }
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || request != loadNumber) return;
                    if (resumed && e instanceof AnkiDroid.Unavailable) {
                        status.postDelayed(retryDecks, DECK_RETRY_MS[deckRetryStep]);
                        boolean firstFailure = deckRetryStep == 0;
                        deckRetryStep = Math.min(deckRetryStep + 1, DECK_RETRY_MS.length - 1);
                        if (firstFailure) return;
                    }
                    boolean firstNotice = deckState != DeckState.RETRY;
                    deckState = AnkiDroid.hasPermission(this) ? DeckState.RETRY : DeckState.AUTHORIZE;
                    deckError = AnkiDroid.explain(e);
                    setDecks(Collections.emptyList());
                    if (resumed && drawer.isOpen() && firstNotice) Toast.makeText(this, deckError, Toast.LENGTH_LONG).show();
                    pickWhenReady = false;
                    render();
                });
            }
        });
    }

    private void setDeckSummary(CharSequence summary) {
        ankiAccess.setText(OptionText.describe(this, getText(R.string.drawer_decks), summary));
        ankiAccess.setTooltipText(summary);
    }

    private void setDecks(List<AnkiDroid.Deck> decks) {
        available = decks;
        if (!decks.isEmpty()) {
            Set<Long> ids = new LinkedHashSet<>();
            for (AnkiDroid.Deck deck : decks) ids.add(deck.id());
            selected.retainAll(ids);
            if (selected.isEmpty() && !plan.enabled()) selected.add(decks.get(0).id());
        }
        updateDeckLabel();
    }

    private void updateDeckLabel() {
        CharSequence summary = switch (deckState) {
            case INSTALL -> getText(R.string.deck_install);
            case AUTHORIZE -> getText(R.string.deck_authorize);
            case LOADING -> getText(R.string.deck_loading);
            case RETRY -> getText(R.string.deck_retry);
            case EMPTY -> getText(R.string.deck_empty);
            case READY -> getString(R.string.deck_access_ready, available.size());
        };
        setDeckSummary(summary);
        if (deckState != DeckState.READY) {
            deckButton.setText(summary);
            return;
        }
        List<String> names = new ArrayList<>();
        for (AnkiDroid.Deck deck : available) if (selected.contains(deck.id())) names.add(AnkiDroid.shortName(deck.name()));
        deckButton.setText(names.isEmpty() ? getString(R.string.select_decks) : TextUtils.join("、", names));
    }

    private void chooseDecks() {
        List<AnkiDroid.Deck> choices = new ArrayList<>(available);
        Set<Long> draft = new LinkedHashSet<>(selected);
        String[] names = AnkiDroid.choiceLabels(choices.stream().map(AnkiDroid.Deck::name).collect(java.util.stream.Collectors.toList()));
        boolean[] checked = new boolean[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            checked[i] = draft.contains(choices.get(i).id());
        }
        AlertDialog dialog = new MaterialAlertDialogBuilder(this).setTitle(R.string.select_decks)
                .setMultiChoiceItems(names, checked, (d, i, on) -> {
                    long id = choices.get(i).id();
                    if (on) draft.add(id); else draft.remove(id);
                    ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!draft.isEmpty());
                }).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    selected.clear();
                    for (AnkiDroid.Deck deck : choices) if (draft.contains(deck.id())) selected.add(deck.id());
                    updateDeckLabel();
                    render();
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!draft.isEmpty());
    }

    private void chooseMedia() {
        startActivity(new Intent(this, MediaFolderActivity.class));
    }

    private void setDrawerState(Button row, String state) {
        if (TextUtils.equals(state, row.getTooltipText())) return;
        row.setTooltipText(state);
        if (Build.VERSION.SDK_INT >= 30) row.setStateDescription(state);
        else row.setContentDescription(getString(R.string.drawer_item_state, row.getText(), state));
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        render();
        if (resumed && "root".equals(key) && Access.root(this) && deckState == DeckState.RETRY) reload();
        if (resumed && "module".equals(key) && ModuleMedia.active())
            EnhancedReviewService.sync(this);
    }

    private void render() {
        boolean enhanced = Access.privileged(this);
        boolean fallback = serviceEnabled();
        Access.WindowMode windowMode = Access.windowMode(this);
        boolean lightOverlay = lightSelected() && windowMode == Access.WindowMode.AUTO && Settings.canDrawOverlays(this);
        accessible = lightOverlay || (enhanced && !needsOverlayPermission()) || (windowMode != Access.WindowMode.ROOT && fallback);
        String window = switch (windowMode) {
            case ROOT -> Access.root(this) ? "Root" : "Root · 待授权";
            case ACCESSIBILITY -> fallback ? "无障碍" : "无障碍 · 待开启";
            case AUTO -> fallback ? "自动 · 无障碍" : Access.root(this) ? "自动 · Root" : enhanced ? "自动 · 模块" : "自动选择";
        };
        setDrawerState(overlayAccess, window);
        String source = switch (MediaFiles.source(this)) {
            case AUTO -> "自动选择";
            case MODULE -> "LSPosed";
            case ROOT -> "Root";
            case FOLDER -> "手动选择";
        };
        setDrawerState(mediaFolder, source);
        boolean active = plan.enabled();
        updatePlanStatus(active, windowMode);
        toggle.setText(active ? R.string.pause : R.string.enable);
        boolean loaded = deckState == DeckState.READY;
        toggle.setEnabled(active || (loaded && accessible && !selected.isEmpty()));
        readLightAloud.setVisibility(lightSelected() ? View.VISIBLE : View.GONE);

        ((TextView) findViewById(R.id.reminder_hint)).setText(lightSelected() ? R.string.light_hint : R.string.consent);
        planEditHint.setVisibility(active ? View.VISIBLE : View.GONE);
        now.setVisibility(active ? View.VISIBLE : View.GONE);
        now.setEnabled(active && loaded);
        deckButton.setEnabled(deckState != DeckState.LOADING && !(active && loaded));
        for (int i = 0; i < reminderMode.getChildCount(); i++) reminderMode.getChildAt(i).setEnabled(!active);
        for (int i = 0; i < mode.getChildCount(); i++) mode.getChildAt(i).setEnabled(!active);
        findViewById(R.id.force_parameters).setVisibility(lightSelected() ? View.GONE : View.VISIBLE);
        findViewById(R.id.light_interval_field).setVisibility(lightSelected() ? View.VISIBLE : View.GONE);
        findViewById(R.id.light_parameters).setVisibility(lightSelected() ? View.VISIBLE : View.GONE);
        findViewById(R.id.light_interval_field).setEnabled(!active);
        findViewById(R.id.light_seconds_field).setEnabled(!active);
        findViewById(R.id.light_count_field).setEnabled(!active);
        findViewById(R.id.interval_field).setEnabled(!active);
        findViewById(R.id.count_field).setEnabled(!active);
    }

    private void updatePlanStatus(boolean active, Access.WindowMode windowMode) {
        boolean needsDeck = deckState == DeckState.AUTHORIZE;
        boolean windowUnavailable = !accessible || needsOverlayPermission();
        boolean checkingWindow = windowUnavailable && checkingAccess && windowMode != Access.WindowMode.ACCESSIBILITY;
        boolean needsWindow = windowUnavailable && !checkingWindow;
        grantDeckAccess.setVisibility(needsDeck ? View.VISIBLE : View.GONE);
        openAnki.setVisibility(deckState == DeckState.RETRY ? View.VISIBLE : View.GONE);
        grantWindowAccess.setVisibility(needsWindow ? View.VISIBLE : View.GONE);
        if (needsWindow) {
            grantWindowAccess.setText(needsOverlayPermission() ? R.string.allow_review_overlay : switch (windowMode) {
                case AUTO -> R.string.setup_window_access;
                case ACCESSIBILITY -> R.string.enable_review_service;
                case ROOT -> R.string.grant_window_root;
            });
        }
        String text = plan.status();
        // Older releases persisted this one-off connection failure as a permanent pause reason.
        if (text.equals("计划已暂停。无法连接 AnkiDroid，请先在 AnkiDroid 中打开牌组，并确认已启用 API。"))
            text = "计划已暂停";
        status.removeCallbacks(refreshDueStatus);
        if (active) {
            long due = plan.due();
            long delay = due - System.currentTimeMillis();
            if (resumed && delay > 0) status.postDelayed(refreshDueStatus, delay);
            String next;
            if (delay <= 0) {
                next = getString(R.string.review_due);
                if (!ReviewController.hasAccessibilityWindow() && !Access.canRunService(this)) {
                    next += "\n" + getString(R.string.review_in_app_hint);
                }
            } else if (!accessible) next = "等待开启背词弹窗";
            else if (plan.light()) {
                String pattern = DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), DateFormat.is24HourFormat(this) ? "Hms" : "hms");
                next = "下次提醒 " + DateFormat.format(pattern, due);
            } else next = "下次复习 " + DateFormat.getTimeFormat(this).format(new Date(due));
            if (plan.done() > 0) next += " · 已答 " + plan.done() + " / " + plan.roundTarget();
            text = text.isEmpty() ? next : next + "\n" + text;
        } else if (needsDeck || needsWindow || checkingWindow) {
            String notice = getString(needsDeck || needsWindow ? R.string.plan_needs_permissions : R.string.checking_window_access);
            text = text.isEmpty() ? notice : notice + "\n" + text;
        } else if (text.isEmpty() && deckState != DeckState.RETRY) {
            text = "计划尚未开启";
        }
        if (deckState == DeckState.RETRY) text = text.isEmpty() ? deckError : deckError + "\n" + text;
        findViewById(R.id.plan_status_card).setActivated(active);
        status.setText(text);
    }

    private void connectAnki(boolean fromHome) {
        if (requestingPermission) return;
        if (!AnkiDroid.installed(this)) {
            Intent download = new Intent(Intent.ACTION_VIEW, Uri.parse("https://ankidroid.org/"));
            try { startActivity(download); }
            catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, "请先安装 AnkiDroid。", Toast.LENGTH_LONG).show();
            }
        } else if (AnkiDroid.hasPermission(this)) {
            if (fromHome && deckState == DeckState.READY && !plan.enabled()) chooseDecks();
            else {
                pickWhenReady = fromHome;
                reload();
            }
        } else {
            pickWhenReady = fromHome;
            requestingPermission = true;
            requestPermissions(new String[]{AnkiDroid.PERMISSION}, REQUEST_ANKI);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != REQUEST_ANKI) return;
        requestingPermission = false;
        boolean fromHome = pickWhenReady;
        if (!AnkiDroid.hasPermission(this)) {
            pickWhenReady = false;
            if (results.length > 0) {
                if (shouldShowRequestPermissionRationale(AnkiDroid.PERMISSION)) {
                    Toast.makeText(this, R.string.deck_permission_retry, Toast.LENGTH_LONG).show();
                } else {
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.deck_permission_title)
                            .setMessage(R.string.deck_permission_settings)
                            .setPositiveButton(R.string.open_settings, (d, w) -> {
                                pickWhenReady = fromHome;
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + getPackageName())));
                            })
                            .setNegativeButton(android.R.string.cancel, null).show();
                }
            }
        }
        reload();
    }

    private void toggle() {
        if (plan.enabled()) {
            plan.pause("计划已暂停");
            lightGoal.setText(getString(R.string.number, plan.configuredGoal(true)));
            lightIntervalSeconds.setText(getString(R.string.number, plan.lightIntervalSeconds()));
            EnhancedReviewService.sync(this);
            return;
        }
        boolean light = lightSelected();
        int interval = light ? number(lightIntervalSeconds, 86400) : number(minutes, 1440);
        int count = number(light ? lightGoal : goal, 100);
        int seconds = light ? number(lightSeconds, 86400) : plan.lightSeconds();
        if (interval > 0 && count > 0 && seconds > 0 && !selected.isEmpty() && accessible && deckState == DeckState.READY) {
            List<Long> decks = new ArrayList<>(selected);
            boolean random = mode.getCheckedButtonId() == R.id.random_decks;
            if (light) plan.startLight(decks, random, interval, count, seconds);
            else plan.startForce(decks, random, interval, count);
            EnhancedReviewService.sync(this);
        }
    }

    private int number(EditText input, int max) {
        try {
            int value = Integer.parseInt(input.getText().toString());
            if (value >= 1 && value <= max) return value;
        } catch (NumberFormatException ignored) { }
        input.setError("请输入 1 到 " + max + " 之间的整数");
        return 0;
    }
}
