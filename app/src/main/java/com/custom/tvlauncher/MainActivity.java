package com.custom.tvlauncher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {

    private static final int GRID_COLUMNS = 5;

    private TextView clockView;
    private TextView ramView;
    private GridLayout appGrid;
    private int tileWidthPx;
    private int tileMarginPx;
    private String lastAppsSignature = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clockTicker = new Runnable() {
        @Override
        public void run() {
            updateClockAndRam();
            handler.postDelayed(this, 5000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int padH = dp(36);
        tileMarginPx = dp(8);
        int availW = Math.max(dp(600), dm.widthPixels - (padH * 2));
        tileWidthPx = (availW / GRID_COLUMNS) - (tileMarginPx * 2);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.parseColor("#090C12"));

        // 1. Iron Man Wallpaper (safely downsampled to TV screen size)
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
            frame.addView(bg);
        }

        // 2. Subtle Dark Scrim for readability
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#99080C14"), Color.parseColor("#66080C14"), Color.parseColor("#B3080C14")}
        ));
        scrim.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(scrim);

        // 3. Foreground Layout
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(padH, dp(26), padH, dp(26));
        root.setClipChildren(false);
        root.setClipToPadding(false);

        // Liquid Glass Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(22), dp(14), dp(22), dp(14));
        topBar.setClipChildren(false);
        topBar.setBackground(makeGlassPanel("#59121926", "#4DFFFFFF", 20));
        LinearLayout.LayoutParams topBarParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topBarParams.setMargins(0, 0, 0, dp(20));
        topBar.setLayoutParams(topBarParams);

        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clockView = new TextView(this);
        clockView.setTextColor(Color.WHITE);
        clockView.setTextSize(28);
        clockView.setTypeface(Typeface.DEFAULT_BOLD);
        infoCol.addView(clockView);

        ramView = new TextView(this);
        ramView.setTextColor(Color.parseColor("#CBD5E1"));
        ramView.setTextSize(14);
        infoCol.addView(ramView);

        topBar.addView(infoCol);

        // Boost Speed Button (Click = Boost RAM, Long-Press = Apps Manager)
        TextView boostBtn = createGlassButton("⚡ Boost Speed", "#4D0EA5E9", "#8C38BDF8", "#7DD3FC");
        boostBtn.setOnClickListener(v -> boostMemory());
        boostBtn.setOnLongClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_SETTINGS));
            } catch (Exception ignored) {}
            return true;
        });
        topBar.addView(boostBtn);

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(14), dp(1)));
        topBar.addView(spacer);

        // Settings Button
        TextView settingsBtn = createGlassButton("⚙ Settings", "#40FFFFFF", "#66FFFFFF", "#E2E8F0");
        settingsBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {}
        });
        topBar.addView(settingsBtn);

        root.addView(topBar);

        // Scrollable Liquid Glass App Grid
        ScrollView scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setClipChildren(false);
        scrollView.setClipToPadding(false);
        scrollView.setPadding(0, dp(6), 0, dp(16));

        appGrid = new GridLayout(this);
        appGrid.setColumnCount(GRID_COLUMNS);
        appGrid.setClipChildren(false);
        appGrid.setClipToPadding(false);

        scrollView.addView(appGrid);
        root.addView(scrollView);
        frame.addView(root);
        setContentView(frame);

        populateGrid();
        updateClockAndRam();
    }

    @Override
    protected void onResume() {
        super.onResume();
        populateGrid();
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
        if (appGrid != null && appGrid.getChildCount() > 0) {
            appGrid.getChildAt(0).requestFocus();
        }
    }

    private void populateGrid() {
        List<AppEntry> apps = loadApps();
        StringBuilder sig = new StringBuilder();
        for (AppEntry app : apps) {
            sig.append(app.pkg).append('|');
        }
        String currentSig = sig.toString();
        if (currentSig.equals(lastAppsSignature)) {
            return;
        }
        lastAppsSignature = currentSig;
        appGrid.removeAllViews();
        for (AppEntry app : apps) {
            appGrid.addView(createAppTile(app));
        }
        if (appGrid.getChildCount() > 0) {
            appGrid.getChildAt(0).requestFocus();
        }
    }

    private void updateClockAndRam() {
        SimpleDateFormat sdf = new SimpleDateFormat("hh:mm a  •  EEE, d MMM", Locale.getDefault());
        clockView.setText(sdf.format(new Date()));
        ramView.setText("Free RAM: " + getFreeRamMb() + " MB");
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
            updateClockAndRam();
            Toast.makeText(this,
                    "Boosted! Checked " + finalCount + " apps • Free RAM: " + after + " MB (+" + gained + " MB)",
                    Toast.LENGTH_LONG).show();
        }, 600);
    }

    private TextView createGlassButton(String label, String normalHex, String focusHex, String glowBorderHex) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(15);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setPadding(dp(20), dp(12), dp(20), dp(12));
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setBackground(makeGlassSelector(normalHex, focusHex, "#4DFFFFFF", glowBorderHex, 14));
        btn.setOnFocusChangeListener((v, hasFocus) ->
                v.animate().scaleX(hasFocus ? 1.07f : 1.0f).scaleY(hasFocus ? 1.07f : 1.0f).setDuration(110).start());
        return btn;
    }

    private LinearLayout createAppTile(AppEntry app) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(12), dp(14), dp(12), dp(14));
        tile.setFocusable(true);
        tile.setFocusableInTouchMode(true);
        tile.setBackground(makeGlassSelector("#59111827", "#801E293B", "#40FFFFFF", "#38BDF8", 18));

        GridLayout.LayoutParams params = new GridLayout.LayoutParams();
        params.width = tileWidthPx;
        params.height = dp(122);
        params.setMargins(tileMarginPx, tileMarginPx, tileMarginPx, tileMarginPx);
        tile.setLayoutParams(params);

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(app.icon);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(50), dp(50)));
        tile.addView(icon);

        TextView label = new TextView(this);
        label.setText(app.label);
        label.setTextColor(Color.WHITE);
        label.setTextSize(14);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(10), 0, 0);
        tile.addView(label);

        tile.setOnFocusChangeListener((v, hasFocus) ->
                v.animate().scaleX(hasFocus ? 1.07f : 1.0f).scaleY(hasFocus ? 1.07f : 1.0f).setDuration(110).start());

        tile.setOnClickListener(v -> {
            try {
                startActivity(app.launchIntent);
            } catch (Exception e) {
                Toast.makeText(this, "Could not open " + app.label, Toast.LENGTH_SHORT).show();
            }
        });

        return tile;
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

    private StateListDrawable makeGlassSelector(String normalHex, String focusHex, String normalBorderHex, String focusBorderHex, int radiusDp) {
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

    private List<AppEntry> loadApps() {
        PackageManager pm = getPackageManager();
        Map<String, AppEntry> map = new HashMap<>();
        String myPkg = getPackageName();

        Intent tvIntent = new Intent(Intent.ACTION_MAIN, null);
        tvIntent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(tvIntent, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (!pkg.equals(myPkg)) {
                Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (launch != null) {
                    map.put(pkg, new AppEntry(pkg, ri.loadLabel(pm).toString(), ri.loadIcon(pm), launch));
                }
            }
        }

        Intent stdIntent = new Intent(Intent.ACTION_MAIN, null);
        stdIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(stdIntent, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (!pkg.equals(myPkg) && !map.containsKey(pkg)) {
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    map.put(pkg, new AppEntry(pkg, ri.loadLabel(pm).toString(), ri.loadIcon(pm), launch));
                }
            }
        }

        List<AppEntry> list = new ArrayList<>(map.values());
        Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return list;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static class AppEntry {
        final String pkg;
        final String label;
        final Drawable icon;
        final Intent launchIntent;

        AppEntry(String pkg, String label, Drawable icon, Intent launchIntent) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
            this.launchIntent = launchIntent;
        }
    }
}