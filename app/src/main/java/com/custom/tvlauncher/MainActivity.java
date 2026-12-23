package com.custom.tvlauncher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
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
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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
    private static final String PREFS_NAME = "tvos_launcher_prefs";
    private static final String KEY_DOCK = "dock_packages";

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
    private LinearLayout mainLayout;
    private LinearLayout editBanner;
    private ScrollView mainScroll;
    private LinearLayout dockContainer;
    private GridLayout dockGrid;
    private TextView allAppsHeader;
    private GridLayout allAppsGrid;

    private TextView statusPillView;
    private TextView editBtn;

    private LinearLayout pickerOverlay;
    private GridLayout pickerGrid;

    private int tileWidthPx;
    private int cardHeightPx;
    private int tileMarginPx;
    private boolean editMode = false;
    private String lastInstalledSig = "";

    private final Map<String, AppEntry> installedMap = new HashMap<>();
    private final List<AppEntry> allAppsList = new ArrayList<>();
    private final List<String> dockPackages = new ArrayList<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clockTicker = new Runnable() {
        @Override
        public void run() {
            updateStatusPill();
            handler.postDelayed(this, 5000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int padH = dp(32);
        int scrollPadH = dp(8);
        int dockPadH = dp(14);
        tileMarginPx = dp(8);

        int availW = Math.max(dp(600), dm.widthPixels - (padH * 2) - (scrollPadH * 2) - (dockPadH * 2));
        tileWidthPx = (availW / GRID_COLUMNS) - (tileMarginPx * 2);
        cardHeightPx = Math.round(tileWidthPx * 0.58f);

        FrameLayout rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(Color.parseColor("#06080F"));

        // 1. Full-bleed Iron Man Wallpaper
        int bgId = getResources().getIdentifier("bg_ironman", "drawable", getPackageName());
        if (bgId != 0) {
            ImageView bg = new ImageView(this);
            Bitmap bmp = decodeSampledBitmap(bgId, dm.widthPixels, dm.heightPixels);
            if (bmp != null) {
                bg.setImageBitmap(bmp);
            }
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            rootFrame.addView(bg);
        }

        // 2. Subtle tvOS Vignette (keeps Iron Man crystal clear in the center)
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.parseColor("#8C050810"),
                        Color.parseColor("#14050810"),
                        Color.parseColor("#4D050810"),
                        Color.parseColor("#CC050810")
                }
        ));
        scrim.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootFrame.addView(scrim);

        // 3. Main Foreground Layout
        mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setPadding(padH, dp(18), padH, dp(12));
        mainLayout.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Slim Floating Apple TV Control Center Strip (never overlaps scrolling apps)
        LinearLayout topStrip = new LinearLayout(this);
        topStrip.setOrientation(LinearLayout.HORIZONTAL);
        topStrip.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topParams.setMargins(dp(8), 0, dp(8), dp(8));
        topStrip.setLayoutParams(topParams);

        // Left: Minimal Floating Clock + Free RAM Pill
        statusPillView = new TextView(this);
        statusPillView.setTextColor(Color.WHITE);
        statusPillView.setTextSize(14);
        statusPillView.setTypeface(Typeface.DEFAULT_BOLD);
        statusPillView.setPadding(dp(16), dp(9), dp(16), dp(9));
        statusPillView.setBackground(makeGlassPanel("#660E1525", "#40FFFFFF", 22));
        topStrip.addView(statusPillView);

        View flexSpacer = new View(this);
        flexSpacer.setLayoutParams(new LinearLayout.LayoutParams(0, dp(1), 1f));
        topStrip.addView(flexSpacer);

        // Right: Floating tvOS Control Pills
        TextView boostBtn = createControlPill("⚡ Boost", "#660EA5E9", "#B338BDF8", "#E0F2FE");
        boostBtn.setOnClickListener(v -> boostMemory());
        boostBtn.setOnLongClickListener(v -> {
            openSafeIntent(new Intent(Settings.ACTION_APPLICATION_SETTINGS));
            return true;
        });
        topStrip.addView(boostBtn);
        topStrip.addView(makeSpacer(8));

        TextView addBtn = createControlPill("+ Dock", "#660E1525", "#99FFFFFF", "#FFFFFF");
        addBtn.setOnClickListener(v -> openPickerOverlay());
        topStrip.addView(addBtn);
        topStrip.addView(makeSpacer(8));

        editBtn = createControlPill("✎ Edit", "#660E1525", "#99FFFFFF", "#FDE68A");
        editBtn.setOnClickListener(v -> toggleEditMode());
        topStrip.addView(editBtn);
        topStrip.addView(makeSpacer(8));

        TextView settingsBtn = createControlPill("⚙", "#660E1525", "#99FFFFFF", "#FFFFFF");
        settingsBtn.setOnClickListener(v -> openSafeIntent(new Intent(Settings.ACTION_SETTINGS)));
        topStrip.addView(settingsBtn);

        mainLayout.addView(topStrip);

        // Edit Mode Indicator Bar
        editBanner = new LinearLayout(this);
        editBanner.setOrientation(LinearLayout.HORIZONTAL);
        editBanner.setGravity(Gravity.CENTER_VERTICAL);
        editBanner.setPadding(dp(16), dp(7), dp(16), dp(7));
        editBanner.setBackground(makeGlassPanel("#99451A03", "#B3FBBF24", 14));
        LinearLayout.LayoutParams ebParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebParams.setMargins(dp(8), 0, dp(8), dp(8));
        editBanner.setLayoutParams(ebParams);
        editBanner.setVisibility(View.GONE);

        TextView editHint = new TextView(this);
        editHint.setText("EDIT DOCK: Press OK on any app to Move Left, Move Right, or Remove  •  Press Back when done");
        editHint.setTextColor(Color.parseColor("#FEF3C7"));
        editHint.setTextSize(13);
        editHint.setTypeface(Typeface.DEFAULT_BOLD);
        editBanner.addView(editHint);
        mainLayout.addView(editBanner);

        // Strictly Clipped Apple TV Unified ScrollView (Hero + Floating Dock + All Apps)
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

        // Iron Man Hero Showcase Space (Top ~36% of screen height)
        View heroSpacer = new View(this);
        int heroHeight = Math.round(dm.heightPixels * 0.35f);
        heroSpacer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, heroHeight));
        scrollContent.addView(heroSpacer);

        // Iconic Apple TV Frosted Glass Dock
        dockContainer = new LinearLayout(this);
        dockContainer.setOrientation(LinearLayout.VERTICAL);
        dockContainer.setPadding(dockPadH, dp(16), dockPadH, dp(12));
        dockContainer.setClipChildren(false);
        dockContainer.setClipToPadding(false);
        dockContainer.setBackground(makeGlassPanel("#66121A2C", "#59FFFFFF", 26));

        dockGrid = new GridLayout(this);
        dockGrid.setColumnCount(GRID_COLUMNS);
        dockGrid.setClipChildren(false);
        dockGrid.setClipToPadding(false);
        dockContainer.addView(dockGrid);

        scrollContent.addView(dockContainer);

        // Subtle tvOS Divider Header for All Apps
        allAppsHeader = new TextView(this);
        allAppsHeader.setText("ALL APPS");
        allAppsHeader.setTextColor(Color.parseColor("#B3FFFFFF"));
        allAppsHeader.setTextSize(12);
        allAppsHeader.setTypeface(Typeface.DEFAULT_BOLD);
        allAppsHeader.setLetterSpacing(0.12f);
        allAppsHeader.setPadding(dockPadH + tileMarginPx, dp(26), 0, dp(10));
        scrollContent.addView(allAppsHeader);

        // Remaining Apps Grid (aligned directly under the Dock columns)
        allAppsGrid = new GridLayout(this);
        allAppsGrid.setColumnCount(GRID_COLUMNS);
        allAppsGrid.setPadding(dockPadH, 0, dockPadH, dp(16));
        allAppsGrid.setClipChildren(false);
        allAppsGrid.setClipToPadding(false);
        scrollContent.addView(allAppsGrid);

        mainScroll.addView(scrollContent);
        mainLayout.addView(mainScroll);
        rootFrame.addView(mainLayout);

        // 4. Add/Remove Dock Apps Picker Overlay
        pickerOverlay = buildPickerOverlay(padH, scrollPadH + dockPadH);
        pickerOverlay.setVisibility(View.GONE);
        rootFrame.addView(pickerOverlay);

        setContentView(rootFrame);

        refreshInstalledApps();
        loadDockPackages();
        renderAllSections(true);
        updateStatusPill();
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
        hp.setMargins(dp(8), 0, dp(8), dp(14));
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
        doneBtn.setOnClickListener(v -> closePickerOverlay());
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

    @Override
    protected void onResume() {
        super.onResume();
        if (refreshInstalledApps()) {
            pruneMissingDockApps();
            renderAllSections(false);
        }
        handler.post(clockTicker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clockTicker);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (pickerOverlay.getVisibility() == View.VISIBLE) {
            closePickerOverlay();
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

    private void toggleEditMode() {
        editMode = !editMode;
        editBanner.setVisibility(editMode ? View.VISIBLE : View.GONE);
        editBtn.setText(editMode ? "✓ Done" : "✎ Edit");
        editBtn.setBackground(makeGlassSelector(
                editMode ? "#99D97706" : "#660E1525",
                editMode ? "#CCF59E0B" : "#99FFFFFF",
                editMode ? "#FBBF24" : "#40FFFFFF",
                "#FDE68A", 20));
        renderAllSections(false);
    }

    private void openPickerOverlay() {
        refreshInstalledApps();
        renderPickerGrid();
        mainLayout.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        pickerOverlay.setVisibility(View.VISIBLE);
        if (pickerGrid.getChildCount() > 0) {
            pickerGrid.getChildAt(0).requestFocus();
        }
    }

    private void closePickerOverlay() {
        pickerOverlay.setVisibility(View.GONE);
        mainLayout.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        renderAllSections(true);
    }

    private void renderAllSections(boolean focusFirstDock) {
        dockGrid.removeAllViews();
        allAppsGrid.removeAllViews();

        // Render Dock Apps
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

        // Render Remaining Apps below the Dock (no duplicates, just like real Apple TV)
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

        // Rounded Widescreen Apple TV Card
        FrameLayout card = new FrameLayout(this);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(tileWidthPx, cardHeightPx);
        card.setLayoutParams(cp);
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
            // Frosted Glass Fallback for Apps without TV Banner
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

        // Optional status badge pill (for Edit Mode or Picker)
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

        // Specular tvOS Glass Border / Focus Rim Overlay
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

        // Clean Apple TV Label Floating Underneath the Card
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

    private void updateStatusPill() {
        SimpleDateFormat sdf = new SimpleDateFormat("hh:mm a  •  EEE, d MMM", Locale.getDefault());
        statusPillView.setText(sdf.format(new Date()) + "  •  RAM: " + getFreeRamMb() + " MB");
    }

    private long getFreeRamMb() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem / (1024L * 1024L);
    }

    private void boostMemory() {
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
            updateStatusPill();
            Toast.makeText(this,
                    "Boosted! Checked " + finalCount + " apps • Free RAM: " + after + " MB (+" + gained + " MB)",
                    Toast.LENGTH_LONG).show();
        }, 600);
    }

    private void launchApp(AppEntry app) {
        try {
            startActivity(app.launchIntent);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open " + app.label, Toast.LENGTH_SHORT).show();
        }
    }

    private void openSafeIntent(Intent intent) {
        try {
            startActivity(intent);
        } catch (Exception ignored) {}
    }

    private TextView createControlPill(String label, String normalHex, String focusHex, String focusBorderHex) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setPadding(dp(15), dp(9), dp(15), dp(9));
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setBackground(makeGlassSelector(normalHex, focusHex, "#40FFFFFF", focusBorderHex, 20));
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && focusHex.equals("#99FFFFFF")) {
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

    private Bitmap decodeSampledBitmap(int resId, int reqWidth, int reqHeight) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeResource(getResources(), resId, opts);
        int inSampleSize = 1;
        if (opts.outHeight > reqHeight || opts.outWidth > reqWidth) {
            int halfHeight = opts.outHeight / 2;
            int halfWidth = opts.outWidth / 2;
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = inSampleSize;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeResource(getResources(), resId, opts);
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
