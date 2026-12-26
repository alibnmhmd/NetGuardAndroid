package com.alimo.netguard;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class QuotaEnforcer {

    private static final String ALERT_CHANNEL_ID = "netguard_alerts";

    public static boolean checkAndEnforce(Context ctx) {
        UsageRepository repo = new UsageRepository(ctx);
        if (!repo.hasUsagePermission()) return false;

        Date today = new Date();
        Calendar cal = Calendar.getInstance();
        cal.setTime(today);
        cal.set(Calendar.DAY_OF_MONTH, 1);
        Date monthStart = cal.getTime();

        List<Models.AppUsageItem> todayList = repo.getUsageForRange(today, today);
        List<Models.AppUsageItem> monthList = repo.getUsageForRange(monthStart, today);

        Map<String, Long> todayMap = new HashMap<>();
        long todayTotal = 0;
        for (Models.AppUsageItem item : todayList) {
            todayMap.put(item.packageName, item.getTotalBytes());
            todayTotal += item.getTotalBytes();
        }

        Map<String, Long> monthMap = new HashMap<>();
        long monthTotal = 0;
        for (Models.AppUsageItem item : monthList) {
            monthMap.put(item.packageName, item.getTotalBytes());
            monthTotal += item.getTotalBytes();
        }

        boolean changed = false;
        Map<String, Models.AppRule> rules = repo.getAllRulesMap();
        for (Models.AppRule rule : rules.values()) {
            if (rule.quotaBytes <= 0) continue;
            long used = rule.quotaPeriod == Models.QuotaPeriod.DAILY
                    ? (todayMap.containsKey(rule.packageName) ? todayMap.get(rule.packageName) : 0L)
                    : (monthMap.containsKey(rule.packageName) ? monthMap.get(rule.packageName) : 0L);

            if (used >= rule.quotaBytes && !rule.isBlocked) {
                rule.isBlocked = true;
                rule.autoBlockedByQuota = true;
                repo.upsertRule(rule);
                changed = true;
                sendAlert(ctx, "NetGuard — Quota Reached",
                        rule.displayName + " reached its " + Models.formatBytes(rule.quotaBytes) + " limit and was blocked.");
            } else if (used < rule.quotaBytes && rule.autoBlockedByQuota && rule.isBlocked) {
                rule.isBlocked = false;
                rule.autoBlockedByQuota = false;
                repo.upsertRule(rule);
                changed = true;
            }
        }

        long globalQuota = repo.getGlobalQuotaBytes();
        if (globalQuota > 0) {
            long gUsed = repo.getGlobalQuotaPeriod() == Models.QuotaPeriod.DAILY ? todayTotal : monthTotal;
            if (gUsed >= globalQuota) {
                if (repo.isGlobalAutoBlock() && !repo.isGlobalBlockedNow()) {
                    repo.setGlobalBlockedNow(true);
                    changed = true;
                    sendAlert(ctx, "NetGuard — Device Limit Reached",
                            "Total usage reached " + Models.formatBytes(globalQuota) + ". Internet disconnected automatically.");
                }
            } else if (repo.isGlobalBlockedNow()) {
                repo.setGlobalBlockedNow(false);
                changed = true;
            }
        } else if (repo.isGlobalBlockedNow()) {
            repo.setGlobalBlockedNow(false);
            changed = true;
        }

        if (changed) {
            applyVpnState(ctx, repo);
        }
        return changed;
    }

    public static void applyVpnState(Context ctx, UsageRepository repo) {
        boolean needVpn = repo.isGlobalBlockedNow() || !repo.getBlockedPackages().isEmpty();
        if (needVpn) {
            if (VpnService.prepare(ctx) == null) {
                Intent intent = new Intent(ctx, NetGuardVpnService.class);
                intent.setAction(NetGuardVpnService.ACTION_RELOAD);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent);
                } else {
                    ctx.startService(intent);
                }
            }
        } else {
            Intent intent = new Intent(ctx, NetGuardVpnService.class);
            intent.setAction(NetGuardVpnService.ACTION_STOP);
            ctx.startService(intent);
        }
    }

    public static void sendAlert(Context ctx, String title, String message) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(ALERT_CHANNEL_ID, "NetGuard Quota Alerts", NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(ctx, 1, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setPriority(NotificationCompat.PRIORITY_HIGH);

        nm.notify((int) (System.currentTimeMillis() & 0x7FFFFFFF), b.build());
    }
}
