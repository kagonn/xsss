package dev.kagonn.copyfen;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;

import java.lang.reflect.Method;

import de.robv.android.xposed.XposedBridge;

/** Answers the floating panel in the module app: reads and writes host settings. */
final class SettingsBridge {

    private static final String ACTION_COMMAND = "dev.kagonn.copyfen.CMD";
    private static final String ACTION_STATE = "dev.kagonn.copyfen.STATE";
    private static final String MODULE_PACKAGE = "dev.kagonn.copyfen";
    private static final String TOKEN = "copyfen-3.14";

    private static volatile boolean registered;

    private SettingsBridge() {
    }

    static void ensureRegistered(Context context) {
        if (registered) {
            return;
        }
        registered = true;
        try {
            final Context app = context.getApplicationContext();
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ignored, Intent intent) {
                    if (intent == null || !TOKEN.equals(intent.getStringExtra("token"))) {
                        return;
                    }
                    reply(app);
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_COMMAND);
            if (Build.VERSION.SDK_INT >= 33) {
                Method method = Context.class.getMethod("registerReceiver",
                        BroadcastReceiver.class, IntentFilter.class, int.class);
                method.invoke(app, receiver, filter, 2);
            } else {
                app.registerReceiver(receiver, filter);
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static void reply(Context context) {
        Intent state = new Intent(ACTION_STATE);
        state.setPackage(MODULE_PACKAGE);
        state.putExtra("token", TOKEN);
        state.putExtra("arrows", Settings.arrowsEnabled(context));
        state.putExtra("auto", Settings.autoPlay(context));
        state.putExtra("min_move_ms", Settings.minMoveMs(context));
        state.putExtra("auto_new_game", Settings.autoNewGame(context));
        state.putExtra("new_game_delay_ms", Settings.newGameDelayMs(context));
        state.putExtra("auto_puzzle", Settings.autoPuzzle(context));
        state.putExtra("background", Settings.backgroundPlay(context));
        state.putExtra("background_sound", Settings.backgroundSound(context));
        state.putExtra("think_ms", Settings.thinkMs(context));
        state.putExtra("depth", Settings.depth(context));
        state.putExtra("threads", Settings.threads(context));
        state.putExtra("hash_mb", Settings.hashMb(context));
        state.putExtra("score", StockfishEngine.get(context).score());
        state.putExtra("result", BestMoveArrows.lastResultText());
        state.putExtra("arrow", BestMoveArrows.arrowText());
        state.putExtra("turn", BestMoveArrows.turnText());
        state.putExtra("wins", Settings.wins(context));
        state.putExtra("draws", Settings.draws(context));
        state.putExtra("losses", Settings.losses(context));
        context.sendBroadcast(state);
    }
}
