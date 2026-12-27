package dev.kagonn.copyfen;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Module settings, stored in the host app's private preferences. */
final class Settings {

    private static final String PREFS = "copyfen_settings";
    private static final String KEY_ARROWS = "arrows";
    private static final String KEY_THINK_MS = "think_ms";
    private static final int DEFAULT_THINK_MS = 600;
    private static final int MIN_THINK_MS = 100;
    private static final int MAX_THINK_MS = 2000;

    private Settings() {
    }

    static boolean arrowsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ARROWS, true);
    }

    static int thinkMs(Context context) {
        int value = prefs(context).getInt(KEY_THINK_MS, DEFAULT_THINK_MS);
        return Math.max(MIN_THINK_MS, Math.min(MAX_THINK_MS, value));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void showDialog(final Context context) {
        final SharedPreferences prefs = prefs(context);
        int padding = dp(context, 20);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(padding, padding, padding, padding);

        final CheckBox enable = new CheckBox(context);
        enable.setText("Tampilkan panah langkah terbaik");
        enable.setChecked(prefs.getBoolean(KEY_ARROWS, true));
        box.addView(enable);

        final TextView label = new TextView(context);
        label.setText("Waktu pikir: " + prefs.getInt(KEY_THINK_MS, DEFAULT_THINK_MS) + " ms");
        box.addView(label);

        final SeekBar seek = new SeekBar(context);
        seek.setMax((MAX_THINK_MS - MIN_THINK_MS) / 100);
        seek.setProgress((thinkMs(context) - MIN_THINK_MS) / 100);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                label.setText("Waktu pikir: " + (MIN_THINK_MS + progress * 100) + " ms");
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        box.addView(seek);

        TextView status = new TextView(context);
        status.setText("Stockfish 11: " + StockfishEngine.get(context).status());
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        status.setPadding(0, padding, 0, 0);
        box.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(context)
                .setTitle("Pengaturan panah")
                .setView(box)
                .setPositiveButton("Simpan", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        prefs.edit()
                                .putBoolean(KEY_ARROWS, enable.isChecked())
                                .putInt(KEY_THINK_MS, MIN_THINK_MS + seek.getProgress() * 100)
                                .apply();
                        BestMoveArrows.onSettingsChanged(context);
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
