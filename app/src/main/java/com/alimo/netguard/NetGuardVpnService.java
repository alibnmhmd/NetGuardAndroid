package com.alimo.netguard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import androidx.core.app.NotificationCompat;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.util.Set;

public class NetGuardVpnService extends VpnService {

    public static final String ACTION_RELOAD = "com.alimo.netguard.RELOAD";
    public static final String ACTION_STOP = "com.alimo.netguard.STOP";
    private static final String CHANNEL_ID = "netguard_vpn_channel";
    private static final int NOTIF_ID = 1001;

    private ParcelFileDescriptor vpnInterface;
    private Thread dropThread;
    private volatile boolean running;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_RELOAD;
        if (ACTION_STOP.equals(action)) {
            stopVpn();
            stopSelf();
            return START_NOT_STICKY;
        }

        startForeground(NOTIF_ID, buildNotification());
        reloadTunnel();
        return START_STICKY;
    }

    private void reloadTunnel() {
        stopTunnelOnly();

        UsageRepository repo = new UsageRepository(this);
        boolean globalBlock = repo.isGlobalBlockedNow();
        Set<String> blockedPkgs = repo.getBlockedPackages();

        if (!globalBlock && blockedPkgs.isEmpty()) {
            stopSelf();
            return;
        }

        Builder builder = new Builder();
        builder.setSession("NetGuard Firewall");
        builder.addAddress("10.1.10.1", 32);
        builder.addRoute("0.0.0.0", 0);
        try {
            builder.addAddress("fd00:1:fd00::1", 128);
            builder.addRoute("::", 0);
        } catch (Exception ignored) {
        }

        if (globalBlock) {
            try {
                builder.addDisallowedApplication(getPackageName());
            } catch (Exception ignored) {
            }
        } else {
            for (String pkg : blockedPkgs) {
                try {
                    builder.addAllowedApplication(pkg);
                } catch (Exception ignored) {
                }
            }
        }

        vpnInterface = builder.establish();
        if (vpnInterface != null) {
            running = true;
            dropThread = new Thread(() -> {
                try (FileInputStream in = new FileInputStream(vpnInterface.getFileDescriptor())) {
                    ByteBuffer buf = ByteBuffer.allocate(32767);
                    while (running) {
                        int len = in.read(buf.array());
                        if (len < 0) break;
                        buf.clear();
                    }
                } catch (Exception ignored) {
                }
            }, "NetGuard-DropLoop");
            dropThread.start();
        }
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "NetGuard Firewall", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("NetGuard Active")
                .setContentText("Firewall & Quota protection is running")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void stopTunnelOnly() {
        running = false;
        if (vpnInterface != null) {
            try { vpnInterface.close(); } catch (Exception ignored) {}
            vpnInterface = null;
        }
        if (dropThread != null) {
            dropThread.interrupt();
            dropThread = null;
        }
    }

    private void stopVpn() {
        stopTunnelOnly();
        stopForeground(true);
    }

    @Override
    public void onDestroy() {
        stopVpn();
        super.onDestroy();
    }
}
