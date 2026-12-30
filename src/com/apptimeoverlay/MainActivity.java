package com.apptimeoverlay;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    private TextView statusView;
    private LinearLayout listView;
    private Button startBtn, stopBtn;
    private UsageTracker tracker;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tracker = new UsageTracker(this);
        buildUi();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(18));
        root.setBackgroundColor(0xFF121212);

        TextView title = tv("AppTime Widget", 26, Color.WHITE, true);
        root.addView(title);
        root.addView(tv("A small floating window that follows you into every app and shows how long you have used it today — so you see it live, not after 5 hours.", 14, 0xFFB0BEC5, false));

        statusView = tv("", 14, 0xFF69F0AE, false);
        statusView.setPadding(0, dp(14), 0, dp(10));
        root.addView(statusView);

        startBtn = btn("▶  START FLOATING WIDGET");
        startBtn.setOnClickListener(v -> startWidget());
        root.addView(startBtn);

        stopBtn = btn("■  STOP WIDGET");
        stopBtn.setOnClickListener(v -> {
            stopService(new Intent(this, OverlayService.class));
            Toast.makeText(this, "Widget stopped", Toast.LENGTH_SHORT).show();
            refresh();
        });
        root.addView(stopBtn);

        Button reset = btn("Reset today's counts");
        reset.setTextColor(0xFFFF8A65);
        reset.setOnClickListener(v -> {
            tracker.resetToday();
            Toast.makeText(this, "Today's counts cleared", Toast.LENGTH_SHORT).show();
            refresh();
        });
        root.addView(reset);

        TextView hint = tv("Permissions needed (one time):\n1) Display over other apps — the floating window\n2) Usage access — so it can see which app is open\n\nDrag the floating window anywhere. Tap it to come back here. It starts counting from when you start it, and keeps today's totals saved.", 13, 0xFF90A4AE, false);
        hint.setPadding(0, dp(16), 0, dp(8));
        root.addView(hint);

        TextView h = tv("TODAY", 16, Color.WHITE, true);
        h.setPadding(0, dp(12), 0, dp(6));
        root.addView(h);

        listView = new LinearLayout(this);
        listView.setOrientation(LinearLayout.VERTICAL);
        root.addView(listView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void startWidget() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow 'Display over other apps', then press START again", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (!UsageTracker.hasUsageAccess(this)) {
            Toast.makeText(this, "Allow Usage access for AppTime Widget, then press START again", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            return;
        }
        Intent i = new Intent(this, OverlayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
        Toast.makeText(this, "Widget started — switch to Instagram / WhatsApp and watch it tick", Toast.LENGTH_LONG).show();
        refresh();
    }

    private boolean serviceRunning() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return false;
        for (ActivityManager.RunningServiceInfo s : am.getRunningServices(Integer.MAX_VALUE)) {
            if (OverlayService.class.getName().equals(s.service.getClassName())) return true;
        }
        return false;
    }

    private void refresh() {
        boolean overlay = Settings.canDrawOverlays(this);
        boolean usage = UsageTracker.hasUsageAccess(this);
        boolean running = serviceRunning();
        statusView.setText(
                (overlay ? "✓" : "✗") + " Display over other apps\n"
                + (usage ? "✓" : "✗") + " Usage access\n"
                + (running ? "● Widget RUNNING — floating now" : "○ Widget stopped"));
        statusView.setTextColor(running ? 0xFF69F0AE : (overlay && usage ? 0xFFFFD54F : 0xFFEF5350));
        stopBtn.setEnabled(running);
        startBtn.setAlpha(running ? 0.45f : 1f);

        listView.removeAllViews();
        List<Map.Entry<String, Long>> rows = tracker.sortedToday();
        if (rows.isEmpty()) {
            listView.addView(tv("Nothing counted yet today. Start the widget, open some apps, then come back here.", 13, 0xFF90A4AE, false));
            return;
        }
        PackageManager pm = getPackageManager();
        for (Map.Entry<String, Long> e : rows) {
            String label = e.getKey();
            try { label = pm.getApplicationLabel(pm.getApplicationInfo(e.getKey(), 0)).toString(); }
            catch (Exception ignored) {}
            long sec = e.getValue();
            int lvl = UsageTracker.warnLevel(sec);
            int c = lvl == 0 ? Color.WHITE : lvl == 1 ? 0xFFFFD54F : lvl == 2 ? 0xFFFF7043 : 0xFFEF5350;
            TextView row = tv(label + "   —   " + UsageTracker.format(sec) + "  (" + UsageTracker.formatClock(sec) + ")", 15, c, lvl >= 2);
            row.setPadding(0, dp(5), 0, dp(5));
            listView.addView(row);
        }
    }

    private TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.START);
        return t;
    }

    private Button btn(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(15);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
