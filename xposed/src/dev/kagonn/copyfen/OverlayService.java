package dev.kagonn.copyfen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/** Floating icon drawn above every app, tapping it opens the module settings. */
public final class OverlayService extends Service {

    private static final String HOST_PACKAGE = "com.splendapps.checkmate";
    private static final String ACTION_SETTINGS = "dev.kagonn.copyfen.SHOW_SETTINGS";
    private static final String CHANNEL = "copyfen_overlay";
    private static final int NOTIFICATION_ID = 77;

    private WindowManager windowManager;
    private TextView icon;
    private WindowManager.LayoutParams params;
    private long lastTap;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIFICATION_ID, buildNotification());
        showIcon();
    }

    @Override
    public void onDestroy() {
        if (windowManager != null && icon != null) {
            try {
                windowManager.removeView(icon);
            } catch (Throwable ignored) {
            }
        }
        icon = null;
        super.onDestroy();
    }

    private Notification buildNotification() {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL, "Ikon Copy FEN", NotificationManager.IMPORTANCE_MIN);
                manager.createNotificationChannel(channel);
            }
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setContentTitle("Ikon Copy FEN aktif")
                .setContentText("Ketuk ikon untuk membuka pengaturan")
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setOngoing(true)
                .build();
    }

    private void showIcon() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager == null) {
            return;
        }
        icon = new TextView(this);
        icon.setText("\u2699");
        icon.setTextColor(Color.WHITE);
        icon.setTextSize(20);
        icon.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(0xCC1B5E20);
        background.setStroke(dp(2), 0xFFFFFFFF);
        icon.setBackground(background);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(dp(44), dp(44), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = dp(6);
        params.y = dp(160);

        icon.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private int startX;
            private int startY;
            private boolean moved;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = params.x;
                        startY = params.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - downX);
                        int dy = (int) (event.getRawY() - downY);
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                            moved = true;
                        }
                        params.x = startX + dx;
                        params.y = startY + dy;
                        windowManager.updateViewLayout(icon, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        long now = SystemClock.elapsedRealtime();
                        if (!moved && now - lastTap > 700) {
                            lastTap = now;
                            openSettings();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
        windowManager.addView(icon, params);
    }

    private void openSettings() {
        Intent broadcast = new Intent(ACTION_SETTINGS);
        broadcast.setPackage(HOST_PACKAGE);
        sendBroadcast(broadcast);
        Intent launch = getPackageManager().getLaunchIntentForPackage(HOST_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try {
                startActivity(launch);
            } catch (Throwable ignored) {
            }
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
