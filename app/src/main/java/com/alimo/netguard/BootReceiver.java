package com.alimo.netguard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            UsageRepository repo = new UsageRepository(context);
            if (repo.isStartOnBoot()) {
                QuotaEnforcer.checkAndEnforce(context);
                QuotaEnforcer.applyVpnState(context, repo);
            }
        }
    }
}
