package com.evilflower.bilisave;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 下载前台服务：在通知栏显示总进度，降低退到后台后进程被系统回收的概率。
 * 通知只显示任务数量与总百分比，不显示视频标题，避免锁屏泄露观看内容。
 */
public class DownloadService extends Service {

    private static final String CHANNEL_ID = "download_progress_v2";
    private static final String CHANNEL_ID_OLD = "download";
    private static final int NOTIFY_ID = 1001;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            DownloadManager dm = DownloadManager.get(getApplicationContext());
            if (!dm.hasActiveWork()) {
                stopSelf();
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                try {
                    nm.notify(NOTIFY_ID, buildNotification(dm));
                } catch (Throwable ignored) {}
            }
            handler.postDelayed(this, 1000);
        }
    };

    public static void start(Context c) {
        try {
            Intent i = new Intent(c, DownloadService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable t) {
            AppLog.w("Notify", "启动下载通知服务失败: " + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, DownloadService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        DownloadManager dm = DownloadManager.get(getApplicationContext());
        try {
            startForeground(NOTIFY_ID, buildNotification(dm));
        } catch (Throwable t) {
            AppLog.w("Notify", "startForeground 失败: " + t);
        }
        handler.removeCallbacks(tick);
        if (dm.hasActiveWork()) {
            handler.postDelayed(tick, 1000);
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            try { nm.deleteNotificationChannel(CHANNEL_ID_OLD); } catch (Throwable ignored) {}
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
            // DEFAULT（而非 LOW）：确保状态栏图标与通知栏正常显示；配合 setSilent 不发声不震动
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "下载进度",
                    NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("下载任务进度通知");
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        }
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification(DownloadManager dm) {
        int active = dm.activeTaskCount();
        int pct = dm.progressPercent();
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        String text;
        if (active > 0) {
            text = "进行中 " + active + " 个任务" + (pct >= 0 ? " · 总进度 " + pct + "%" : "");
        } else {
            text = pct >= 0 ? ("总进度 " + pct + "%") : "正在整理下载…";
        }
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_download)
                .setContentTitle("bili-saver 正在下载")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setColor(0xFFFB7299)
                .setContentIntent(pi);
        if (Build.VERSION.SDK_INT < 26) {
            b.setSound(null);                       // 26+ 由渠道的静音设置生效
            b.setVibrate(null);
            b.setDefaults(0);
            b.setPriority(Notification.PRIORITY_LOW);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            // 立即显示前台服务通知，避免系统延迟 10 秒才展示
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        if (pct >= 100) b.setProgress(0, 0, false); // 100% 时去掉进度条
        else if (pct >= 0) b.setProgress(100, pct, false);
        else b.setProgress(0, 0, true);
        return b.build();
    }
}
