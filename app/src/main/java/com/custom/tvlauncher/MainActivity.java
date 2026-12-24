package com.custom.tvlauncher;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {

    private static final int GRID_COLUMNS = 5;
    private static final int REQ_PICK_WALLPAPER = 101;
    private static final int REQ_STORAGE_PERM = 102;

    private static final String PREFS_NAME = "tvos_launcher_prefs";
    private static final String KEY_DOCK = "dock_packages";
    private static final String KEY_GLASS_STYLE = "glass_style"; // 0=Clear, 1=Medium, 2=Dark
    private static final String KEY_SHOW_STATS = "show_stats";
    private static final String KEY_STARTUP_TARGET = "startup_target"; // "", "LIVE_TV", or "INPUT:<id>"
    private static final String KEY_STARTUP_LABEL = "startup_label";
    private static final String KEY_LAST_BOOT = "last_boot_count";
    private static final String CUSTOM_WALLPAPER_FILE = "custom_wallpaper.img";

    private static boolean bootHandledFallback = false;

    private static final List<String> DEFAULT_DOCK_APPS = Arrays.asList(
            "com.google.android.youtube.tv",
            "com.netflix.ninja",
            "com.amazon.amazonvideo.livingroom",
            "in.startv.hotstar",
            "com.jio.media.stb.ondemand",
            "com.spotify.tv.android",
            "com.android.vending"
    );

    private SharedPreferences prefs;
    private ImageView bgImageView;
    private View scrimView;
    private LinearLayout mainLayout;
    private LinearLayout editBanner;
    private ScrollView mainScroll;
    private LinearLayout dockContainer;
    private GridLayout dockGrid;
    private TextView allAppsHeader;
    private GridLayout allAppsGrid;

    private TextView statusPillView;
    private TextView wifiBtn;
    private TextView editBtn;

    private LinearLayout pickerOverlay;
    private GridLayout pickerGrid;

    private LinearLayout searchOverlay;
    private EditText searchInput;
    private GridLayout searchGrid;

    private int screenWidthPx;
    private int screenHeightPx;
    private int tileWidthPx;
    private int cardHeightPx;
    private int tileMarginPx;
    private int glassStyle = 1;
    private boolean showStats = true;
    private boolean editMode = false;
    private String lastInstalledSig = "";

    private boolean isLauncherVisible = false;
    private long screenOffElapsed = 0L;
    private long wakeLaunchExpiry = 0L;
    private Runnable pendingStartupRunnable = null;

    private final Map<String, AppEntry> installedMap = new HashMap<>();
    private final List<AppEntry> allAppsList = new ArrayList<>();
    private final List<String> dockPackages = new ArrayList<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable statusTicker = new Runnable() {
        @Override
        public void run() {
            updateStatusAndWifi();
            handler.postDelayed(this, 30000);
        }
    };

    private final BroadcastReceiver screenStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                cancelPendingStartup();
                screenOffElapsed = SystemClock.elapsedRealtime();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                long now = SystemClock.elapsedRealtime();
                if (screenOffElapsed > 0L && (now - screenOffElapsed) >= 5000L) {
                    screenOffElapsed = 0L;
                    wakeLaunchExpiry = now + 4000L;
                    if (isLauncherVisible) {
                        wakeLaunchExpiry = 0L;
                        scheduleStartupTarget(1200);
                    }
                } else {
                    screenOffElapsed = 0L;
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        glassStyle = prefs.getInt(KEY_GLASS_STYLE, 1);
        showStats = prefs.getBoolean(KEY_SHOW_STATS, true);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenWidthPx = dm.widthPixels;
        screenHeightPx = dm.heightPixels;

        int padH = dp(28);
        int scrollPadH = dp(8);
        int dockPadH = dp(14);
        tileMarginPx = dp(8);

        int availW = Math.max(dp(600), screenWidthPx - (padH * 2) - (scrollPadH * 2) - (dockPadH * 2));
        tileWidthPx = (availW / GRID_COLUMNS) - (tileMarginPx * 2);
        cardHeightPx = Math.round(tileWidthPx * 0.58f);

        FrameLayout rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(Color.parseColor("#06080F"));

        // 1. Full-bleed Wallpaper (Custom or Iron Man default)
        bgImageView = new ImageView(this);
        bgImageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgImageView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootFrame.addView(bgImageView);

        // 2. Adjustable Glass Scrim
        scrimView = new View(this);
        scrimView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootFrame.addView(scrimView);

        // 3. Main Foreground Layout
        mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setPadding(padH, dp(16), padH, dp(10));
        mainLayout.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Slim Floating Apple TV Control Center Strip
        LinearLayout topStrip = new LinearLayout(this);
        topStrip.setOrientation(LinearLayout.HORIZONTAL);
        topStrip.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topParams.setMargins(dp(6), 0, dp(6), dp(8));
        topStrip.setLayoutParams(topParams);

        // Left: Clock (+ optional Free RAM & Storage) Pill
        statusPillView = new TextView(this);
        statusPillView.setTextColor(Color.WHITE);
        statusPillView.setTextSize(12);
        statusPillView.setTypeface(Typeface.DEFAULT_BOLD);
        statusPillView.setSingleLine(true);
        statusPillView.setPadding(dp(13), dp(8), dp(13), dp(8));
        topStrip.addView(statusPillView);

        View flexSpacer = new View(this);
        flexSpacer.setLayoutParams(new LinearLayout.LayoutParams(0, dp(1), 1f));
        topStrip.addView(flexSpacer);

        // Right: Control Pills
        TextView searchBtn = createControlPill("🔍", "#660E1525", "#B3FFFFFF", "#FFFFFF");
        searchBtn.setOnClickListener(v -> openSearchOverlay());
        topStrip.addView(searchBtn);
        topStrip.addView(makeSpacer(6));

        TextView boostBtn = createControlPill("⚡ Boost", "#660EA5E9", "#B338BDF8", "#E0F2FE");
        boostBtn.setOnClickListener(v -> boostMemory());
        boostBtn.setOnLongClickListener(v -> {
            openSafeIntent(new Intent(Settings.ACTION_APPLICATION_SETTINGS));
            return true;
        });
        topStrip.addView(boostBtn);
        topStrip.addView(makeSpacer(6));

        TextView sourceBtn = createControlPill("📺 Source", "#660E1525", "#B3FFFFFF", "#FFFFFF");
        sourceBtn.setOnClickListener(v -> showSourcePicker());
        topStrip.addView(sourceBtn);
        topStrip.addView(makeSpacer(6));

        wifiBtn = createControlPill("📶 Wi-Fi", "#660E1525", "#B3FFFFFF", "#FFFFFF");
        wifiBtn.setOnClickListener(v -> openWifiSettings());
        topStrip.addView(wifiBtn);
        topStrip.addView(makeSpacer(6));

        TextView themeBtn = createControlPill("🎨", "#660E1525", "#B3FFFFFF", "#FFFFFF");
        themeBtn.setOnClickListener(v -> showThemeAndWallpaperDialog());
        topStrip.addView(themeBtn);
        topStrip.addView(makeSpacer(6));

        TextView addBtn = createControlPill("+ Dock", "#660E1525", "#B3FFFFFF", "#FFFFFF");
        addBtn.setOnClickListener(v -> openPickerOverlay());
        topStrip.addView(addBtn);
        topStrip.addView(makeSpacer(6));

        editBtn = createControlPill("✎", "#660E1525", "#B3FFFFFF", "#FDE68A");
        editBtn.setOnClickListener(v -> toggleEditMode());
        topStrip.addView(editBtn);
        topStrip.addView(makeSpacer(6));

        TextView settingsBtn = createControlPill("⚙", "#660E1525", "#B3FFFFFF", "#FFFFFF");
        settingsBtn.setOnClickListener(v -> openSafeIntent(new Intent(Settings.ACTION_SETTINGS)));
        topStrip.addView(settingsBtn);

        mainLayout.addView(topStrip);

        // Edit Mode Banner
        editBanner = new LinearLayout(this);
        editBanner.setOrientation(LinearLayout.HORIZONTAL);
        editBanner.setGravity(Gravity.CENTER_VERTICAL);
        editBanner.setPadding(dp(16), dp(7), dp(16), dp(7));
        editBanner.setBackground(makeGlassPanel("#99451A03", "#B3FBBF24", 14));
        LinearLayout.LayoutParams ebParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebParams.setMargins(dp(6), 0, dp(6), dp(8));
        editBanner.setLayoutParams(ebParams);
        editBanner.setVisibility(View.GONE);

        TextView editHint = new TextView(this);
        editHint.setText("EDIT DOCK: Press OK on any app to Move Left, Move Right, or Remove  •  Press Back when done");
        editHint.setTextColor(Color.parseColor("#FEF3C7"));
        editHint.setTextSize(13);
        editHint.setTypeface(Typeface.DEFAULT_BOLD);
        editBanner.addView(editHint);
        mainLayout.addView(editBanner);

        // Strictly Clipped Apple TV Unified ScrollView
        mainScroll = new ScrollView(this);
        mainScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        mainScroll.setVerticalScrollBarEnabled(false);
        mainScroll.setVerticalFadingEdgeEnabled(true);
        mainScroll.setFadingEdgeLength(dp(18));
        mainScroll.setClipChildren(true);
        mainScroll.setClipToPadding(true);

        LinearLayout scrollContent = new LinearLayout(this);
        scrollContent.setOrientation(LinearLayout.VERTICAL);
        scrollContent.setPadding(scrollPadH, dp(4), scrollPadH, dp(32));
        scrollContent.setClipChildren(false);
        scrollContent.setClipToPadding(false);

        // Hero Wallpaper Showcase Space
        View heroSpacer = new View(this);
        int heroHeight = Math.round(screenHeightPx * 0.35f);
        heroSpacer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, heroHeight));
        scrollContent.addView(heroSpacer);

        // Floating Apple TV Frosted Glass Dock
        dockContainer = new LinearLayout(this);
        dockContainer.setOrientation(LinearLayout.VERTICAL);
        dockContainer.setPadding(dockPadH, dp(16), dockPadH, dp(12));
        dockContainer.setClipChildren(false);
        dockContainer.setClipToPadding(false);

        dockGrid = new GridLayout(this);
        dockGrid.setColumnCount(GRID_COLUMNS);
        dockGrid.setClipChildren(false);
        dockGrid.setClipToPadding(false);
        dockContainer.addView(dockGrid);
        scrollContent.addView(dockContainer);

        // All Apps Section
        allAppsHeader = new TextView(this);
        allAppsHeader.setText("ALL APPS");
        allAppsHeader.setTextColor(Color.parseColor("#B3FFFFFF"));
        allAppsHeader.setTextSize(12);
        allAppsHeader.setTypeface(Typeface.DEFAULT_BOLD);
        allAppsHeader.setLetterSpacing(0.12f);
        allAppsHeader.setPadding(dockPadH + tileMarginPx, dp(26), 0, dp(10));
        scrollContent.addView(allAppsHeader);

        allAppsGrid = new GridLayout(this);
        allAppsGrid.setColumnCount(GRID_COLUMNS);
        allAppsGrid.setPadding(dockPadH, 0, dockPadH, dp(16));
        allAppsGrid.setClipChildren(false);
        allAppsGrid.setClipToPadding(false);
        scrollContent.addView(allAppsGrid);

        mainScroll.addView(scrollContent);
        mainLayout.addView(mainScroll);
        rootFrame.addView(mainLayout);

        // 4. Dock Picker Overlay
        pickerOverlay = buildPickerOverlay(padH, scrollPadH + dockPadH);
        pickerOverlay.setVisibility(View.GONE);
        rootFrame.addView(pickerOverlay);

        // 5. Search Overlay
        searchOverlay = buildSearchOverlay(padH, scrollPadH + dockPadH);
        searchOverlay.setVisibility(View.GONE);
        rootFrame.addView(searchOverlay);

        setContentView(rootFrame);

        applyWallpaper();
        applyGlassStyle();
        refreshInstalledApps();
        loadDockPackages();
        renderAllSections(true);
        updateStatusAndWifi();

        // Listen for genuine standby off/on cycles
        IntentFilter wakeFilter = new IntentFilter();
        wakeFilter.addAction(Intent.ACTION_SCREEN_OFF);
        wakeFilter.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenStateReceiver, wakeFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenStateReceiver, wakeFilter);
        }
        maybeRunStartupTargetOnBoot();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        cancelPendingStartup();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code != KeyEvent.KEYCODE_POWER
                    && code != KeyEvent.KEYCODE_WAKEUP
                    && code != KeyEvent.KEYCODE_VOLUME_UP
                    && code != KeyEvent.KEYCODE_VOLUME_DOWN
                    && code != KeyEvent.KEYCODE_VOLUME_MUTE) {
                cancelPendingStartup();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelPendingStartup();
        try {
            unregisterReceiver(screenStateReceiver);
        } catch (Exception ignored) {}
    }

    // --- Default Power-On Startup Input (Runs Once Only on Power-On) ---
    private void maybeRunStartupTargetOnBoot() {
        String target = prefs.getString(KEY_STARTUP_TARGET, "");
        if (TextUtils.isEmpty(target)) return;

        boolean isFreshBoot = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            int currentBoot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            if (currentBoot >= 0) {
                int lastBoot = prefs.getInt(KEY_LAST_BOOT, -2);
                if (currentBoot != lastBoot) {
                    prefs.edit().putInt(KEY_LAST_BOOT, currentBoot).apply();
                    isFreshBoot = true;
                }
            } else if (!bootHandledFallback && SystemClock.elapsedRealtime() < 120000L) {
                bootHandledFallback = true;
                isFreshBoot = true;
            }
        } else if (!bootHandledFallback && SystemClock.elapsedRealtime() < 120000L) {
            bootHandledFallback = true;
            isFreshBoot = true;
        }

        if (isFreshBoot) {
            scheduleStartupTarget(1800);
        }
    }

    private void cancelPendingStartup() {
        if (pendingStartupRunnable != null) {
            handler.removeCallbacks(pendingStartupRunnable);
            pendingStartupRunnable = null;
        }
        wakeLaunchExpiry = 0L;
    }

    private void scheduleStartupTarget(long delayMs) {
        cancelPendingStartup();
        String target = prefs.getString(KEY_STARTUP_TARGET, "");
        if (TextUtils.isEmpty(target)) return;
        String label = prefs.getString(KEY_STARTUP_LABEL, "Startup Input");

        pendingStartupRunnable = () -> {
            pendingStartupRunnable = null;
            if (!isLauncherVisible) return;
            Toast.makeText(this, "Opening " + label + "...", Toast.LENGTH_SHORT).show();
            launchTargetValue(target, true);
        };
        handler.postDelayed(pendingStartupRunnable, delayMs);
    }

    private void launchTargetValue(String target, boolean isAutoStartup) {
        cancelPendingStartup();
        try {
            Intent i = null;
            if ("LIVE_TV".equals(target)) {
                i = new Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI);
            } else if (target.startsWith("INPUT:")) {
                String inputId = target.substring("INPUT:".length());
                Uri uri = TvContract.buildChannelUriForPassthroughInput(inputId);
                i = new Intent(Intent.ACTION_VIEW, uri);
            }
            if (i != null) {
                // NO_HISTORY + EXCLUDE_FROM_RECENTS removes AV from the back stack once you press Home
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_NO_HISTORY
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(i);
            }
        } catch (Exception e) {
            String msg = isAutoStartup
                    ? "TV blocked auto-switching to HDMI/TV. Enable 'Power on behavior -> Last used input' in TV Settings."
                    : "TV restricts direct HDMI switching—press the Input/Source button on your remote.";
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        }
    }

    private List<TvInputInfo> getPassthroughInputs() {
        List<TvInputInfo> result = new ArrayList<>();
        try {
            TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
            if (tim != null) {
                for (TvInputInfo info : tim.getTvInputList()) {
                    if (info.isPassthroughInput() || info.getType() != TvInputInfo.TYPE_TUNER) {
                        result.add(info);
                    }
                }
            }
        } catch (Exception ignored) {}
        return result;
    }

    private String getInputDisplayName(TvInputInfo info) {
        CharSequence customLabel = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            customLabel = info.loadCustomLabel(this);
        }
        CharSequence baseLabel = info.loadLabel(this);
        if (!TextUtils.isEmpty(customLabel)) return customLabel.toString();
        if (!TextUtils.isEmpty(baseLabel)) return baseLabel.toString();
        return info.getId();
    }

    // --- HDMI / Source Switcher & Startup Target Setup ---
    private void showSourcePicker() {
        cancelPendingStartup();
        List<TvInputInfo> inputs = getPassthroughInputs();
        List<String> labels = new ArrayList<>();

        for (TvInputInfo info : inputs) {
            labels.add("📺  " + getInputDisplayName(info));
        }

        String currentStartup = prefs.getString(KEY_STARTUP_LABEL, "Home Screen");
        labels.add("📡  Open Live TV / Channels");
        labels.add("⚡  Power-On Default: " + currentStartup);
        labels.add("⚙  TV Power / Input Settings");
        labels.add("Cancel");

        String[] items = labels.toArray(new String[0]);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("TV Source / HDMI Inputs")
                .setItems(items, (dialog, which) -> {
                    if (which < inputs.size()) {
                        launchTargetValue("INPUT:" + inputs.get(which).getId(), false);
                    } else if (items[which].startsWith("📡")) {
                        launchTargetValue("LIVE_TV", false);
                    } else if (items[which].startsWith("⚡")) {
                        showStartupTargetDialog();
                    } else if (items[which].startsWith("⚙")) {
                        openSafeIntent(new Intent(Settings.ACTION_SETTINGS));
                    }
                })
                .show();
    }

    private void showStartupTargetDialog() {
        List<TvInputInfo> inputs = getPassthroughInputs();
        List<String> displayNames = new ArrayList<>();
        List<String> targetValues = new ArrayList<>();
        List<String> cleanLabels = new ArrayList<>();

        displayNames.add("🏠  Home Screen (Default)");
        targetValues.add("");
        cleanLabels.add("Home Screen");

        displayNames.add("📡  Live TV / Channels");
        targetValues.add("LIVE_TV");
        cleanLabels.add("Live TV");

        for (TvInputInfo info : inputs) {
            String name = getInputDisplayName(info);
            displayNames.add("📺  " + name);
            targetValues.add("INPUT:" + info.getId());
            cleanLabels.add(name);
        }

        String currentVal = prefs.getString(KEY_STARTUP_TARGET, "");
        int checkedIdx = Math.max(0, targetValues.indexOf(currentVal));

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Default Input When TV Turns On")
                .setSingleChoiceItems(displayNames.toArray(new String[0]), checkedIdx, (dialog, which) -> {
                    String val = targetValues.get(which);
                    String lbl = cleanLabels.get(which);
                    prefs.edit()
                            .putString(KEY_STARTUP_TARGET, val)
                            .putString(KEY_STARTUP_LABEL, lbl)
                            .apply();
                    Toast.makeText(this, "Power-on default set to: " + lbl, Toast.LENGTH_LONG).show();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private LinearLayout buildPickerOverlay(int padH, int gridPadH) {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(Color.parseColor("#F0070B14"));
        overlay.setPadding(padH, dp(22), padH, dp(18));
        overlay.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(12), dp(18), dp(12));
        header.setBackground(makeGlassPanel("#80121A2C", "#4DFFFFFF", 18));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.setMargins(dp(6), 0, dp(6), dp(14));
        header.setLayoutParams(hp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("Customize Apple TV Dock");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(20);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText("Press OK on any app to pin or unpin it in the top frosted glass dock");
        tvSub.setTextColor(Color.parseColor("#94A3B8"));
        tvSub.setTextSize(13);
        titleCol.addView(tvSub);

        header.addView(titleCol);

        TextView doneBtn = createControlPill("✓ Done", "#660EA5E9", "#B338BDF8", "#FFFFFF");
        doneBtn.setOnClickListener(v -> closeOverlays());
        header.addView(doneBtn);

        overlay.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(18));
        scroll.setClipChildren(true);
        scroll.setClipToPadding(true);

        LinearLayout host = new LinearLayout(this);
        host.setOrientation(LinearLayout.VERTICAL);
        host.setPadding(gridPadH, dp(10), gridPadH, dp(24));
        host.setClipChildren(false);
        host.setClipToPadding(false);

        pickerGrid = new GridLayout(this);
        pickerGrid.setColumnCount(GRID_COLUMNS);
        pickerGrid.setClipChildren(false);
        pickerGrid.setClipToPadding(false);

        host.addView(pickerGrid);
        scroll.addView(host);
        overlay.addView(scroll);

        return overlay;
    }

    private LinearLayout buildSearchOverlay(int padH, int gridPadH) {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(Color.parseColor("#F0070B14"));
        overlay.setPadding(padH, dp(22), padH, dp(18));
        overlay.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(10), dp(14), dp(10));
        header.setBackground(makeGlassPanel("#80121A2C", "#4DFFFFFF", 18));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.setMargins(dp(6), 0, dp(6), dp(14));
        header.setLayoutParams(hp);

        searchInput = new EditText(this);
        searchInput.setHint("Type to search apps...");
        searchInput.setHintTextColor(Color.parseColor("#94A3B8"));
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(16);
        searchInput.setSingleLine(true);
        searchInput.setBackground(makeGlassPanel("#59090D16", "#40FFFFFF", 12));
        searchInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        searchInput.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                renderSearchResults(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        header.addView(searchInput);
        header.addView(makeSpacer(10));

        TextView voiceBtn = createControlPill("🎤 TV Search", "#660EA5E9", "#B338BDF8", "#FFFFFF");
        voiceBtn.setOnClickListener(v -> triggerSystemSearch());
        header.addView(voiceBtn);
        header.addView(makeSpacer(8));

        TextView closeBtn = createControlPill("✕ Close", "#661E293B", "#B3FFFFFF", "#FFFFFF");
        closeBtn.setOnClickListener(v -> closeOverlays());
        header.addView(closeBtn);

        overlay.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(true);
        scroll.setClipToPadding(true);

        LinearLayout host = new LinearLayout(this);
        host.setOrientation(LinearLayout.VERTICAL);
        host.setPadding(gridPadH, dp(10), gridPadH, dp(24));
        host.setClipChildren(false);
        host.setClipToPadding(false);

        searchGrid = new GridLayout(this);
        searchGrid.setColumnCount(GRID_COLUMNS);
        searchGrid.setClipChildren(false);
        searchGrid.setClipToPadding(false);

        host.addView(searchGrid);
        scroll.addView(host);
        overlay.addView(scroll);

        return overlay;
    }

    @Override
    protected void onResume() {
        super.onResume();
        isLauncherVisible = true;
        if (refreshInstalledApps()) {
            pruneMissingDockApps();
            renderAllSections(false);
        }
        updateStatusAndWifi();
        handler.post(statusTicker);

        if (wakeLaunchExpiry > 0L) {
            long expiry = wakeLaunchExpiry;
            wakeLaunchExpiry = 0L;
            if (SystemClock.elapsedRealtime() <= expiry) {
                scheduleStartupTarget(1200);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isLauncherVisible = false;
        cancelPendingStartup();
        handler.removeCallbacks(statusTicker);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        cancelPendingStartup();
        if (pickerOverlay.getVisibility() == View.VISIBLE || searchOverlay.getVisibility() == View.VISIBLE) {
            closeOverlays();
            return;
        }
        if (editMode) {
            toggleEditMode();
            return;
        }
        mainScroll.smoothScrollTo(0, 0);
        if (dockGrid.getChildCount() > 0) {
            dockGrid.getChildAt(0).requestFocus();
        }
    }

    // --- Wi-Fi Status & Quick Settings ---
    private boolean isNetworkConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Exception e) {
            return false;
        }
    }

    private void openWifiSettings() {
        cancelPendingStartup();
        try {
            startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            return;
        } catch (Exception ignored) {}
        try {
            startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
            return;
        } catch (Exception ignored) {}
        openSafeIntent(new Intent(Settings.ACTION_SETTINGS));
    }

    // --- Theme, Glass Style, Stats Toggle & Local/USB Wallpaper Switcher ---
    private void showThemeAndWallpaperDialog() {
        cancelPendingStartup();
        String[] styleNames = {"Clear (Vivid Wallpaper)", "Medium Frost (Apple TV)", "Dark Glass (High Contrast)"};
        String currentStyle = styleNames[Math.max(0, Math.min(2, glassStyle))];

        String[] items = {
                "✨  Glass Style: " + currentStyle,
                "📊  RAM & Storage Display: " + (showStats ? "ON" : "OFF (Clock Only)"),
                "📁  Scan Downloads & USB for Wallpaper",
                "🖼  Pick Wallpaper (System File Picker)",
                "🔄  Reset to Iron Man Wallpaper",
                "Cancel"
        };

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Wallpaper & Liquid Glass")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        showGlassStylePicker();
                    } else if (which == 1) {
                        showStats = !showStats;
                        prefs.edit().putBoolean(KEY_SHOW_STATS, showStats).apply();
                        updateStatusAndWifi();
                    } else if (which == 2) {
                        scanWallpapersWithPermission();
                    } else if (which == 3) {
                        launchSystemWallpaperPicker();
                    } else if (which == 4) {
                        File saved = new File(getFilesDir(), CUSTOM_WALLPAPER_FILE);
                        if (saved.exists()) saved.delete();
                        applyWallpaper();
                        Toast.makeText(this, "Restored Iron Man wallpaper", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showGlassStylePicker() {
        String[] options = {
                "Clear Glass  (Brightest Iron Man background)",
                "Medium Frost  (Balanced Apple TV glass)",
                "Dark Glass  (Maximum text readability)"
        };
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Choose Glass Style")
                .setSingleChoiceItems(options, glassStyle, (dialog, which) -> {
                    glassStyle = which;
                    prefs.edit().putInt(KEY_GLASS_STYLE, glassStyle).apply();
                    applyGlassStyle();
                    dialog.dismiss();
                })
                .show();
    }

    private void applyGlassStyle() {
        int[] scrimColors;
        String dockFill;
        String dockBorder;
        String pillFill;

        if (glassStyle == 0) {
            scrimColors = new int[]{
                    Color.parseColor("#66050810"),
                    Color.parseColor("#00050810"),
                    Color.parseColor("#26050810"),
                    Color.parseColor("#99050810")
            };
            dockFill = "#40121A2C";
            dockBorder = "#66FFFFFF";
            pillFill = "#4D0E1525";
        } else if (glassStyle == 2) {
            scrimColors = new int[]{
                    Color.parseColor("#BF050810"),
                    Color.parseColor("#4D050810"),
                    Color.parseColor("#80050810"),
                    Color.parseColor("#E6050810")
            };
            dockFill = "#990B111E";
            dockBorder = "#4DFFFFFF";
            pillFill = "#8C0B111E";
        } else {
            scrimColors = new int[]{
                    Color.parseColor("#8C050810"),
                    Color.parseColor("#14050810"),
                    Color.parseColor("#4D050810"),
                    Color.parseColor("#CC050810")
            };
            dockFill = "#66121A2C";
            dockBorder = "#59FFFFFF";
            pillFill = "#660E1525";
        }

        scrimView.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, scrimColors));
        dockContainer.setBackground(makeGlassPanel(dockFill, dockBorder, 26));
        statusPillView.setBackground(makeGlassPanel(pillFill, "#40FFFFFF", 22));
    }

    private void applyWallpaper() {
        File custom = new File(getFilesDir(), CUSTOM_WALLPAPER_FILE);
        if (custom.exists() && custom.length() > 0) {
            Bitmap bmp = decodeSampledFile(custom.getAbsolutePath(), screenWidthPx, screenHeightPx);
            if (bmp != null) {
                bgImageView.setImageBitmap(bmp);
                return;
            }
        }
        int bgId = getResources().getIdentifier("bg_ironman", "drawable", getPackageName());
        if (bgId != 0) {
            Bitmap bmp = decodeSampledResource(bgId, screenWidthPx, screenHeightPx);
            if (bmp != null) {
                bgImageView.setImageBitmap(bmp);
            }
        }
    }

    private void launchSystemWallpaperPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_WALLPAPER);
        } catch (Exception e) {
            Toast.makeText(this, "No system file picker on this TV—use 'Scan Downloads & USB' instead.", Toast.LENGTH_LONG).show();
        }
    }

    private void scanWallpapersWithPermission() {
        String perm = (Build.VERSION.SDK_INT >= 33)
                ? "android.permission.READ_MEDIA_IMAGES"
                : Manifest.permission.READ_EXTERNAL_STORAGE;

        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_STORAGE_PERM);
        } else {
            showScannedWallpapersDialog();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE_PERM) {
            showScannedWallpapersDialog();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_WALLPAPER && resultCode == RESULT_OK && data != null && data.getData() != null) {
            if (saveWallpaperFromUri(data.getData())) {
                applyWallpaper();
                Toast.makeText(this, "Wallpaper updated!", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Could not load selected image.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showScannedWallpapersDialog() {
        List<File> found = new ArrayList<>();
        List<File> dirs = new ArrayList<>();

        File appExt = getExternalFilesDir(null);
        if (appExt != null) dirs.add(appExt);
        dirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
        dirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES));
        dirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM));

        File storageRoot = new File("/storage");
        File[] mounts = storageRoot.listFiles();
        if (mounts != null) {
            for (File m : mounts) {
                String name = m.getName();
                if (m.isDirectory() && !name.equals("emulated") && !name.equals("self")) {
                    dirs.add(m);
                    dirs.add(new File(m, "Download"));
                    dirs.add(new File(m, "Pictures"));
                    dirs.add(new File(m, "Wallpapers"));
                }
            }
        }

        for (File dir : dirs) {
            collectImages(dir, found, 40);
        }

        if (found.isEmpty()) {
            String appPath = (appExt != null) ? appExt.getAbsolutePath() : "/sdcard/Download";
            Toast.makeText(this,
                    "No images found. Put a JPG/PNG in TV Downloads, USB root, or push to: " + appPath,
                    Toast.LENGTH_LONG).show();
            return;
        }

        String[] names = new String[found.size()];
        for (int i = 0; i < found.size(); i++) {
            File f = found.get(i);
            String parentName = (f.getParentFile() != null) ? f.getParentFile().getName() : "";
            names[i] = f.getName() + "  (" + parentName + ")";
        }

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Select Wallpaper (" + found.size() + " found)")
                .setItems(names, (dialog, which) -> {
                    if (saveWallpaperFromFile(found.get(which))) {
                        applyWallpaper();
                        Toast.makeText(this, "Wallpaper applied!", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Failed to apply image.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void collectImages(File dir, List<File> out, int limit) {
        if (dir == null || !dir.exists() || !dir.isDirectory() || out.size() >= limit) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (out.size() >= limit) break;
            if (f.isFile()) {
                String low = f.getName().toLowerCase(Locale.US);
                if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp")) {
                    out.add(f);
                }
            }
        }
    }

    private boolean saveWallpaperFromFile(File src) {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(new File(getFilesDir(), CUSTOM_WALLPAPER_FILE))) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean saveWallpaperFromUri(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(new File(getFilesDir(), CUSTOM_WALLPAPER_FILE))) {
            if (in == null) return false;
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // --- Search Overlay ---
    private void openSearchOverlay() {
        cancelPendingStartup();
        if (editMode) toggleEditMode();
        refreshInstalledApps();
        searchInput.setText("");
        renderSearchResults("");
        mainLayout.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        pickerOverlay.setVisibility(View.GONE);
        searchOverlay.setVisibility(View.VISIBLE);
        searchInput.requestFocus();
    }

    private void renderSearchResults(String query) {
        searchGrid.removeAllViews();
        String q = query.trim().toLowerCase(Locale.US);
        for (AppEntry app : allAppsList) {
            if (q.isEmpty() || app.label.toLowerCase(Locale.US).contains(q)) {
                LinearLayout tile = createTvTile(app, false, false, null);
                tile.setOnClickListener(v -> {
                    closeOverlays();
                    launchApp(app);
                });
                searchGrid.addView(tile);
            }
        }
    }

    private void triggerSystemSearch() {
        cancelPendingStartup();
        try {
            startActivity(new Intent(Intent.ACTION_ASSIST));
            return;
        } catch (Exception ignored) {}
        try {
            startActivity(new Intent("android.search.action.GLOBAL_SEARCH"));
            return;
        } catch (Exception ignored) {}
        Toast.makeText(this, "Voice search assistant is not installed—type above to search apps.", Toast.LENGTH_SHORT).show();
    }

    // --- Edit Mode & Overlays ---
    private void toggleEditMode() {
        cancelPendingStartup();
        editMode = !editMode;
        editBanner.setVisibility(editMode ? View.VISIBLE : View.GONE);
        editBtn.setText(editMode ? "✓" : "✎");
        editBtn.setBackground(makeGlassSelector(
                editMode ? "#99D97706" : "#660E1525",
                editMode ? "#CCF59E0B" : "#B3FFFFFF",
                editMode ? "#FBBF24" : "#40FFFFFF",
                "#FDE68A", 20));
        renderAllSections(false);
    }

    private void openPickerOverlay() {
        cancelPendingStartup();
        refreshInstalledApps();
        renderPickerGrid();
        mainLayout.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        searchOverlay.setVisibility(View.GONE);
        pickerOverlay.setVisibility(View.VISIBLE);
        if (pickerGrid.getChildCount() > 0) {
            pickerGrid.getChildAt(0).requestFocus();
        }
    }

    private void closeOverlays() {
        pickerOverlay.setVisibility(View.GONE);
        searchOverlay.setVisibility(View.GONE);
        mainLayout.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        renderAllSections(true);
    }

    private void renderAllSections(boolean focusFirstDock) {
        dockGrid.removeAllViews();
        allAppsGrid.removeAllViews();

        if (dockPackages.isEmpty()) {
            TextView emptyDock = createControlPill("+ Add Favorite Apps to Dock", "#660EA5E9", "#B338BDF8", "#FFFFFF");
            emptyDock.setOnClickListener(v -> openPickerOverlay());
            dockGrid.addView(emptyDock);
        } else {
            for (int i = 0; i < dockPackages.size(); i++) {
                String pkg = dockPackages.get(i);
                AppEntry app = installedMap.get(pkg);
                if (app != null) {
                    boolean isFirstRow = (i < GRID_COLUMNS);
                    dockGrid.addView(createTvTile(app, true, isFirstRow, editMode ? "✎ Edit" : null));
                }
            }
        }

        int remainingCount = 0;
        for (AppEntry app : allAppsList) {
            if (!dockPackages.contains(app.pkg)) {
                allAppsGrid.addView(createTvTile(app, false, false, null));
                remainingCount++;
            }
        }
        allAppsHeader.setVisibility(remainingCount > 0 ? View.VISIBLE : View.GONE);
        allAppsGrid.setVisibility(remainingCount > 0 ? View.VISIBLE : View.GONE);

        if (focusFirstDock && dockGrid.getChildCount() > 0) {
            mainScroll.smoothScrollTo(0, 0);
            dockGrid.getChildAt(0).requestFocus();
        }
    }

    private void renderPickerGrid() {
        pickerGrid.removeAllViews();
        for (AppEntry app : allAppsList) {
            boolean inDock = dockPackages.contains(app.pkg);
            LinearLayout tile = createTvTile(app, false, false, inDock ? "★ In Dock" : "+ Add");
            tile.setOnClickListener(v -> {
                int focusIdx = pickerGrid.indexOfChild(v);
                toggleDockPin(app.pkg, app.label);
                renderPickerGrid();
                if (focusIdx >= 0 && focusIdx < pickerGrid.getChildCount()) {
                    pickerGrid.getChildAt(focusIdx).requestFocus();
                }
            });
            tile.setOnLongClickListener(null);
            pickerGrid.addView(tile);
        }
    }

    private LinearLayout createTvTile(AppEntry app, boolean inDock, boolean isTopDockRow, String badgeText) {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setGravity(Gravity.CENTER_HORIZONTAL);
        wrapper.setFocusable(true);
        wrapper.setFocusableInTouchMode(true);
        wrapper.setClipChildren(false);
        wrapper.setClipToPadding(false);

        GridLayout.LayoutParams wp = new GridLayout.LayoutParams();
        wp.width = tileWidthPx;
        wp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        wp.setMargins(tileMarginPx, dp(6), tileMarginPx, dp(8));
        wrapper.setLayoutParams(wp);

        FrameLayout card = new FrameLayout(this);
        card.setLayoutParams(new LinearLayout.LayoutParams(tileWidthPx, cardHeightPx));
        card.setElevation(dp(4));
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(15));
            }
        });
        card.setClipToOutline(true);

        if (app.banner != null) {
            ImageView bannerImg = new ImageView(this);
            bannerImg.setImageDrawable(app.banner);
            bannerImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bannerImg.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            card.addView(bannerImg);
        } else {
            GradientDrawable glassCard = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{Color.parseColor("#B31E293B"), Color.parseColor("#CC0F172A")}
            );
            card.setBackground(glassCard);

            ImageView iconImg = new ImageView(this);
            iconImg.setImageDrawable(app.icon);
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(dp(46), dp(46));
            ip.gravity = Gravity.CENTER;
            iconImg.setLayoutParams(ip);
            card.addView(iconImg);
        }

        if (badgeText != null) {
            TextView badge = new TextView(this);
            badge.setText(badgeText);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            boolean isEditBadge = badgeText.startsWith("✎");
            boolean isStarBadge = badgeText.startsWith("★");
            String pillBg = isEditBadge ? "#D9D97706" : (isStarBadge ? "#D90284C7" : "#B31E293B");
            badge.setBackground(makeGlassPanel(pillBg, "#66FFFFFF", 10));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.gravity = Gravity.TOP | Gravity.END;
            bp.setMargins(0, dp(6), dp(6), 0);
            badge.setLayoutParams(bp);
            card.addView(badge);
        }

        View focusRim = new View(this);
        focusRim.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        GradientDrawable normalRim = new GradientDrawable();
        normalRim.setColor(Color.TRANSPARENT);
        normalRim.setCornerRadius(dp(15));
        normalRim.setStroke(dp(1), Color.parseColor(editMode && inDock ? "#B3FBBF24" : "#38FFFFFF"));

        GradientDrawable focusedRim = new GradientDrawable();
        focusedRim.setColor(Color.parseColor("#1AFFFFFF"));
        focusedRim.setCornerRadius(dp(15));
        focusedRim.setStroke(dp(3), Color.parseColor(editMode && inDock ? "#FDE047" : "#F2FFFFFF"));

        focusRim.setBackground(normalRim);
        card.addView(focusRim);
        wrapper.addView(card);

        TextView label = new TextView(this);
        label.setText(app.label);
        label.setTextColor(Color.parseColor("#B3FFFFFF"));
        label.setTextSize(13);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setShadowLayer(4f, 0f, 2f, Color.parseColor("#CC000000"));
        label.setPadding(dp(4), dp(7), dp(4), 0);
        wrapper.addView(label);

        wrapper.setOnFocusChangeListener((v, hasFocus) -> {
            focusRim.setBackground(hasFocus ? focusedRim : normalRim);
            label.setTextColor(hasFocus ? Color.WHITE : Color.parseColor("#B3FFFFFF"));
            card.setElevation(hasFocus ? dp(14) : dp(4));
            v.animate()
                    .scaleX(hasFocus ? 1.08f : 1.0f)
                    .scaleY(hasFocus ? 1.08f : 1.0f)
                    .setDuration(120)
                    .start();
            if (hasFocus && isTopDockRow) {
                mainScroll.smoothScrollTo(0, 0);
            }
        });

        wrapper.setOnClickListener(v -> {
            if (editMode && inDock) {
                showAppOptionsDialog(app, true);
            } else {
                launchApp(app);
            }
        });

        wrapper.setOnLongClickListener(v -> {
            showAppOptionsDialog(app, inDock);
            return true;
        });

        return wrapper;
    }

    private void showAppOptionsDialog(AppEntry app, boolean inDock) {
        List<String> options = new ArrayList<>();
        int idx = dockPackages.indexOf(app.pkg);

        if (inDock && idx >= 0) {
            if (idx > 0) options.add("⬅  Move Left in Dock");
            if (idx < dockPackages.size() - 1) options.add("➡  Move Right in Dock");
            options.add("⬇  Remove from Top Dock");
        } else {
            options.add("⬆  Pin to Top Dock");
        }
        options.add("ℹ  App Info / Force Stop");
        options.add("Cancel");

        String[] items = options.toArray(new String[0]);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(app.label)
                .setItems(items, (dialog, which) -> {
                    String choice = items[which];
                    if (choice.startsWith("⬅") && idx > 0) {
                        Collections.swap(dockPackages, idx, idx - 1);
                        saveDockPackages();
                        renderAllSections(false);
                        if (idx - 1 < dockGrid.getChildCount()) {
                            dockGrid.getChildAt(idx - 1).requestFocus();
                        }
                    } else if (choice.startsWith("➡") && idx >= 0 && idx < dockPackages.size() - 1) {
                        Collections.swap(dockPackages, idx, idx + 1);
                        saveDockPackages();
                        renderAllSections(false);
                        if (idx + 1 < dockGrid.getChildCount()) {
                            dockGrid.getChildAt(idx + 1).requestFocus();
                        }
                    } else if (choice.startsWith("⬇") && idx >= 0) {
                        dockPackages.remove(idx);
                        saveDockPackages();
                        Toast.makeText(this, "Moved " + app.label + " out of Dock", Toast.LENGTH_SHORT).show();
                        renderAllSections(true);
                    } else if (choice.startsWith("⬆")) {
                        if (!dockPackages.contains(app.pkg)) {
                            dockPackages.add(app.pkg);
                            saveDockPackages();
                            Toast.makeText(this, "Pinned " + app.label + " to Top Dock", Toast.LENGTH_SHORT).show();
                            renderAllSections(true);
                        }
                    } else if (choice.startsWith("ℹ")) {
                        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        i.setData(Uri.fromParts("package", app.pkg, null));
                        openSafeIntent(i);
                    }
                })
                .show();
    }

    private void toggleDockPin(String pkg, String label) {
        if (dockPackages.contains(pkg)) {
            dockPackages.remove(pkg);
            Toast.makeText(this, "Removed " + label + " from Dock", Toast.LENGTH_SHORT).show();
        } else {
            dockPackages.add(pkg);
            Toast.makeText(this, "Pinned " + label + " to Dock", Toast.LENGTH_SHORT).show();
        }
        saveDockPackages();
    }

    private void loadDockPackages() {
        dockPackages.clear();
        if (!prefs.contains(KEY_DOCK)) {
            for (String fav : DEFAULT_DOCK_APPS) {
                if (installedMap.containsKey(fav) && dockPackages.size() < GRID_COLUMNS) {
                    dockPackages.add(fav);
                }
            }
            for (AppEntry app : allAppsList) {
                if (dockPackages.size() >= GRID_COLUMNS) break;
                if (!dockPackages.contains(app.pkg)) {
                    dockPackages.add(app.pkg);
                }
            }
            saveDockPackages();
            return;
        }
        String saved = prefs.getString(KEY_DOCK, "");
        if (!TextUtils.isEmpty(saved)) {
            for (String pkg : saved.split(",")) {
                if (!TextUtils.isEmpty(pkg) && installedMap.containsKey(pkg) && !dockPackages.contains(pkg)) {
                    dockPackages.add(pkg);
                }
            }
        }
    }

    private void pruneMissingDockApps() {
        boolean changed = false;
        for (int i = dockPackages.size() - 1; i >= 0; i--) {
            if (!installedMap.containsKey(dockPackages.get(i))) {
                dockPackages.remove(i);
                changed = true;
            }
        }
        if (changed) saveDockPackages();
    }

    private void saveDockPackages() {
        prefs.edit().putString(KEY_DOCK, TextUtils.join(",", dockPackages)).apply();
    }

    private boolean refreshInstalledApps() {
        PackageManager pm = getPackageManager();
        Map<String, AppEntry> freshMap = new HashMap<>();
        String myPkg = getPackageName();

        Intent tvIntent = new Intent(Intent.ACTION_MAIN, null);
        tvIntent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(tvIntent, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (!pkg.equals(myPkg)) {
                Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (launch != null) {
                    Drawable banner = loadBannerSafe(pm, ri, pkg);
                    freshMap.put(pkg, new AppEntry(pkg, ri.loadLabel(pm).toString(), ri.loadIcon(pm), banner, launch));
                }
            }
        }

        Intent stdIntent = new Intent(Intent.ACTION_MAIN, null);
        stdIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(stdIntent, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (!pkg.equals(myPkg) && !freshMap.containsKey(pkg)) {
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    Drawable banner = loadBannerSafe(pm, ri, pkg);
                    freshMap.put(pkg, new AppEntry(pkg, ri.loadLabel(pm).toString(), ri.loadIcon(pm), banner, launch));
                }
            }
        }

        List<AppEntry> sorted = new ArrayList<>(freshMap.values());
        Collections.sort(sorted, (a, b) -> a.label.compareToIgnoreCase(b.label));

        StringBuilder sig = new StringBuilder();
        for (AppEntry app : sorted) {
            sig.append(app.pkg).append('|');
        }
        String newSig = sig.toString();
        if (newSig.equals(lastInstalledSig)) {
            return false;
        }
        lastInstalledSig = newSig;
        installedMap.clear();
        installedMap.putAll(freshMap);
        allAppsList.clear();
        allAppsList.addAll(sorted);
        return true;
    }

    private Drawable loadBannerSafe(PackageManager pm, ResolveInfo ri, String pkg) {
        try {
            Drawable banner = ri.activityInfo.loadBanner(pm);
            if (banner != null) return banner;
        } catch (Exception ignored) {}
        try {
            return pm.getApplicationBanner(pkg);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void updateStatusAndWifi() {
        SimpleDateFormat sdf = new SimpleDateFormat("hh:mm a", Locale.getDefault());
        if (showStats) {
            statusPillView.setText(sdf.format(new Date())
                    + "  •  RAM " + getFreeRamMb() + " MB"
                    + "  •  " + getFreeStorageGb() + " Free");
        } else {
            SimpleDateFormat fullFmt = new SimpleDateFormat("hh:mm a  •  EEE, d MMM", Locale.getDefault());
            statusPillView.setText(fullFmt.format(new Date()));
        }

        boolean online = isNetworkConnected();
        wifiBtn.setText(online ? "📶 Wi-Fi" : "📶 Off");
        wifiBtn.setBackground(makeGlassSelector(
                online ? "#660E1525" : "#667F1D1D",
                "#B3FFFFFF",
                online ? "#4D34D399" : "#80F87171",
                "#FFFFFF", 20));
    }

    private long getFreeRamMb() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem / (1024L * 1024L);
    }

    private String getFreeStorageGb() {
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            double gb = stat.getAvailableBytes() / (1024.0 * 1024.0 * 1024.0);
            return String.format(Locale.US, "%.1f GB", gb);
        } catch (Exception e) {
            return "--";
        }
    }

    private void boostMemory() {
        cancelPendingStartup();
        long before = getFreeRamMb();
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> packages = pm.getInstalledApplications(0);
        String myPkg = getPackageName();
        int count = 0;

        for (ApplicationInfo pkg : packages) {
            if (!pkg.packageName.equals(myPkg)) {
                try {
                    am.killBackgroundProcesses(pkg.packageName);
                    count++;
                } catch (Exception ignored) {}
            }
        }

        int finalCount = count;
        handler.postDelayed(() -> {
            long after = getFreeRamMb();
            long gained = Math.max(0, after - before);
            updateStatusAndWifi();
            Toast.makeText(this,
                    "Boosted! Checked " + finalCount + " apps • Free RAM: " + after + " MB (+" + gained + " MB)",
                    Toast.LENGTH_LONG).show();
        }, 600);
    }

    private void launchApp(AppEntry app) {
        cancelPendingStartup();
        try {
            startActivity(app.launchIntent);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open " + app.label, Toast.LENGTH_SHORT).show();
        }
    }

    private void openSafeIntent(Intent intent) {
        cancelPendingStartup();
        try {
            startActivity(intent);
        } catch (Exception ignored) {}
    }

    private TextView createControlPill(String label, String normalHex, String focusHex, String focusBorderHex) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(12);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setSingleLine(true);
        btn.setPadding(dp(11), dp(8), dp(11), dp(8));
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setBackground(makeGlassSelector(normalHex, focusHex, "#40FFFFFF", focusBorderHex, 20));
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && focusHex.equals("#B3FFFFFF")) {
                btn.setTextColor(Color.parseColor("#090D16"));
            } else {
                btn.setTextColor(Color.WHITE);
            }
            v.animate().scaleX(hasFocus ? 1.07f : 1.0f).scaleY(hasFocus ? 1.07f : 1.0f).setDuration(100).start();
        });
        return btn;
    }

    private View makeSpacer(int widthDp) {
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(widthDp), dp(1)));
        return spacer;
    }

    private Bitmap decodeSampledResource(int resId, int reqWidth, int reqHeight) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeResource(getResources(), resId, opts);
        opts.inSampleSize = calcInSampleSize(opts, reqWidth, reqHeight);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeResource(getResources(), resId, opts);
    }

    private Bitmap decodeSampledFile(String path, int reqWidth, int reqHeight) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        opts.inSampleSize = calcInSampleSize(opts, reqWidth, reqHeight);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(path, opts);
    }

    private int calcInSampleSize(BitmapFactory.Options opts, int reqWidth, int reqHeight) {
        int inSampleSize = 1;
        if (opts.outHeight > reqHeight || opts.outWidth > reqWidth) {
            int halfHeight = opts.outHeight / 2;
            int halfWidth = opts.outWidth / 2;
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return inSampleSize;
    }

    private GradientDrawable makeGlassPanel(String fillHex, String borderHex, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(fillHex));
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), Color.parseColor(borderHex));
        return d;
    }

    private StateListDrawable makeGlassSelector(String normalHex, String focusHex,
                                                String normalBorderHex, String focusBorderHex, int radiusDp) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.parseColor(normalHex));
        normal.setCornerRadius(dp(radiusDp));
        normal.setStroke(dp(1), Color.parseColor(normalBorderHex));

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.parseColor(focusHex));
        focused.setCornerRadius(dp(radiusDp));
        focused.setStroke(dp(2), Color.parseColor(focusBorderHex));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static class AppEntry {
        final String pkg;
        final String label;
        final Drawable icon;
        final Drawable banner;
        final Intent launchIntent;

        AppEntry(String pkg, String label, Drawable icon, Drawable banner, Intent launchIntent) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
            this.banner = banner;
            this.launchIntent = launchIntent;
        }
    }
}
