package com.alimo.netguard;

import android.graphics.drawable.Drawable;
import java.util.Locale;

public class Models {

    public enum QuotaPeriod {
        DAILY,
        MONTHLY
    }

    public static class AppUsageItem {
        public String packageName; // or "manual:<name>"
        public String displayName;
        public Drawable icon;
        public long bytesDown;
        public long bytesUp;
        public boolean isBlocked;
        public long quotaBytes;
        public QuotaPeriod quotaPeriod = QuotaPeriod.DAILY;
        public long quotaUsedBytes;
        public int rank;
        public double sharePercent;

        public long getTotalBytes() {
            return bytesDown + bytesUp;
        }

        public double getQuotaPercent() {
            if (quotaBytes <= 0) return 0;
            double pct = (quotaUsedBytes * 100.0) / quotaBytes;
            return Math.min(100.0, pct);
        }
    }

    public static class AppRule {
        public String packageName;
        public String displayName;
        public boolean isBlocked;
        public long quotaBytes;
        public QuotaPeriod quotaPeriod = QuotaPeriod.DAILY;
        public boolean autoBlockedByQuota;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) bytes = 0;
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        double val = bytes;
        int idx = 0;
        while (val >= 1024 && idx < units.length - 1) {
            val /= 1024.0;
            idx++;
        }
        return idx == 0
                ? String.format(Locale.US, "%d %s", (long) val, units[idx])
                : String.format(Locale.US, "%.2f %s", val, units[idx]);
    }
}
