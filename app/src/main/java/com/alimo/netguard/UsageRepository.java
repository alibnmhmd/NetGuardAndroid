package com.alimo.netguard;

import android.app.AppOpsManager;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Process;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class UsageRepository {

    private static final String PREF_NAME = "netguard_prefs";
    private static final String KEY_RULES = "app_rules_json";
    private static final String KEY_MANUAL = "manual_usage_json";
    private static final String KEY_RESET_OFFSETS = "reset_offsets_json";
    private static final String KEY_GLOBAL_QUOTA = "global_quota_bytes";
    private static final String KEY_GLOBAL_PERIOD = "global_quota_period";
    private static final String KEY_GLOBAL_AUTOBLOCK = "global_autoblock";
    private static final String KEY_GLOBAL_BLOCKED_NOW = "global_blocked_now";
    private static final String KEY_START_ON_BOOT = "start_on_boot";

    private final Context context;
    private final SharedPreferences prefs;
    private final SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);

    public UsageRepository(Context ctx) {
        this.context = ctx.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public boolean hasUsagePermission() {
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        } else {
            mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        }
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    public long getStartOfDayMillis(Date date) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(date);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    public long getEndOfDayMillis(Date date) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(date);
        cal.set(Calendar.HOUR_OF_DAY, 23);
        cal.set(Calendar.MINUTE, 59);
        cal.set(Calendar.SECOND, 59);
        cal.set(Calendar.MILLISECOND, 999);
        return cal.getTimeInMillis();
    }

    public List<Models.AppUsageItem> getUsageForRange(Date startDate, Date endDate) {
        long startMs = getStartOfDayMillis(startDate);
        long endMs = Math.min(System.currentTimeMillis(), getEndOfDayMillis(endDate));
        if (endMs < startMs) endMs = startMs;

        Map<String, long[]> rawMap = new HashMap<>();
        PackageManager pm = context.getPackageManager();

        if (hasUsagePermission()) {
            NetworkStatsManager nsm = (NetworkStatsManager) context.getSystemService(Context.NETWORK_STATS_SERVICE);
            if (nsm != null) {
                queryNetworkType(nsm, ConnectivityManager.TYPE_WIFI, startMs, endMs, pm, rawMap);
                queryNetworkType(nsm, ConnectivityManager.TYPE_MOBILE, startMs, endMs, pm, rawMap);
            }
        }

        // Apply manual entries in range
        applyManualEntries(startDate, endDate, rawMap);

        // Apply reset offsets (subtract baseline captured at reset time)
        applyResetOffsets(startDate, endDate, rawMap);

        Map<String, Models.AppRule> rules = getAllRulesMap();
        List<Models.AppUsageItem> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (Map.Entry<String, long[]> e : rawMap.entrySet()) {
            String key = e.getKey();
            long down = Math.max(0, e.getValue()[0]);
            long up = Math.max(0, e.getValue()[1]);
            seen.add(key);

            Models.AppUsageItem item = buildItem(key, down, up, pm, rules.get(key));
            if (item.getTotalBytes() > 0 || (rules.containsKey(key) && (rules.get(key).isBlocked || rules.get(key).quotaBytes > 0))) {
                result.add(item);
            }
        }

        // Ensure controlled apps appear even with 0 usage
        for (Models.AppRule r : rules.values()) {
            if (!seen.contains(r.packageName) && (r.isBlocked || r.quotaBytes > 0)) {
                result.add(buildItem(r.packageName, 0, 0, pm, r));
            }
        }

        return result;
    }

    public long getTotalBytesForRange(Date startDate, Date endDate) {
        long total = 0;
        for (Models.AppUsageItem item : getUsageForRange(startDate, endDate)) {
            total += item.getTotalBytes();
        }
        return total;
    }

    private Models.AppUsageItem buildItem(String key, long down, long up, PackageManager pm, Models.AppRule rule) {
        Models.AppUsageItem item = new Models.AppUsageItem();
        item.packageName = key;
        item.bytesDown = down;
        item.bytesUp = up;

        if (key.startsWith("manual:")) {
            item.displayName = key.substring("manual:".length());
        } else {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(key, 0);
                item.displayName = pm.getApplicationLabel(ai).toString();
                item.icon = pm.getApplicationIcon(ai);
            } catch (Exception ex) {
                item.displayName = rule != null && rule.displayName != null ? rule.displayName : key;
            }
        }

        if (rule != null) {
            item.isBlocked = rule.isBlocked;
            item.quotaBytes = rule.quotaBytes;
            item.quotaPeriod = rule.quotaPeriod;
        }
        return item;
    }

    private void queryNetworkType(NetworkStatsManager nsm, int networkType, long startMs, long endMs,
                                  PackageManager pm, Map<String, long[]> outMap) {
        try {
            NetworkStats stats = nsm.querySummary(networkType, null, startMs, endMs);
            if (stats == null) return;
            NetworkStats.Bucket bucket = new NetworkStats.Bucket();
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket);
                int uid = bucket.getUid();
                long rx = bucket.getRxBytes();
                long tx = bucket.getTxBytes();
                if (rx <= 0 && tx <= 0) continue;

                String pkg = resolveUidPackage(pm, uid);
                long[] cur = outMap.get(pkg);
                if (cur == null) {
                    cur = new long[2];
                    outMap.put(pkg, cur);
                }
                cur[0] += rx;
                cur[1] += tx;
            }
            stats.close();
        } catch (Exception ignored) {
        }
    }

    private String resolveUidPackage(PackageManager pm, int uid) {
        if (uid == Process.SYSTEM_UID) return "android.system";
        String[] pkgs = pm.getPackagesForUid(uid);
        if (pkgs != null && pkgs.length > 0) return pkgs[0];
        return "uid." + uid;
    }

    // --- Manual Usage ---
    public void addManualUsage(Date date, String pkgOrManualKey, long downBytes, long upBytes) {
        if (downBytes <= 0 && upBytes <= 0) return;
        String dayKey = dayFmt.format(date);
        try {
            JSONObject root = new JSONObject(prefs.getString(KEY_MANUAL, "{}"));
            JSONObject dayObj = root.optJSONObject(dayKey);
            if (dayObj == null) dayObj = new JSONObject();

            JSONObject appObj = dayObj.optJSONObject(pkgOrManualKey);
            if (appObj == null) appObj = new JSONObject();
            appObj.put("d", appObj.optLong("d", 0) + downBytes);
            appObj.put("u", appObj.optLong("u", 0) + upBytes);

            dayObj.put(pkgOrManualKey, appObj);
            root.put(dayKey, dayObj);
            prefs.edit().putString(KEY_MANUAL, root.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void applyManualEntries(Date startDate, Date endDate, Map<String, long[]> outMap) {
        try {
            JSONObject root = new JSONObject(prefs.getString(KEY_MANUAL, "{}"));
            Calendar cal = Calendar.getInstance();
            cal.setTime(startDate);
            long endDay = getEndOfDayMillis(endDate);
            while (cal.getTimeInMillis() <= endDay) {
                String dayKey = dayFmt.format(cal.getTime());
                JSONObject dayObj = root.optJSONObject(dayKey);
                if (dayObj != null) {
                    Iterator<String> keys = dayObj.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        JSONObject appObj = dayObj.optJSONObject(k);
                        if (appObj == null) continue;
                        long[] cur = outMap.get(k);
                        if (cur == null) {
                            cur = new long[2];
                            outMap.put(k, cur);
                        }
                        cur[0] += appObj.optLong("d", 0);
                        cur[1] += appObj.optLong("u", 0);
                    }
                }
                cal.add(Calendar.DAY_OF_MONTH, 1);
            }
        } catch (Exception ignored) {
        }
    }

    // --- Reset Usage ---
    public void resetUsageForRange(Date startDate, Date endDate, String pkgFilter) {
        // 1. Clear manual entries in range
        try {
            JSONObject manual = new JSONObject(prefs.getString(KEY_MANUAL, "{}"));
            Calendar cal = Calendar.getInstance();
            cal.setTime(startDate);
            long endDay = getEndOfDayMillis(endDate);
            while (cal.getTimeInMillis() <= endDay) {
                String dayKey = dayFmt.format(cal.getTime());
                if (pkgFilter == null) {
                    manual.remove(dayKey);
                } else {
                    JSONObject dayObj = manual.optJSONObject(dayKey);
                    if (dayObj != null) dayObj.remove(pkgFilter);
                }
                cal.add(Calendar.DAY_OF_MONTH, 1);
            }
            prefs.edit().putString(KEY_MANUAL, manual.toString()).apply();
        } catch (Exception ignored) {
        }

        // 2. Capture current raw system usage per day as reset offset
        try {
            JSONObject offsets = new JSONObject(prefs.getString(KEY_RESET_OFFSETS, "{}"));
            PackageManager pm = context.getPackageManager();
            NetworkStatsManager nsm = (NetworkStatsManager) context.getSystemService(Context.NETWORK_STATS_SERVICE);

            Calendar cal = Calendar.getInstance();
            cal.setTime(startDate);
            long endDay = getEndOfDayMillis(endDate);
            while (cal.getTimeInMillis() <= endDay) {
                Date d = cal.getTime();
                String dayKey = dayFmt.format(d);
                long sMs = getStartOfDayMillis(d);
                long eMs = Math.min(System.currentTimeMillis(), getEndOfDayMillis(d));
                if (eMs >= sMs && nsm != null && hasUsagePermission()) {
                    Map<String, long[]> dayRaw = new HashMap<>();
                    queryNetworkType(nsm, ConnectivityManager.TYPE_WIFI, sMs, eMs, pm, dayRaw);
                    queryNetworkType(nsm, ConnectivityManager.TYPE_MOBILE, sMs, eMs, pm, dayRaw);

                    JSONObject dayOff = offsets.optJSONObject(dayKey);
                    if (dayOff == null) dayOff = new JSONObject();

                    for (Map.Entry<String, long[]> entry : dayRaw.entrySet()) {
                        if (pkgFilter != null && !pkgFilter.equals(entry.getKey())) continue;
                        JSONObject o = new JSONObject();
                        o.put("d", entry.getValue()[0]);
                        o.put("u", entry.getValue()[1]);
                        dayOff.put(entry.getKey(), o);
                    }
                    offsets.put(dayKey, dayOff);
                }
                cal.add(Calendar.DAY_OF_MONTH, 1);
            }
            prefs.edit().putString(KEY_RESET_OFFSETS, offsets.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void applyResetOffsets(Date startDate, Date endDate, Map<String, long[]> outMap) {
        try {
            JSONObject offsets = new JSONObject(prefs.getString(KEY_RESET_OFFSETS, "{}"));
            Calendar cal = Calendar.getInstance();
            cal.setTime(startDate);
            long endDay = getEndOfDayMillis(endDate);
            while (cal.getTimeInMillis() <= endDay) {
                String dayKey = dayFmt.format(cal.getTime());
                JSONObject dayOff = offsets.optJSONObject(dayKey);
                if (dayOff != null) {
                    Iterator<String> keys = dayOff.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        JSONObject o = dayOff.optJSONObject(k);
                        long[] cur = outMap.get(k);
                        if (o != null && cur != null) {
                            cur[0] = Math.max(0, cur[0] - o.optLong("d", 0));
                            cur[1] = Math.max(0, cur[1] - o.optLong("u", 0));
                        }
                    }
                }
                cal.add(Calendar.DAY_OF_MONTH, 1);
            }
        } catch (Exception ignored) {
        }
    }

    // --- Rules & Settings ---
    public Map<String, Models.AppRule> getAllRulesMap() {
        Map<String, Models.AppRule> map = new HashMap<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_RULES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Models.AppRule r = new Models.AppRule();
                r.packageName = o.getString("pkg");
                r.displayName = o.optString("name", r.packageName);
                r.isBlocked = o.optBoolean("blocked", false);
                r.quotaBytes = o.optLong("quota", 0);
                r.quotaPeriod = "MONTHLY".equals(o.optString("period")) ? Models.QuotaPeriod.MONTHLY : Models.QuotaPeriod.DAILY;
                r.autoBlockedByQuota = o.optBoolean("auto", false);
                map.put(r.packageName, r);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    public void upsertRule(Models.AppRule rule) {
        Map<String, Models.AppRule> map = getAllRulesMap();
        map.put(rule.packageName, rule);
        JSONArray arr = new JSONArray();
        for (Models.AppRule r : map.values()) {
            try {
                JSONObject o = new JSONObject();
                o.put("pkg", r.packageName);
                o.put("name", r.displayName);
                o.put("blocked", r.isBlocked);
                o.put("quota", r.quotaBytes);
                o.put("period", r.quotaPeriod.name());
                o.put("auto", r.autoBlockedByQuota);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        prefs.edit().putString(KEY_RULES, arr.toString()).apply();
    }

    public Set<String> getBlockedPackages() {
        Set<String> set = new HashSet<>();
        for (Models.AppRule r : getAllRulesMap().values()) {
            if (r.isBlocked && !r.packageName.startsWith("manual:") && !r.packageName.startsWith("uid.")) {
                set.add(r.packageName);
            }
        }
        return set;
    }

    public long getGlobalQuotaBytes() { return prefs.getLong(KEY_GLOBAL_QUOTA, 0); }
    public Models.QuotaPeriod getGlobalQuotaPeriod() {
        return "MONTHLY".equals(prefs.getString(KEY_GLOBAL_PERIOD, "DAILY")) ? Models.QuotaPeriod.MONTHLY : Models.QuotaPeriod.DAILY;
    }
    public boolean isGlobalAutoBlock() { return prefs.getBoolean(KEY_GLOBAL_AUTOBLOCK, true); }
    public boolean isGlobalBlockedNow() { return prefs.getBoolean(KEY_GLOBAL_BLOCKED_NOW, false); }
    public boolean isStartOnBoot() { return prefs.getBoolean(KEY_START_ON_BOOT, true); }

    public void saveGlobalQuota(long bytes, Models.QuotaPeriod period, boolean autoBlock) {
        prefs.edit()
                .putLong(KEY_GLOBAL_QUOTA, bytes)
                .putString(KEY_GLOBAL_PERIOD, period.name())
                .putBoolean(KEY_GLOBAL_AUTOBLOCK, autoBlock)
                .apply();
    }

    public void setGlobalBlockedNow(boolean blocked) {
        prefs.edit().putBoolean(KEY_GLOBAL_BLOCKED_NOW, blocked).apply();
    }

    public void setStartOnBoot(boolean enabled) {
        prefs.edit().putBoolean(KEY_START_ON_BOOT, enabled).apply();
    }

    public List<Models.AppUsageItem> getKnownAppsList() {
        Calendar cal = Calendar.getInstance();
        Date end = cal.getTime();
        cal.add(Calendar.DAY_OF_MONTH, -30);
        Date start = cal.getTime();
        List<Models.AppUsageItem> list = getUsageForRange(start, end);
        Collections.sort(list, (a, b) -> a.displayName.compareToIgnoreCase(b.displayName));
        return list;
    }
}
