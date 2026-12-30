package com.apptimeoverlay;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.Process;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Today's per-app seconds, persisted per day, + foreground-app detection via UsageStats. */
public class UsageTracker {
    private static final String PREFS = "apptoday";
    private static final String KEY_PREFIX = "sec_";

    private final Context ctx;
    private final SharedPreferences prefs;
    private String dayKey;
    private final Map<String, Long> today = new HashMap<>();
    private String cachedForeground = null; // last resolved package (may be null = home/idle)

    public UsageTracker(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        dayKey = todayKey();
        loadDay();
    }

    private static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    private void loadDay() {
        today.clear();
        String p = KEY_PREFIX + dayKey + "_";
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            if (e.getKey().startsWith(p) && e.getValue() instanceof Number) {
                today.put(e.getKey().substring(p.length()), ((Number) e.getValue()).longValue());
            }
        }
    }

    public synchronized void addSeconds(String pkg, long sec) {
        String nowDay = todayKey();
        if (!nowDay.equals(dayKey)) { dayKey = nowDay; loadDay(); }
        if (pkg == null || sec <= 0) return;
        today.put(pkg, today.getOrDefault(pkg, 0L) + sec);
    }

    public synchronized long secondsToday(String pkg) {
        String nowDay = todayKey();
        if (!nowDay.equals(dayKey)) { dayKey = nowDay; loadDay(); }
        return today.getOrDefault(pkg, 0L);
    }

    public synchronized void flush() {
        SharedPreferences.Editor ed = prefs.edit();
        for (Map.Entry<String, Long> e : today.entrySet()) {
            ed.putLong(KEY_PREFIX + dayKey + "_" + e.getKey(), e.getValue());
        }
        ed.apply();
    }

    public synchronized void resetToday() {
        String p = KEY_PREFIX + dayKey + "_";
        SharedPreferences.Editor ed = prefs.edit();
        for (String k : new ArrayList<>(prefs.getAll().keySet())) {
            if (k.startsWith(p)) ed.remove(k);
        }
        ed.apply();
        today.clear();
    }

    public synchronized List<Map.Entry<String, Long>> sortedToday() {
        List<Map.Entry<String, Long>> list = new ArrayList<>(today.entrySet());
        list.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        return list;
    }

    public static boolean hasUsageAccess(Context ctx) {
        AppOpsManager ao = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
        int mode = ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), ctx.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    /**
     * Foreground package right now, or null for home screen / locked / screen off.
     * Polls UsageEvents over the last 15s; remembers the last resumed app between polls
     * so staying inside one app for hours still resolves correctly.
     */
    public String foregroundPackage() {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) { return null; }
        KeyguardManager kg = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        if (kg != null && kg.isKeyguardLocked()) { return null; }
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return cachedForeground;
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(now - 15000, now);
            if (events == null) return cachedForeground;
            UsageEvents.Event ev = new UsageEvents.Event();
            String lastResumed = null;
            long lastResumedAt = -1;
            String lastBackground = null;
            long lastBackgroundAt = -1;
            while (events.hasNextEvent()) {
                events.getNextEvent(ev);
                int t = ev.getEventType();
                if (t == UsageEvents.Event.MOVE_TO_FOREGROUND || t == UsageEvents.Event.ACTIVITY_RESUMED) {
                    lastResumed = ev.getPackageName();
                    lastResumedAt = ev.getTimeStamp();
                } else if (t == UsageEvents.Event.MOVE_TO_BACKGROUND || t == UsageEvents.Event.ACTIVITY_STOPPED) {
                    lastBackground = ev.getPackageName();
                    lastBackgroundAt = ev.getTimeStamp();
                }
            }
            if (lastResumed != null && lastResumedAt >= lastBackgroundAt) {
                cachedForeground = lastResumed;
            } else if (lastBackground != null && lastBackground.equals(cachedForeground)) {
                cachedForeground = null; // went home / switched away with no new resume in window
            }
            // If neither in window, keep cached (user is still in that app).
            return cachedForeground;
        } catch (Exception e) {
            return cachedForeground;
        }
    }

    public static String format(long sec) {
        if (sec < 60) return sec + "s";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return h + "h " + m + "m";
        return m + "m " + (s < 10 ? "0" : "") + s + "s";
    }

    public static String formatClock(long sec) {
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
    }

    /** 0 = fine, 1 = >=1h amber, 2 = >=2h red, 3 = >=5h dark red */
    public static int warnLevel(long secToday) {
        if (secToday >= 5 * 3600) return 3;
        if (secToday >= 2 * 3600) return 2;
        if (secToday >= 3600) return 1;
        return 0;
    }
}
