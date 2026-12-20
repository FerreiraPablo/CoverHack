package com.ferreirapablo.coverhack;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements ShizukuClient.StateListener {
    // Material 3 dark baseline palette — flat tonal surfaces, no gradients.
    private static final int BG = 0xFF141218;
    private static final int CARD = 0xFF1D1B20;
    private static final int CARD2 = 0xFF2B2930;
    private static final int STROKE = 0xFF2F2C36;
    private static final int OUTLINE = 0xFF49454F;
    private static final int TEXT = 0xFFE6E0E9;
    private static final int MUTED = 0xFFCAC4D0;
    private static final int PRIMARY = 0xFFD0BCFF;
    private static final int ON_PRIMARY = 0xFF381E72;
    private static final int PRIMARY_CONTAINER = 0xFF4F378B;
    private static final int ON_PRIMARY_CONTAINER = 0xFFEADDFF;
    private static final int SECONDARY_CONTAINER = 0xFF4A4458;
    private static final int ON_SECONDARY_CONTAINER = 0xFFE8DEF8;
    private static final int SUCCESS = 0xFF6DD58C;
    private static final int SUCCESS_CONTAINER = 0xFF1E3A2A;
    private static final int WARN = 0xFFFFD98E;
    private static final int WARN_CONTAINER = 0xFF3D2E1A;
    private static final int DANGER = 0xFFF2B8B5;
    private static final int DANGER_CONTAINER = 0xFF8C1D18;

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final int TAB_HOME = 0;
    private static final int TAB_COVER = 1;
    private static final int TAB_KEYS = 2;
    private static final int TAB_LOG = 3;

    private interface Operation {
        String run() throws Exception;
    }

    private static final class DensityChip {
        final int dpi;
        final TextView view;

        DensityChip(int dpi, TextView view) {
            this.dpi = dpi;
            this.view = view;
        }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService poll = Executors.newSingleThreadExecutor();

    private final ScrollView[] pages = new ScrollView[4];
    private final TextView[] tabViews = new TextView[4];
    private final List<DensityChip> densityChips = new ArrayList<>();
    private final Map<String, TextView> keyStatusViews = new HashMap<>();

    private int currentTab = TAB_HOME;
    private boolean updatingUi = false;
    private boolean operationBusy = false;
    private boolean pollInFlight = false;
    private boolean logInFlight = false;
    private boolean summaryInFlight = false;
    private boolean summaryDirty = true;
    private boolean launcherInFlight = false;
    private boolean launchersDirty = true;
    private boolean keysInFlight = false;
    private boolean keysDirty = true;

    private String daemonStatusRaw = null;
    private String allowSummaryText = "Allow list: waiting for Shizuku…";
    private String logText = "Open the Log tab to load the daemon log.";
    private String currentLauncherComponent = "";
    private String currentLauncherLabel = "";
    private String rotationHotkeysMode = Constants.HOTKEYS_KEYBOARD;
    private final List<CoverHackOps.LauncherOption> launcherOptions = new ArrayList<>();

    private TextView shizukuChip;
    private LinearLayout bannerCard;
    private TextView bannerTitle;
    private TextView bannerBody;
    private TextView bannerButton;
    private TextView snackbar;
    private Runnable hideSnackbar;

    private TextView daemonBadge;
    private TextView daemonDetails;
    private Switch swAutoStart;
    private Switch swAutoLauncher;
    private Switch swRecents;

    private TextView launcherNameView;
    private TextView launcherComponentView;
    private TextView allowSummaryView;
    private TextView densityValueView;
    private TextView hotkeyKeyboardChip;
    private TextView hotkeyVolumeChip;
    private TextView hotkeyAutoChip;
    private TextView hotkeyHintView;

    private TextView guardPermissionView;
    private TextView guardServiceView;
    private TextView guardKeyboardView;
    private TextView guardImeView;
    private TextView guardToggleButton;
    private TextView grantGuardButton;

    private TextView logView;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refreshLocalStatus();
            pollDaemonStatus();
            if (currentTab == TAB_COVER && summaryDirty && !summaryInFlight && !operationBusy
                    && ShizukuClient.hasPermission()) {
                fetchAllowSummary();
            }
            if (currentTab == TAB_COVER && launchersDirty && !launcherInFlight && !operationBusy
                    && ShizukuClient.hasPermission()) {
                loadLaunchers(null);
            }
            if (currentTab == TAB_KEYS && keysDirty && !keysInFlight && !operationBusy
                    && ShizukuClient.hasPermission()) {
                loadKeysExtras();
            }
            if (currentTab == TAB_LOG && !logInFlight && !operationBusy
                    && ShizukuClient.hasPermission()) {
                fetchLog();
            }
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ShizukuClient.init(this);
        ShizukuClient.addStateListener(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        setContentView(buildRoot());
        setTab(TAB_HOME);
        refreshLocalStatus();
        maybeAutoStartGuardOnOpen();
        if (AutoRotateService.isEnabled(this) && !AutoRotateService.isRunning()) {
            startAutoRotateService();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(ticker);
        refreshLocalStatus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(ticker);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ShizukuClient.removeStateListener(this);
        ui.removeCallbacks(ticker);
        ui.removeCallbacksAndMessages(null);
        io.shutdownNow();
        poll.shutdownNow();
    }

    @Override
    public void onShizukuStateChanged() {
        refreshLocalStatus();
        summaryDirty = true;
        launchersDirty = true;
        keysDirty = true;
    }

    // ------------------------------------------------------------------ UI build

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable shape(int color, float radiusDp, Integer strokeColor, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != null) {
            d.setStroke(dp(strokeDp), strokeColor);
        }
        return d;
    }

    private Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), content, null);
    }

    private TextView text(CharSequence value, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private TextView sectionLabel(String value) {
        TextView tv = text(value, 10, MUTED, true);
        tv.setLetterSpacing(0.12f);
        tv.setAllCaps(true);
        tv.setPadding(dp(2), dp(2), dp(2), dp(5));
        return tv;
    }

    private TextView button(String label, int style, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setMinHeight(dp(42));
        tv.setPadding(dp(10), dp(9), dp(10), dp(9));
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setLetterSpacing(0.02f);
        Drawable bg;
        if (style == 0) {
            // Filled button
            tv.setTextColor(ON_PRIMARY);
            bg = shape(PRIMARY, 24, null, 0);
        } else if (style == 2) {
            // Error tonal button
            tv.setTextColor(0xFFF9DEDC);
            bg = shape(DANGER_CONTAINER, 24, null, 0);
        } else if (style == 3) {
            // Success tonal button
            tv.setTextColor(SUCCESS);
            bg = shape(SUCCESS_CONTAINER, 24, null, 0);
        } else {
            // Tonal secondary button
            tv.setTextColor(ON_SECONDARY_CONTAINER);
            bg = shape(SECONDARY_CONTAINER, 24, null, 0);
        }
        tv.setBackground(ripple(bg));
        tv.setOnClickListener(listener);
        return tv;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(13), dp(14), dp(13));
        c.setBackground(shape(CARD, 16, STROKE, 1));
        return c;
    }

    private void addCard(LinearLayout page, LinearLayout card, int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(topMarginDp);
        page.addView(card, lp);
    }

    private LinearLayout newRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private void addRow(LinearLayout parent, View child, LinearLayout.LayoutParams lp) {
        parent.addView(child, lp);
    }

    private LinearLayout.LayoutParams rowWeight(float weight, int startMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, weight);
        lp.setMarginStart(dp(startMarginDp));
        return lp;
    }

    private LinearLayout.LayoutParams wrapParams(int startMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.setMarginStart(dp(startMarginDp));
        return lp;
    }

    private LinearLayout newPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(2), dp(2), dp(2), dp(22));
        return page;
    }

    private ScrollView wrapPage(LinearLayout page) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(page, new ScrollView.LayoutParams(MATCH, WRAP));
        return scroll;
    }

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(10), dp(6), dp(10), dp(6));
        root.addView(column, new FrameLayout.LayoutParams(MATCH, MATCH));

        column.addView(buildHeader(), new LinearLayout.LayoutParams(MATCH, WRAP));
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        bannerLp.bottomMargin = dp(6);
        column.addView(buildBanner(), bannerLp);
        column.addView(buildTabs(), new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout content = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(MATCH, 0, 1f);
        contentLp.topMargin = dp(6);
        column.addView(content, contentLp);

        pages[0] = wrapPage(buildHomePage());
        pages[1] = wrapPage(buildCoverPage());
        pages[2] = wrapPage(buildKeysPage());
        pages[3] = wrapPage(buildLogPage());
        for (int i = 0; i < pages.length; i++) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(MATCH, MATCH);
            content.addView(pages[i], lp);
            pages[i].setVisibility(i == currentTab ? View.VISIBLE : View.GONE);
        }

        snackbar = text("", 12, 0xFF313033, false);
        snackbar.setGravity(Gravity.CENTER);
        snackbar.setPadding(dp(14), dp(11), dp(14), dp(11));
        snackbar.setBackground(shape(0xFFE6E0E9, 8, null, 0));
        snackbar.setElevation(dp(6));
        snackbar.setVisibility(View.GONE);
        FrameLayout.LayoutParams snackLp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        snackLp.setMargins(dp(16), dp(8), dp(16), dp(14));
        root.addView(snackbar, snackLp);
        return root;
    }

    private View buildHeader() {
        LinearLayout header = newRow();
        header.setPadding(dp(2), dp(2), dp(2), dp(6));

        TextView logo = text("C", 16, ON_PRIMARY_CONTAINER, true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(shape(PRIMARY_CONTAINER, 12, null, 0));
        header.addView(logo, new LinearLayout.LayoutParams(dp(32), dp(32)));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(dp(9), 0, 0, 0);
        TextView title = text("CoverHack", 18, TEXT, true);
        title.setLineSpacing(0, 0.9f);
        TextView subtitle = text("Peek · Play · Control", 10, MUTED, false);
        titleBox.addView(title);
        titleBox.addView(subtitle);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        header.addView(titleBox, titleLp);

        shizukuChip = text("Shizuku", 11, MUTED, true);
        shizukuChip.setGravity(Gravity.CENTER);
        shizukuChip.setPadding(dp(11), dp(7), dp(11), dp(7));
        shizukuChip.setClickable(true);
        shizukuChip.setFocusable(true);
        shizukuChip.setOnClickListener(v -> onShizukuChipClick());
        header.addView(shizukuChip, new LinearLayout.LayoutParams(WRAP, WRAP));
        return header;
    }

    private View buildBanner() {
        bannerCard = new LinearLayout(this);
        bannerCard.setOrientation(LinearLayout.HORIZONTAL);
        bannerCard.setGravity(Gravity.CENTER_VERTICAL);
        bannerCard.setPadding(dp(12), dp(9), dp(10), dp(9));
        bannerCard.setBackground(shape(CARD2, 16, STROKE, 1));

        LinearLayout textBox = new LinearLayout(this);
        textBox.setOrientation(LinearLayout.VERTICAL);
        bannerTitle = text("", 12, TEXT, true);
        bannerBody = text("", 10, MUTED, false);
        bannerBody.setPadding(0, dp(2), dp(4), 0);
        textBox.addView(bannerTitle);
        textBox.addView(bannerBody);
        bannerCard.addView(textBox, new LinearLayout.LayoutParams(0, WRAP, 1f));

        bannerButton = button("Open", 0, v -> onBannerButtonClick());
        bannerButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        bannerButton.setMinHeight(dp(36));
        bannerButton.setPadding(dp(12), dp(7), dp(12), dp(7));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(WRAP, WRAP);
        btnLp.setMarginStart(dp(8));
        bannerCard.addView(bannerButton, btnLp);
        return bannerCard;
    }

    private View buildTabs() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(2), 0, dp(2));
        String[] labels = {"Home", "Cover", "Keys", "Log"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView tab = text(labels[i], 12, MUTED, true);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(9), 0, dp(9));
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setOnClickListener(v -> setTab(index));
            bar.addView(tab, new LinearLayout.LayoutParams(0, WRAP, 1f));
            tabViews[i] = tab;
        }
        return bar;
    }

    private void setTab(int tab) {
        currentTab = tab;
        for (int i = 0; i < tabViews.length; i++) {
            boolean selected = i == tab;
            tabViews[i].setTextColor(selected ? ON_SECONDARY_CONTAINER : MUTED);
            tabViews[i].setBackground(selected
                    ? ripple(shape(SECONDARY_CONTAINER, 20, null, 0))
                    : ripple(shape(0x00000000, 20, null, 0)));
        }
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
        }
        if (tab == TAB_COVER) {
            summaryDirty = true;
            launchersDirty = true;
            updateCoverUi();
            if (ShizukuClient.hasPermission() && !summaryInFlight) {
                fetchAllowSummary();
            }
            if (ShizukuClient.hasPermission() && !launcherInFlight) {
                loadLaunchers(null);
            }
        } else if (tab == TAB_LOG) {
            updateLogUi();
            if (ShizukuClient.hasPermission() && !logInFlight) {
                fetchLog();
            }
        } else if (tab == TAB_KEYS) {
            keysDirty = true;
            refreshLocalStatus();
            if (ShizukuClient.hasPermission() && !keysInFlight) {
                loadKeysExtras();
            }
        } else {
            pollDaemonStatus();
        }
    }

    private LinearLayout buildHomePage() {
        LinearLayout page = newPage();

        // Daemon status card
        LinearLayout daemonCard = card();
        LinearLayout daemonHeader = newRow();
        TextView daemonTitle = text("Daemon", 16, TEXT, true);
        daemonHeader.addView(daemonTitle, new LinearLayout.LayoutParams(0, WRAP, 1f));
        daemonBadge = text("OFFLINE", 10, DANGER, true);
        daemonBadge.setGravity(Gravity.CENTER);
        daemonBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
        daemonHeader.addView(daemonBadge, new LinearLayout.LayoutParams(WRAP, WRAP));
        daemonCard.addView(daemonHeader);

        daemonDetails = text("", 11, MUTED, false);
        daemonDetails.setPadding(0, dp(7), 0, dp(9));
        daemonDetails.setLineSpacing(dp(2), 1f);
        daemonCard.addView(daemonDetails);

        LinearLayout daemonActions = newRow();
        TextView startBtn = button("Start / Restart", 0,
                v -> runShizuku("Starting daemon", () -> CoverHackOps.startDaemon(this)));
        TextView stopBtn = button("Stop", 1,
                v -> runShizuku("Stopping daemon", CoverHackOps::stopDaemon));
        daemonActions.addView(startBtn, rowWeight(1f, 0));
        daemonActions.addView(stopBtn, rowWeight(0.55f, 7));
        daemonCard.addView(daemonActions);
        addCard(page, daemonCard, 0);

        // Quick actions card
        LinearLayout actionsCard = card();
        actionsCard.addView(sectionLabel("Quick actions"));
        LinearLayout quickRow = newRow();
        quickRow.addView(button("Recents", 0,
                v -> runShizuku("Opening Recents", CoverHackOps::recents)), rowWeight(1f, 0));
        quickRow.addView(button("Launcher", 1,
                v -> runShizuku("Opening launcher", () -> CoverHackOps.launcher(this))), rowWeight(1f, 7));
        quickRow.addView(button("Reset 0°", 1,
                v -> runShizuku("Resetting rotation", CoverHackOps::resetRotation)), rowWeight(1f, 7));
        actionsCard.addView(quickRow);

        TextView rotateLabel = text("Rotate cover display", 11, MUTED, false);
        rotateLabel.setPadding(0, dp(11), 0, dp(5));
        actionsCard.addView(rotateLabel);
        LinearLayout rotateRow = newRow();
        String[] rotationLabels = {"0°", "90°", "180°", "270°"};
        for (int i = 0; i < rotationLabels.length; i++) {
            final int rotation = i;
            TextView b = button(rotationLabels[i], 1,
                    v -> runShizuku("Rotating cover display",
                            () -> CoverHackOps.rotate(rotation)));
            rotateRow.addView(b, rowWeight(1f, i == 0 ? 0 : 6));
        }
        actionsCard.addView(rotateRow);
        addCard(page, actionsCard, 8);

        // Toggles card
        LinearLayout togglesCard = card();
        togglesCard.addView(sectionLabel("Automation"));
        swAutoStart = addToggle(togglesCard, "Auto-start daemon",
                "Start coverhackd as soon as Shizuku is ready",
                AutoStart.isEnabled(this), (buttonView, checked) -> {
                    AutoStart.setEnabled(this, checked);
                    showSnackbar(checked ? "Daemon will auto-start when Shizuku is ready"
                            : "Daemon auto-start disabled");
                });
        swAutoLauncher = addToggle(togglesCard, "Auto launcher",
                "Open the selected launcher on the unlocked cover home",
                true, (buttonView, checked) -> runShizuku("Updating auto launcher",
                        () -> CoverHackOps.setAutoHome(this, checked)));
        swRecents = addToggle(togglesCard, "Swipe-up Recents",
                "Swipe up & hold on the cover touchscreen",
                true, (buttonView, checked) -> runShizuku("Updating Recents gesture",
                        () -> CoverHackOps.setRecentsTrigger(this, checked)));
        addCard(page, togglesCard, 8);

        return page;
    }

    private Switch addToggle(LinearLayout parent, String title, String subtitle,
                             boolean checked, CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = newRow();
        row.setPadding(0, dp(5), 0, dp(5));
        LinearLayout textBox = new LinearLayout(this);
        textBox.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 13, TEXT, true);
        TextView s = text(subtitle, 10, MUTED, false);
        s.setPadding(0, dp(2), dp(8), 0);
        textBox.addView(t);
        textBox.addView(s);
        row.addView(textBox, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Switch sw = new Switch(this);
        sw.setShowText(false);
        sw.setChecked(checked);
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{ON_PRIMARY, MUTED}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{PRIMARY, CARD2}));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingUi) return;
            listener.onCheckedChanged(buttonView, isChecked);
        });
        row.addView(sw, new LinearLayout.LayoutParams(WRAP, WRAP));
        parent.addView(row);
        return sw;
    }

    private LinearLayout buildCoverPage() {
        LinearLayout page = newPage();

        LinearLayout launcherCard = card();
        launcherCard.addView(sectionLabel("Cover launcher"));
        launcherNameView = text("Loading…", 14, TEXT, true);
        launcherComponentView = text("", 10, MUTED, false);
        launcherComponentView.setPadding(0, dp(3), 0, dp(9));
        launcherCard.addView(launcherNameView);
        launcherCard.addView(launcherComponentView);
        LinearLayout launcherRow = newRow();
        launcherRow.addView(button("Choose launcher", 0, v -> onChooseLauncher()),
                rowWeight(1f, 0));
        launcherRow.addView(button("Open now", 1,
                        v -> runShizuku("Opening launcher", () -> CoverHackOps.launcher(this))),
                rowWeight(1f, 7));
        launcherCard.addView(launcherRow);
        addCard(page, launcherCard, 0);
        if (currentLauncherComponent.isEmpty()) {
            currentLauncherComponent = CoverHackOps.getSelectedLauncherLocal(this);
            if (!currentLauncherComponent.isEmpty()) {
                currentLauncherLabel = CoverHackOps.getLauncherLabel(
                        this, currentLauncherComponent);
            }
        }
        updateLauncherUi();

        LinearLayout allowCard = card();
        allowCard.addView(sectionLabel("Cover allow list"));
        allowSummaryView = text(allowSummaryText, 11, MUTED, false);
        allowSummaryView.setLineSpacing(dp(2), 1f);
        allowSummaryView.setPadding(0, 0, 0, dp(9));
        allowCard.addView(allowSummaryView);

        LinearLayout allowRow1 = newRow();
        allowRow1.addView(button("Curated", 0,
                v -> runShizuku("Applying curated allow list",
                        () -> CoverHackOps.allowCurated(this))), rowWeight(1f, 0));
        allowRow1.addView(button("Full mode", 2,
                v -> confirmFullMode()), rowWeight(1f, 7));
        allowCard.addView(allowRow1);

        LinearLayout allowRow2 = newRow();
        allowRow2.addView(button("Add package", 1,
                v -> showPackageDialog(true)), rowWeight(1f, 0));
        allowRow2.addView(button("Remove package", 1,
                v -> showPackageDialog(false)), rowWeight(1f, 7));
        LinearLayout.LayoutParams row2lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        row2lp.topMargin = dp(7);
        allowCard.addView(allowRow2, row2lp);
        addCard(page, allowCard, 8);

        LinearLayout densityCard = card();
        densityCard.addView(sectionLabel("App density"));
        densityValueView = text("", 14, TEXT, true);
        densityCard.addView(densityValueView);
        TextView densityHint = text(
                "Lower dpi = smaller, sharper UI with more content. SystemUI stays at 340 dpi.",
                10, MUTED, false);
        densityHint.setPadding(0, dp(3), 0, dp(8));
        densityCard.addView(densityHint);

        HorizontalScrollView densityScroll = new HorizontalScrollView(this);
        densityScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout densityRow = newRow();
        int[] densities = {0, 280, 300, 320, 360};
        for (int i = 0; i < densities.length; i++) {
            final int dpi = densities[i];
            String label = dpi == 0 ? "Default" : String.valueOf(dpi);
            TextView chip = button(label, 1,
                    v -> runShizuku("Setting density", () -> CoverHackOps.setDensity(this, dpi)));
            chip.setMinHeight(dp(38));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
            lp.setMarginStart(dp(i == 0 ? 0 : 6));
            densityRow.addView(chip, lp);
            densityChips.add(new DensityChip(dpi, chip));
        }
        densityScroll.addView(densityRow);
        densityCard.addView(densityScroll);
        addCard(page, densityCard, 8);

        LinearLayout navCard = card();
        navCard.addView(sectionLabel("Navigation & system"));
        LinearLayout navRow1 = newRow();
        navRow1.addView(button("Gesture nav", 0,
                v -> runShizuku("Enabling gesture navigation", CoverHackOps::navGesture)),
                rowWeight(1f, 0));
        navRow1.addView(button("Buttons", 1,
                v -> runShizuku("Restoring button navigation", CoverHackOps::navButtons)),
                rowWeight(1f, 7));
        navCard.addView(navRow1);
        LinearLayout navRow2 = newRow();
        navRow2.addView(button("Taskbar off", 1,
                v -> runShizuku("Disabling taskbar", () -> CoverHackOps.taskbar(false))),
                rowWeight(1f, 0));
        navRow2.addView(button("Taskbar on", 1,
                v -> runShizuku("Restoring taskbar", () -> CoverHackOps.taskbar(true))),
                rowWeight(1f, 7));
        LinearLayout.LayoutParams nav2lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        nav2lp.topMargin = dp(7);
        navCard.addView(navRow2, nav2lp);
        addCard(page, navCard, 8);

        updateLauncherUi();
        return page;
    }

    private LinearLayout buildKeysPage() {
        LinearLayout page = newPage();

        LinearLayout guardCard = card();
        guardCard.addView(sectionLabel("Keyboard Guard"));
        TextView guardHint = text(
                "Hides on-screen keyboards while a Bluetooth or USB keyboard is connected.",
                10, MUTED, false);
        guardHint.setPadding(0, 0, 0, dp(7));
        guardCard.addView(guardHint);

        guardPermissionView = keyLine(guardCard, "privileged");
        guardServiceView = keyLine(guardCard, "service");
        guardKeyboardView = keyLine(guardCard, "keyboard");
        guardImeView = keyLine(guardCard, "ime");
        guardImeView.setLineSpacing(dp(2), 1f);
        guardImeView.setPadding(0, dp(5), 0, dp(8));

        grantGuardButton = button("Grant permissions via Shizuku", 0,
                v -> runShizuku("Granting Keyboard Guard permissions",
                        () -> CoverHackOps.grantKeyboardGuardPermissions(this)));
        guardCard.addView(grantGuardButton, new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout guardActions = newRow();
        guardToggleButton = button("Start Guard", 3, v -> onGuardToggle());
        TextView syncBtn = button("Sync Now", 1, v -> {
            if (!ImeGuardService.hasPermission(this)) {
                showSnackbar("Grant WRITE_SECURE_SETTINGS first");
                return;
            }
            ImeGuardService.performSync(this, null);
            refreshLocalStatus();
            showSnackbar("Keyboard state synced");
        });
        guardActions.addView(guardToggleButton, rowWeight(1f, 0));
        guardActions.addView(syncBtn, rowWeight(1f, 7));
        guardCard.addView(guardActions);
        addCard(page, guardCard, 0);

        LinearLayout hotkeysCard = card();
        hotkeysCard.addView(sectionLabel("Rotation mode"));
        hotkeyHintView = text("", 10, MUTED, false);
        hotkeyHintView.setPadding(0, 0, 0, dp(8));
        hotkeysCard.addView(hotkeyHintView);
        LinearLayout hotkeysRow = newRow();
        hotkeyKeyboardChip = button("Keyboard", 1,
                v -> setRotationHotkeys(Constants.HOTKEYS_KEYBOARD));
        hotkeyKeyboardChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hotkeyKeyboardChip.setMinHeight(dp(38));
        hotkeyVolumeChip = button("Volume", 1,
                v -> setRotationHotkeys(Constants.HOTKEYS_VOLUME));
        hotkeyVolumeChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hotkeyVolumeChip.setMinHeight(dp(38));
        hotkeyAutoChip = button("Auto-rotate", 1,
                v -> setRotationHotkeys(Constants.HOTKEYS_AUTO));
        hotkeyAutoChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hotkeyAutoChip.setMinHeight(dp(38));
        hotkeysRow.addView(hotkeyKeyboardChip, rowWeight(1f, 0));
        hotkeysRow.addView(hotkeyVolumeChip, rowWeight(1f, 6));
        hotkeysRow.addView(hotkeyAutoChip, rowWeight(1f, 6));
        hotkeysCard.addView(hotkeysRow);
        addCard(page, hotkeysCard, 8);

        LinearLayout samsungCard = card();
        samsungCard.addView(sectionLabel("Samsung Keyboard"));
        TextView samsungHint = text(
                "Optional: disable Samsung Keyboard so a physical keyboard works cleanly. "
                        + "Keep Gboard installed as the on-screen fallback.",
                10, MUTED, false);
        samsungHint.setPadding(0, 0, 0, dp(8));
        samsungCard.addView(samsungHint);
        LinearLayout samsungRow = newRow();
        samsungRow.addView(button("Disable", 2,
                v -> runShizuku("Disabling Samsung Keyboard",
                        () -> CoverHackOps.samsungKeyboard(false))), rowWeight(1f, 0));
        samsungRow.addView(button("Enable", 1,
                v -> runShizuku("Enabling Samsung Keyboard",
                        () -> CoverHackOps.samsungKeyboard(true))), rowWeight(1f, 7));
        samsungCard.addView(samsungRow);
        addCard(page, samsungCard, 8);

        updateKeysUi();
        return page;
    }

    private TextView keyLine(LinearLayout parent, String key) {
        TextView tv = text("", 12, TEXT, false);
        tv.setPadding(0, dp(3), 0, dp(3));
        parent.addView(tv);
        keyStatusViews.put(key, tv);
        return tv;
    }

    private LinearLayout buildLogPage() {
        LinearLayout page = newPage();
        LinearLayout card = card();
        LinearLayout header = newRow();
        header.addView(text("Daemon log", 14, TEXT, true),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView refresh = button("Refresh", 1, v -> fetchLog());
        refresh.setMinHeight(dp(34));
        refresh.setPadding(dp(10), dp(6), dp(10), dp(6));
        header.addView(refresh, new LinearLayout.LayoutParams(WRAP, WRAP));
        card.addView(header);

        logView = text(logText, 10, MUTED, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setLineSpacing(dp(1), 1f);
        logView.setPadding(0, dp(8), 0, 0);
        logView.setTextIsSelectable(true);
        card.addView(logView, new LinearLayout.LayoutParams(MATCH, WRAP));
        addCard(page, card, 0);
        return page;
    }

    // ------------------------------------------------------------------ state refresh

    private void refreshLocalStatus() {
        boolean binder = ShizukuClient.isBinderAlive();
        boolean permission = ShizukuClient.hasPermission();

        if (!binder) {
            shizukuChip.setText("Shizuku off");
            shizukuChip.setTextColor(DANGER);
            shizukuChip.setBackground(shape(DANGER_CONTAINER, 999, null, 0));
            bannerCard.setVisibility(View.VISIBLE);
            bannerTitle.setText("Shizuku is not running");
            bannerBody.setText("Start Shizuku with Wireless debugging, then come back.");
            bannerButton.setText("Open");
        } else if (!permission) {
            shizukuChip.setText("Shizuku · grant");
            shizukuChip.setTextColor(WARN);
            shizukuChip.setBackground(shape(WARN_CONTAINER, 999, null, 0));
            bannerCard.setVisibility(View.VISIBLE);
            bannerTitle.setText("Shizuku permission needed");
            bannerBody.setText("Needs shell access to control the cover display.");
            bannerButton.setText("Grant");
        } else {
            shizukuChip.setText("Shizuku ✓");
            shizukuChip.setTextColor(SUCCESS);
            shizukuChip.setBackground(shape(SUCCESS_CONTAINER, 999, null, 0));
            bannerCard.setVisibility(View.GONE);
        }

        // Keyboard Guard status
        if (guardPermissionView != null) {
            boolean guardPerm = ImeGuardService.hasPermission(this);
            boolean running = ImeGuardService.isRunning();
            boolean connected = ImeGuardService.isPhysicalKeyboardConnected(this);
            String enabled = Settings.Secure.getString(
                    getContentResolver(), Settings.Secure.ENABLED_INPUT_METHODS);
            String def = Settings.Secure.getString(
                    getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);

            guardPermissionView.setText("WRITE_SECURE_SETTINGS: "
                    + (guardPerm ? "granted" : "not granted"));
            guardPermissionView.setTextColor(guardPerm ? SUCCESS : DANGER);
            guardServiceView.setText("Guard service: " + (running ? "running" : "stopped"));
            guardServiceView.setTextColor(running ? SUCCESS : MUTED);
            guardKeyboardView.setText("Physical keyboard: "
                    + (connected ? "CONNECTED" : "not connected"));
            guardKeyboardView.setTextColor(connected ? PRIMARY : MUTED);
            guardImeView.setText("Enabled IMEs: "
                    + (enabled == null || enabled.isEmpty() ? "(none)" : enabled)
                    + "\nDefault IME: "
                    + (def == null || def.isEmpty() ? "(none)" : def));
            guardToggleButton.setText(running ? "Stop Guard" : "Start Guard");
            guardToggleButton.setBackground(ripple(running
                    ? shape(DANGER_CONTAINER, 24, null, 0)
                    : shape(SUCCESS_CONTAINER, 24, null, 0)));
            guardToggleButton.setPadding(dp(10), dp(9), dp(10), dp(9));
            guardToggleButton.setMinHeight(dp(42));
            guardToggleButton.setGravity(Gravity.CENTER);
            guardToggleButton.setTypeface(Typeface.DEFAULT_BOLD);
            guardToggleButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            guardToggleButton.setTextColor(running ? DANGER : SUCCESS);
            grantGuardButton.setVisibility(guardPerm ? View.GONE : View.VISIBLE);
        }
    }

    private void pollDaemonStatus() {
        if (pollInFlight) return;
        pollInFlight = true;
        poll.execute(() -> {
            String status = DaemonClient.status();
            ui.post(() -> {
                pollInFlight = false;
                daemonStatusRaw = status;
                updateDaemonUi();
            });
        });
    }

    private void updateDaemonUi() {
        if (daemonBadge == null) return;
        String raw = daemonStatusRaw;
        if (raw == null || !raw.startsWith("ok")) {
            daemonBadge.setText("OFFLINE");
            daemonBadge.setTextColor(DANGER);
            daemonBadge.setBackground(shape(DANGER_CONTAINER, 999, null, 0));
            daemonDetails.setText("Daemon is not running.\nStart it to enable gestures, "
                    + "rotation hotkeys and auto launcher.");
            return;
        }
        Map<String, String> map = new HashMap<>();
        for (String part : raw.split("\\s+")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                map.put(part.substring(0, eq), part.substring(eq + 1));
            }
        }
        daemonBadge.setText("RUNNING");
        daemonBadge.setTextColor(SUCCESS);
        daemonBadge.setBackground(shape(SUCCESS_CONTAINER, 999, null, 0));

        String lid = "1".equals(map.get("lid_closed")) ? "folded" : "open";
        int rot = parseInt(map.get("rotation"), 0);
        boolean autoHome;
        if (map.containsKey("auto_home")) {
            autoHome = "1".equals(map.get("auto_home"));
        } else {
            autoHome = "1".equals(map.get("niagara_home"));
        }
        boolean recents = "1".equals(map.get("recents_trigger"));
        int kbd = parseInt(map.get("kbd"), 0);
        daemonDetails.setText("Lid: " + lid + "   ·   Rotation: " + rot + " ("
                + (rot * 90) + "°)\nAuto launcher: " + (autoHome ? "on" : "off")
                + "   ·   Swipe-up Recents: " + (recents ? "on" : "off")
                + "\nPhysical keyboards: " + kbd);

        updatingUi = true;
        if (swAutoLauncher != null) swAutoLauncher.setChecked(autoHome);
        if (swRecents != null) swRecents.setChecked(recents);
        if (swAutoStart != null) swAutoStart.setChecked(AutoStart.isEnabled(this));
        updatingUi = false;

        String statusLauncher = map.get("launcher");
        if (statusLauncher != null && !statusLauncher.isEmpty()
                && !statusLauncher.equals(currentLauncherComponent)) {
            currentLauncherComponent = statusLauncher;
            currentLauncherLabel = CoverHackOps.getLauncherLabel(this, statusLauncher);
            updateLauncherUi();
        }
        String statusHotkeys = map.get("rotation_hotkeys");
        if (statusHotkeys != null && !statusHotkeys.isEmpty()) {
            if (!statusHotkeys.equals(rotationHotkeysMode)) {
                rotationHotkeysMode = statusHotkeys;
                updateKeysUi();
            }
            boolean auto = Constants.HOTKEYS_AUTO.equals(statusHotkeys);
            if (auto != AutoRotateService.isEnabled(this)
                    || (auto && !AutoRotateService.isRunning())) {
                syncAutoRotateService(auto);
            }
        }
    }

    private int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void updateCoverUi() {
        if (allowSummaryView != null) {
            allowSummaryView.setText(allowSummaryText);
        }
        int density = CoverHackOps.getDensity(this);
        if (densityValueView != null) {
            densityValueView.setText(density == 0
                    ? "Default · 340 dpi" : density + " dpi");
        }
        for (DensityChip chip : densityChips) {
            styleChoiceChip(chip.view, chip.dpi == density);
        }
    }

    private void styleChoiceChip(TextView view, boolean selected) {
        if (view == null) return;
        view.setTextColor(selected ? ON_SECONDARY_CONTAINER : MUTED);
        if (selected) {
            view.setBackground(ripple(shape(SECONDARY_CONTAINER, 20, null, 0)));
        } else {
            view.setBackground(ripple(shape(0x00000000, 20, OUTLINE, 1)));
        }
    }

    private void updateLauncherUi() {
        if (launcherNameView == null) return;
        if (currentLauncherComponent == null || currentLauncherComponent.isEmpty()) {
            launcherNameView.setText("No launcher selected");
            if (launcherComponentView != null) {
                launcherComponentView.setText("Choose an installed HOME launcher");
            }
            return;
        }
        if (currentLauncherLabel == null || currentLauncherLabel.isEmpty()) {
            currentLauncherLabel = CoverHackOps.getLauncherLabel(this, currentLauncherComponent);
        }
        launcherNameView.setText(currentLauncherLabel);
        if (launcherComponentView != null) {
            launcherComponentView.setText(currentLauncherComponent);
        }
    }

    private void updateKeysUi() {
        if (hotkeyHintView == null) return;
        boolean volume = Constants.HOTKEYS_VOLUME.equals(rotationHotkeysMode);
        boolean auto = Constants.HOTKEYS_AUTO.equals(rotationHotkeysMode);
        styleChoiceChip(hotkeyKeyboardChip, !volume && !auto);
        styleChoiceChip(hotkeyVolumeChip, volume);
        styleChoiceChip(hotkeyAutoChip, auto);
        if (auto) {
            hotkeyHintView.setText("Automatically rotates the cover display from device "
                    + "orientation. Hold the phone in the new orientation for a moment; "
                    + "hotkeys are off.");
        } else if (volume) {
            hotkeyHintView.setText("Long-press Volume Up = +90° · long-press Volume Down = −90° "
                    + "(hold ~0.6 s). A short tap does nothing; hardware volume keys are grabbed "
                    + "and keyboard Cmd+1–4 is off.");
        } else {
            hotkeyHintView.setText("Cmd/Meta + 1–4 = 0° / 90° / 180° / 270° on a physical "
                    + "keyboard. Volume keys stay stock.");
        }
    }

    private void loadLaunchers(Runnable onDone) {
        if (launcherInFlight || !ShizukuClient.hasPermission()) return;
        launcherInFlight = true;
        launchersDirty = false;
        io.execute(() -> {
            List<CoverHackOps.LauncherOption> options = new ArrayList<>();
            String component = currentLauncherComponent;
            String label = currentLauncherLabel;
            try {
                options = CoverHackOps.getAvailableLaunchers(this);
                component = CoverHackOps.getSelectedLauncher(this);
                label = CoverHackOps.getLauncherLabel(this, component);
            } catch (Throwable ignored) {
            }
            final List<CoverHackOps.LauncherOption> resultOptions = options;
            final String resultComponent = component;
            final String resultLabel = label;
            ui.post(() -> {
                launcherInFlight = false;
                if (!resultOptions.isEmpty()) {
                    launcherOptions.clear();
                    launcherOptions.addAll(resultOptions);
                }
                currentLauncherComponent = resultComponent;
                currentLauncherLabel = resultLabel;
                updateLauncherUi();
                if (onDone != null) onDone.run();
            });
        });
    }

    private void loadKeysExtras() {
        if (keysInFlight || !ShizukuClient.hasPermission()) return;
        keysInFlight = true;
        keysDirty = false;
        io.execute(() -> {
            String mode;
            try {
                mode = CoverHackOps.getRotationHotkeys();
            } catch (Throwable t) {
                mode = Constants.HOTKEYS_KEYBOARD;
            }
            final String resultMode = mode;
            ui.post(() -> {
                keysInFlight = false;
                rotationHotkeysMode = resultMode;
                updateKeysUi();
                syncAutoRotateService(Constants.HOTKEYS_AUTO.equals(resultMode));
            });
        });
    }

    private void onChooseLauncher() {
        if (!ShizukuClient.isBinderAlive()) {
            showSnackbar("Start Shizuku first, then try again");
            return;
        }
        if (!ShizukuClient.hasPermission()) {
            showSnackbar("Grant Shizuku permission first");
            ShizukuClient.requestPermission();
            return;
        }
        if (operationBusy) {
            showSnackbar("Still working on the last action…");
            return;
        }
        if (launcherOptions.isEmpty()) {
            if (launcherInFlight) {
                showSnackbar("Loading launchers…");
                return;
            }
            showSnackbar("Loading launchers…");
            loadLaunchers(this::showLauncherDialog);
            return;
        }
        showLauncherDialog();
    }

    private void showLauncherDialog() {
        if (launcherOptions.isEmpty()) {
            showSnackbar("No launchers found");
            return;
        }
        int count = launcherOptions.size();
        Map<String, Integer> labelCounts = new HashMap<>();
        for (CoverHackOps.LauncherOption option : launcherOptions) {
            labelCounts.put(option.label, (labelCounts.containsKey(option.label)
                    ? labelCounts.get(option.label) : 0) + 1);
        }
        String[] labels = new String[count];
        int selectedIndex = -1;
        for (int i = 0; i < count; i++) {
            CoverHackOps.LauncherOption option = launcherOptions.get(i);
            String display = option.label;
            int slash = option.component.indexOf('/');
            String pkg = slash > 0 ? option.component.substring(0, slash) : option.component;
            if (labelCounts.containsKey(option.label) && labelCounts.get(option.label) > 1) {
                display = display + " · " + pkg;
            }
            labels[i] = display;
            if (option.component.equals(currentLauncherComponent)) {
                selectedIndex = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Cover launcher")
                .setSingleChoiceItems(labels, selectedIndex, (dialog, which) -> {
                    dialog.dismiss();
                    final CoverHackOps.LauncherOption option = launcherOptions.get(which);
                    runShizuku("Setting cover launcher", () -> {
                        CoverHackOps.setLauncher(this, option.component);
                        QuickActionsWidgetProvider.refresh(this);
                        AutoLaunchWidgetProvider.refresh(this);
                        return "Cover launcher: " + option.label;
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void setRotationHotkeys(String mode) {
        if (!ShizukuClient.isBinderAlive()) {
            showSnackbar("Start Shizuku first, then try again");
            return;
        }
        if (!ShizukuClient.hasPermission()) {
            showSnackbar("Grant Shizuku permission first");
            ShizukuClient.requestPermission();
            return;
        }
        if (operationBusy) {
            showSnackbar("Still working on the last action…");
            return;
        }
        syncAutoRotateService(Constants.HOTKEYS_AUTO.equals(mode));
        runShizuku("Setting rotation mode", () -> CoverHackOps.setRotationHotkeys(mode));
    }

    private void syncAutoRotateService(boolean auto) {
        AutoRotateService.setEnabled(this, auto);
        if (auto) {
            if (!AutoRotateService.isRunning()) startAutoRotateService();
        } else if (AutoRotateService.isRunning()) {
            stopService(new Intent(this, AutoRotateService.class));
        }
    }

    private void startAutoRotateService() {
        try {
            startForegroundService(new Intent(this, AutoRotateService.class));
        } catch (Exception e) {
            showSnackbar("Could not start auto-rotate: " + e.getMessage());
        }
    }

    private void updateLogUi() {
        if (logView != null) {
            logView.setText(logText);
        }
    }

    private void fetchAllowSummary() {
        if (summaryInFlight || !ShizukuClient.hasPermission()) return;
        summaryInFlight = true;
        summaryDirty = false;
        io.execute(() -> {
            String message;
            try {
                CoverHackOps.AllowSummary summary = CoverHackOps.getAllowSummary(this);
                StringBuilder sb = new StringBuilder();
                sb.append("Total allowed: ").append(summary.total)
                        .append(" packages (MultiStar budget: 288)\n")
                        .append("Launchable: ").append(summary.launchable)
                        .append("   ·   Non-launcher extras: ").append(summary.extras.size());
                if (!summary.extras.isEmpty()) {
                    sb.append("\nExtras: ");
                    int shown = Math.min(summary.extras.size(), 16);
                    for (int i = 0; i < shown; i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(summary.extras.get(i));
                    }
                    if (summary.extras.size() > shown) {
                        sb.append(" …");
                    }
                }
                message = sb.toString();
            } catch (Throwable t) {
                message = "Allow list: " + userMessage(t);
            }
            final String result = message;
            ui.post(() -> {
                summaryInFlight = false;
                allowSummaryText = result;
                updateCoverUi();
            });
        });
    }

    private void fetchLog() {
        if (logInFlight || !ShizukuClient.hasPermission()) return;
        logInFlight = true;
        io.execute(() -> {
            String result;
            try {
                result = CoverHackOps.daemonLog();
            } catch (Throwable t) {
                result = "Log unavailable: " + userMessage(t);
            }
            final String text = result;
            ui.post(() -> {
                logInFlight = false;
                logText = text;
                updateLogUi();
            });
        });
    }

    // ------------------------------------------------------------------ actions

    private void runShizuku(String label, Operation operation) {
        if (!ShizukuClient.isBinderAlive()) {
            showSnackbar("Start Shizuku first, then try again");
            return;
        }
        if (!ShizukuClient.hasPermission()) {
            showSnackbar("Grant Shizuku permission first");
            ShizukuClient.requestPermission();
            return;
        }
        if (operationBusy) {
            showSnackbar("Still working on the last action…");
            return;
        }
        operationBusy = true;
        showSnackbar(label + "…");
        io.execute(() -> {
            String message;
            try {
                message = operation.run();
            } catch (Throwable t) {
                message = label + " failed: " + userMessage(t);
            }
            final String result = message;
            ui.post(() -> {
                operationBusy = false;
                showSnackbar(result);
                summaryDirty = true;
                launchersDirty = true;
                keysDirty = true;
                refreshLocalStatus();
                updateDaemonUi();
                updateCoverUi();
                if (currentTab == TAB_COVER && ShizukuClient.hasPermission()) {
                    fetchAllowSummary();
                    if (!launcherInFlight) loadLaunchers(null);
                }
                if (currentTab == TAB_KEYS && ShizukuClient.hasPermission()) {
                    if (!keysInFlight) loadKeysExtras();
                }
                if (currentTab == TAB_LOG && ShizukuClient.hasPermission()) {
                    fetchLog();
                }
            });
        });
    }

    private String userMessage(Throwable t) {
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            msg = t.getClass().getSimpleName();
        }
        return msg;
    }

    private void onShizukuChipClick() {
        if (!ShizukuClient.isBinderAlive()) {
            openShizukuApp();
        } else if (!ShizukuClient.hasPermission()) {
            ShizukuClient.requestPermission();
        } else {
            showSnackbar("Shizuku is ready");
        }
    }

    private void onBannerButtonClick() {
        if (!ShizukuClient.isBinderAlive()) {
            openShizukuApp();
        } else {
            ShizukuClient.requestPermission();
        }
    }

    private void openShizukuApp() {
        if (!ShizukuClient.openShizuku(this)) {
            showSnackbar("Install/open Shizuku (moe.shizuku.privileged.api)");
        }
    }

    private void onGuardToggle() {
        if (ImeGuardService.isRunning()) {
            ImeGuardService.setGuardEnabled(this, false);
            stopService(new Intent(this, ImeGuardService.class));
            refreshLocalStatus();
            showSnackbar("Keyboard Guard stopped");
            return;
        }
        if (!ImeGuardService.hasPermission(this)) {
            showSnackbar("Grant WRITE_SECURE_SETTINGS first (button above)");
            return;
        }
        ImeGuardService.setGuardEnabled(this, true);
        startGuardService();
        refreshLocalStatus();
        showSnackbar("Keyboard Guard started");
    }

    private void maybeAutoStartGuardOnOpen() {
        if (ImeGuardService.isGuardEnabled(this) && ImeGuardService.hasPermission(this)
                && !ImeGuardService.isRunning()) {
            startGuardService();
        }
    }

    private void startGuardService() {
        try {
            startForegroundService(new Intent(this, ImeGuardService.class));
        } catch (Exception e) {
            showSnackbar("Could not start Keyboard Guard: " + e.getMessage());
        }
    }

    private void showPackageDialog(boolean add) {
        if (!ShizukuClient.isBinderAlive() || !ShizukuClient.hasPermission()) {
            runShizuku("Checking Shizuku", () -> "");
            return;
        }
        EditText input = new EditText(this);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setHint(add ? "com.example.app" : "com.example.app");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        int pad = dp(18);
        FrameLayout container = new FrameLayout(this);
        container.setPadding(pad, dp(8), pad, 0);
        container.addView(input, new FrameLayout.LayoutParams(MATCH, WRAP));

        new AlertDialog.Builder(this)
                .setTitle(add ? "Add package(s)" : "Remove package(s)")
                .setMessage(add
                        ? "Space-separated package names to allow on the cover screen:"
                        : "Space-separated package names to remove:")
                .setView(container)
                .setPositiveButton(add ? "Add" : "Remove", (dialog, which) -> {
                    List<String> pkgs = CoverHackOps.splitPackages(input.getText().toString());
                    if (pkgs.isEmpty()) {
                        showSnackbar("No package name entered");
                        return;
                    }
                    if (add) {
                        runShizuku("Adding packages", () -> CoverHackOps.allowAdd(this, pkgs));
                    } else {
                        runShizuku("Removing packages", () -> CoverHackOps.allowRemove(this, pkgs));
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmFullMode() {
        if (!ShizukuClient.isBinderAlive() || !ShizukuClient.hasPermission()) {
            runShizuku("Checking Shizuku", () -> "");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Enable full allow-all mode?")
                .setMessage("Allows every installed package on the cover screen and disables "
                        + "MultiStar, because its widget cannot render more than 288 icons. "
                        + "Use Curated to go back.")
                .setPositiveButton("Enable full mode",
                        (dialog, which) -> runShizuku("Applying full allow list",
                                () -> CoverHackOps.allowAllApps(this)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showSnackbar(String message) {
        if (snackbar == null) return;
        snackbar.setText(message);
        snackbar.setVisibility(View.VISIBLE);
        snackbar.setAlpha(0f);
        snackbar.animate().alpha(1f).setDuration(150).start();
        ui.removeCallbacks(hideSnackbar);
        hideSnackbar = () -> snackbar.animate().alpha(0f).setDuration(180)
                .withEndAction(() -> snackbar.setVisibility(View.GONE)).start();
        ui.postDelayed(hideSnackbar, 3200);
    }
}
