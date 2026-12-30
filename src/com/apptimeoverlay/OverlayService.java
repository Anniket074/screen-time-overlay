package com.apptimeoverlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Foreground service: floating pill that follows the foreground app and ticks its time. */
public class OverlayService extends Service {
    private static final String CHANNEL = "appt_widget";
    private static final int NOTIF_ID = 42;

    private WindowManager wm;
    private LinearLayout root;
    private ImageView iconView;
    private TextView titleView, todayView, sessionView;
    private WindowManager.LayoutParams params;

    private UsageTracker tracker;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String currentPkg = null;
    private long sessionSec = 0;
    private long lastTickMs = 0;
    private long lastNotifSec = -1;
    private String lastNotifPkg = null;
    private int ticksSinceFlush = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            step();
            handler.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        tracker = new UsageTracker(this);
        createChannel();
        startForeground(NOTIF_ID, buildNotification("Starting…", ""));
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        buildOverlay();
        lastTickMs = System.currentTimeMillis();
        handler.post(tick);
    }

    private void step() {
        long now = System.currentTimeMillis();
        long delta = Math.max(0, (now - lastTickMs) / 1000);
        lastTickMs = now;
        if (delta > 10) delta = 10; // doze / pause slop guard

        String fg = tracker.foregroundPackage();
        boolean ownApp = getPackageName().equals(fg);
        if (fg != null && !fg.equals(currentPkg)) {
            currentPkg = fg;
            sessionSec = 0;
        }
        if (currentPkg != null && fg != null && delta > 0 && !ownApp) {
            sessionSec += delta;
            tracker.addSeconds(fg, delta);
            if (++ticksSinceFlush >= 5) { ticksSinceFlush = 0; tracker.flush(); }
        }
        updateOverlay(fg, ownApp);
        if (fg != null && (!fg.equals(lastNotifPkg) || sessionSec - lastNotifSec >= 60 || lastNotifSec < 0)) {
            lastNotifPkg = fg;
            lastNotifSec = sessionSec;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(appLabel(fg), ""));
        }
    }

    private void updateOverlay(String fg, boolean ownApp) {
        if (root == null) return;
        try {
            if (fg == null) {
                iconView.setImageDrawable(getDrawable(R.mipmap.ic_launcher));
                titleView.setText("Home screen");
                todayView.setText("Open any app to start timing");
                todayView.setTextColor(0xFFB0BEC5);
                sessionView.setText("");
                return;
            }
            Drawable d = null;
            try { d = getPackageManager().getApplicationIcon(fg); } catch (Exception ignored) {}
            if (d != null) iconView.setImageDrawable(d);
            String label = appLabel(fg);
            long todaySec = tracker.secondsToday(fg);
            titleView.setText(ownApp ? label + " (this app)" : label);
            int lvl = UsageTracker.warnLevel(todaySec);
            int c = lvl == 0 ? 0xFF69F0AE : lvl == 1 ? 0xFFFFD54F : lvl == 2 ? 0xFFFF7043 : 0xFFEF5350;
            todayView.setTextColor(c);
            todayView.setText(UsageTracker.format(todaySec) + " today");
            sessionView.setText(ownApp ? "not counted" : "+" + UsageTracker.formatClock(sessionSec) + " this time");
        } catch (Exception ignored) {}
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            return l != null ? l.toString() : pkg;
        } catch (Exception e) { return pkg; }
    }

    private void buildOverlay() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(8);
        root.setPadding(pad, dp(6), pad, dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCC121212);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0x55FFFFFF);
        root.setBackground(bg);

        iconView = new ImageView(this);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(28), dp(28));
        ip.rightMargin = dp(8);
        iconView.setLayoutParams(ip);
        root.addView(iconView);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        titleView = new TextView(this);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(13);
        titleView.setSingleLine(true);
        col.addView(titleView);

        todayView = new TextView(this);
        todayView.setTextSize(13);
        titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        todayView.setSingleLine(true);
        col.addView(todayView);

        sessionView = new TextView(this);
        sessionView.setTextColor(0xFFB0BEC5);
        sessionView.setTextSize(11);
        sessionView.setSingleLine(true);
        col.addView(sessionView);
        root.addView(col);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = dp(12);
        params.y = dp(90);
        wm.addView(root, params);

        // Drag to move, tap to open dashboard.
        final float[] down = new float[4]; // rawX, rawY, paramsX, paramsY
        final long[] downTime = new long[1];
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        down[0] = e.getRawX(); down[1] = e.getRawY();
                        down[2] = params.x; down[3] = params.y;
                        downTime[0] = System.currentTimeMillis();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = (int) (down[2] + (e.getRawX() - down[0]));
                        params.y = (int) (down[3] + (e.getRawY() - down[1]));
                        wm.updateViewLayout(root, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        float moved = Math.max(Math.abs(e.getRawX() - down[0]), Math.abs(e.getRawY() - down[1]));
                        if (moved < dp(8) && System.currentTimeMillis() - downTime[0] < 350) {
                            Intent i = new Intent(OverlayService.this, MainActivity.class);
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(i);
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL, "AppTime widget", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shows the running screen-time widget");
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String label, String unused) {
        String text;
        if (currentPkg != null) {
            text = label + " — " + UsageTracker.format(tracker.secondsToday(currentPkg)) + " today";
        } else {
            text = "Widget running — open any app";
        }
        Intent i = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("AppTime Widget")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        if (tracker != null) tracker.flush();
        if (root != null && wm != null) { try { wm.removeView(root); } catch (Exception ignored) {} }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

}
