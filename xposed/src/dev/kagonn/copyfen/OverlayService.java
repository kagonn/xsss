package dev.kagonn.copyfen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/** Floating icon and settings panel drawn above every app. */
public final class OverlayService extends Service {

    private static final String HOST_PACKAGE = "com.splendapps.checkmate";
    private static final String ACTION_SETTINGS = "dev.kagonn.copyfen.SHOW_SETTINGS";
    private static final String ACTION_COMMAND = "dev.kagonn.copyfen.CMD";
    private static final String ACTION_STATE = "dev.kagonn.copyfen.STATE";
    private static final String ACTION_PING = "dev.kagonn.copyfen.PING";
    private static final String ACTION_OVERLAY_STATE = "dev.kagonn.copyfen.OVERLAY_STATE";
    private static final String TOKEN = "copyfen-3.14";
    private static final String CHANNEL = "copyfen_overlay";
    private static final int NOTIFICATION_ID = 77;

    private WindowManager windowManager;
    private TextView icon;
    private WindowManager.LayoutParams iconParams;
    private OverlayPanel panel;
    private WindowManager.LayoutParams panelParams;
    private boolean panelShown;
    private boolean stateSeen;
    private long lastTap;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!panelShown) {
                return;
            }
            host.requestState();
            handler.postDelayed(this, 500);
        }
    };
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final OverlayPanel.Host host = new OverlayPanel.Host() {
        @Override
        public void requestState() {
            sendBroadcast(command());
        }

        @Override
        public void requestLog() {
            Intent intent = command();
            intent.putExtra("want_log", true);
            sendBroadcast(intent);
        }

        @Override
        public void setToggle(String key, boolean value) {
            Intent intent = command();
            intent.putExtra("key", key);
            intent.putExtra("toggle", value);
            sendBroadcast(intent);
        }

        @Override
        public void step(String key, int direction) {
            Intent intent = command();
            intent.putExtra("key", key);
            intent.putExtra("step", direction);
            sendBroadcast(intent);
        }

        @Override
        public void clearLog() {
            Intent intent = command();
            intent.putExtra("key", "log_clear");
            sendBroadcast(intent);
        }

        @Override
        public void killHost() {
            Intent intent = command();
            intent.putExtra("key", "kill_host");
            sendBroadcast(intent);
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    killInBackground();
                }
            }, 700);
        }

        @Override
        public void killSelf() {
            shutdown(200);
        }

        @Override
        public void killBoth() {
            Intent intent = command();
            intent.putExtra("key", "kill_host");
            sendBroadcast(intent);
            shutdown(400);
        }

        @Override
        public void openHost() {
            Intent broadcast = new Intent(ACTION_SETTINGS);
            broadcast.setPackage(HOST_PACKAGE);
            sendBroadcast(broadcast);
        }

        @Override
        public void closePanel() {
            hidePanel();
        }
    };

    /**
     * The host kills itself when it still answers the broadcast. This is the fallback
     * for a host that no longer answers, and it only reaches a backgrounded app.
     */
    private void killInBackground() {
        try {
            android.app.ActivityManager manager =
                    (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (manager != null) {
                manager.killBackgroundProcesses(HOST_PACKAGE);
            }
        } catch (Throwable ignored) {
        }
    }

    private void shutdown(long delayMs) {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    hidePanel();
                    if (windowManager != null && icon != null) {
                        windowManager.removeView(icon);
                        icon = null;
                    }
                } catch (Throwable ignored) {
                }
                stopForeground(true);
                stopSelf();
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, delayMs);
    }

    private Intent command() {
        Intent intent = new Intent(ACTION_COMMAND);
        intent.setPackage(HOST_PACKAGE);
        intent.putExtra("token", TOKEN);
        return intent;
    }

    private final BroadcastReceiver pingReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            sendOverlayState(true);
        }
    };

    private void sendOverlayState(boolean running) {
        Intent state = new Intent(ACTION_OVERLAY_STATE);
        state.setPackage(HOST_PACKAGE);
        state.putExtra("token", TOKEN);
        state.putExtra("running", running);
        sendBroadcast(state);
    }

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !TOKEN.equals(intent.getStringExtra("token"))) {
                return;
            }
            stateSeen = true;
            if (panel != null) {
                panel.update(intent);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIFICATION_ID, buildNotification());
        registerReceiver(stateReceiver, new IntentFilter(ACTION_STATE));
        registerReceiver(pingReceiver, new IntentFilter(ACTION_PING));
        showIcon();
        sendOverlayState(true);
    }

    @Override
    public void onDestroy() {
        hidePanel();
        sendOverlayState(false);
        try {
            unregisterReceiver(stateReceiver);
        } catch (Throwable ignored) {
        }
        try {
            unregisterReceiver(pingReceiver);
        } catch (Throwable ignored) {
        }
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
                .setContentText("Ketuk ikon untuk membuka menu")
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

        iconParams = new WindowManager.LayoutParams(dp(44), dp(44), overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        iconParams.gravity = Gravity.TOP | Gravity.START;
        iconParams.x = dp(6);
        iconParams.y = dp(160);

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
                        startX = iconParams.x;
                        startY = iconParams.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - downX);
                        int dy = (int) (event.getRawY() - downY);
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                            moved = true;
                        }
                        iconParams.x = startX + dx;
                        iconParams.y = startY + dy;
                        windowManager.updateViewLayout(icon, iconParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                        long now = SystemClock.elapsedRealtime();
                        if (!moved && now - lastTap > 400) {
                            lastTap = now;
                            togglePanel();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
        windowManager.addView(icon, iconParams);
    }

    private void togglePanel() {
        if (panelShown) {
            hidePanel();
        } else {
            showPanel();
        }
    }

    private void showPanel() {
        if (windowManager == null) {
            return;
        }
        if (panel == null) {
            panel = new OverlayPanel(this, host);
            attachDrag(panel.header());
        }
        stateSeen = false;
        panel.showHint("Menyambung ke CheckMate...");
        panelParams = new WindowManager.LayoutParams(dp(288),
                WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.x = dp(12);
        panelParams.y = dp(220);
        try {
            windowManager.addView(panel.view(), panelParams);
            panelShown = true;
        } catch (Throwable t) {
            return;
        }
        host.requestState();
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, 500);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!stateSeen && panel != null) {
                    panel.showHint("CheckMate belum aktif. Buka sekali, lalu ketuk ikon lagi.");
                }
            }
        }, 1500);
    }

    private void hidePanel() {
        handler.removeCallbacks(poll);
        if (windowManager != null && panel != null && panelShown) {
            try {
                windowManager.removeView(panel.view());
            } catch (Throwable ignored) {
            }
        }
        panelShown = false;
    }

    private void attachDrag(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private int startX;
            private int startY;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = panelParams == null ? 0 : panelParams.x;
                        startY = panelParams == null ? 0 : panelParams.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (panelParams == null) {
                            return true;
                        }
                        panelParams.x = startX + (int) (event.getRawX() - downX);
                        panelParams.y = startY + (int) (event.getRawY() - downY);
                        if (windowManager != null && panel != null && panelShown) {
                            windowManager.updateViewLayout(panel.view(), panelParams);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
