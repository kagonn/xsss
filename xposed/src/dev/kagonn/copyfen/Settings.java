package dev.kagonn.copyfen;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Module settings, stored in the host app's private preferences. */
final class Settings {

    static final String VERSION = "3.40";

    private static final String PREFS = "copyfen_settings";
    static final String KEY_ARROWS = "arrows";
    static final String KEY_AUTO = "auto_play";
    static final String KEY_MIN_MOVE_MS = "min_move_ms";
    static final String KEY_AUTO_NEW_GAME = "auto_new_game";
    static final String KEY_NEW_GAME_DELAY = "new_game_delay_ms";
    static final String KEY_AUTO_PUZZLE = "auto_puzzle";
    static final String KEY_BACKGROUND = "background_play";
    static final String KEY_BACKGROUND_SOUND = "background_sound";
    static final String KEY_THINK_MS = "think_ms";
    static final String KEY_DEPTH = "depth";
    static final String KEY_THREADS = "threads";
    static final String KEY_HASH_MB = "hash_mb";
    private static final String KEY_WINS = "stat_wins";
    private static final String KEY_DRAWS = "stat_draws";
    private static final String KEY_LOSSES = "stat_losses";

    private static final int DEFAULT_THINK_MS = 600;
    private static final int MIN_THINK_MS = 100;
    private static final int MAX_THINK_MS = 2000;
    private static final int MAX_DEPTH = 24;
    private static final int MAX_THREADS = 8;
    private static final int HASH_STEP_MB = 8;
    private static final int DEFAULT_MIN_MOVE_MS = 1000;
    private static final int MAX_MIN_MOVE_MS = 5000;
    private static final int MIN_MOVE_STEP_MS = 250;
    private static final int DEFAULT_NEW_GAME_DELAY_MS = 3000;
    private static final int MAX_NEW_GAME_DELAY_MS = 10000;
    private static final int NEW_GAME_DELAY_STEP_MS = 500;
    private static final int MAX_HASH_MB = 256;

    private Settings() {
    }

    static int wins(Context context) {
        return prefs(context).getInt(KEY_WINS, 0);
    }

    static int draws(Context context) {
        return prefs(context).getInt(KEY_DRAWS, 0);
    }

    static int losses(Context context) {
        return prefs(context).getInt(KEY_LOSSES, 0);
    }

    static void recordWin(Context context) {
        bump(context, KEY_WINS);
    }

    static void recordDraw(Context context) {
        bump(context, KEY_DRAWS);
    }

    static void recordLoss(Context context) {
        bump(context, KEY_LOSSES);
    }

    private static void bump(Context context, String key) {
        SharedPreferences store = prefs(context);
        store.edit().putInt(key, store.getInt(key, 0) + 1).apply();
    }

    static boolean arrowsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ARROWS, true);
    }

    static boolean autoPlay(Context context) {
        return prefs(context).getBoolean(KEY_AUTO, false);
    }

    static void setAutoPlay(Context context, boolean value) {
        prefs(context).edit().putBoolean(KEY_AUTO, value).apply();
    }

    static float overlayX(Context context) {
        return prefs(context).getFloat("overlay_x", -1f);
    }

    static float overlayY(Context context) {
        return prefs(context).getFloat("overlay_y", -1f);
    }

    static void setOverlayPosition(Context context, float x, float y) {
        prefs(context).edit().putFloat("overlay_x", x).putFloat("overlay_y", y).apply();
    }

    static boolean autoNewGame(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_NEW_GAME, false);
    }

    static void setAutoNewGame(Context context, boolean value) {
        prefs(context).edit().putBoolean(KEY_AUTO_NEW_GAME, value).apply();
        Debug.log("setelan", "autoBaru=" + value);
    }

    static int newGameDelayMs(Context context) {
        return clamp(prefs(context).getInt(KEY_NEW_GAME_DELAY, DEFAULT_NEW_GAME_DELAY_MS),
                0, MAX_NEW_GAME_DELAY_MS);
    }

    static boolean autoPuzzle(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_PUZZLE, false);
    }

    static boolean backgroundPlay(Context context) {
        return prefs(context).getBoolean(KEY_BACKGROUND, true);
    }

    /** Diagnostics with the score coloured: green for White, red for Black. */
    private static CharSequence coloredDiagnostics(Context context) {
        String text = BestMoveArrows.diagnostics(context);
        SpannableStringBuilder span = new SpannableStringBuilder(text);
        String marker = "Skor: ";
        int start = text.indexOf(marker);
        if (start < 0) {
            return span;
        }
        int valueStart = start + marker.length();
        int valueEnd = text.indexOf('\n', valueStart);
        if (valueEnd < 0) {
            valueEnd = text.length();
        }
        String value = text.substring(valueStart, valueEnd).trim();
        if (value.isEmpty() || "-".equals(value)) {
            return span;
        }
        int color = value.startsWith("+") ? 0xFF1B5E20
                : value.startsWith("-") ? 0xFFC62828 : 0xFF616161;
        span.setSpan(new ForegroundColorSpan(color), valueStart, valueEnd,
                SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new StyleSpan(Typeface.BOLD), valueStart, valueEnd,
                SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }

    private static String engineLine(Context context) {
        StockfishEngine engine = StockfishEngine.get(context);
        String path = engine.binaryPath();
        return "Engine: " + engine.status() + (path.isEmpty() ? "" : "\n" + path);
    }

    static boolean backgroundSound(Context context) {
        return prefs(context).getBoolean(KEY_BACKGROUND_SOUND, false);
    }

    /** Minimum time between a new position and the automatic move, 0 = off. */
    static int minMoveMs(Context context) {
        return clamp(prefs(context).getInt(KEY_MIN_MOVE_MS, DEFAULT_MIN_MOVE_MS),
                0, MAX_MIN_MOVE_MS);
    }

    static int thinkMs(Context context) {
        return clamp(prefs(context).getInt(KEY_THINK_MS, DEFAULT_THINK_MS),
                MIN_THINK_MS, MAX_THINK_MS);
    }

    /** 0 means "use the thinking time" instead of a fixed depth. */
    static int depth(Context context) {
        return clamp(prefs(context).getInt(KEY_DEPTH, 0), 0, MAX_DEPTH);
    }

    static int threads(Context context) {
        return clamp(prefs(context).getInt(KEY_THREADS, 1), 1, MAX_THREADS);
    }

    static int hashMb(Context context) {
        return clamp(prefs(context).getInt(KEY_HASH_MB, 16), HASH_STEP_MB, MAX_HASH_MB);
    }

    /** Writes a boolean setting coming from the overlay panel. */
    static void setToggle(Context context, String key, boolean value) {
        if (!isBooleanKey(key)) {
            return;
        }
        prefs(context).edit().putBoolean(key, value).apply();
        Debug.log("setelan", key + "=" + value);
    }

    /** Moves a numeric setting one step and returns the stored value. */
    static int stepNumber(Context context, String key, int direction) {
        if (!isNumberKey(key)) {
            return 0;
        }
        SharedPreferences store = prefs(context);
        int current = clamp(store.getInt(key, numberDefault(key)),
                numberMin(key), numberMax(key));
        int next = clamp(current + direction * numberStep(key),
                numberMin(key), numberMax(key));
        store.edit().putInt(key, next).apply();
        Debug.log("setelan", key + "=" + next);
        return next;
    }

    private static boolean isBooleanKey(String key) {
        return KEY_ARROWS.equals(key) || KEY_AUTO.equals(key) || KEY_AUTO_NEW_GAME.equals(key)
                || KEY_AUTO_PUZZLE.equals(key) || KEY_BACKGROUND.equals(key)
                || KEY_BACKGROUND_SOUND.equals(key);
    }

    private static boolean isNumberKey(String key) {
        return KEY_MIN_MOVE_MS.equals(key) || KEY_NEW_GAME_DELAY.equals(key)
                || KEY_THINK_MS.equals(key) || KEY_DEPTH.equals(key)
                || KEY_THREADS.equals(key) || KEY_HASH_MB.equals(key);
    }

    private static int numberDefault(String key) {
        if (KEY_MIN_MOVE_MS.equals(key)) {
            return DEFAULT_MIN_MOVE_MS;
        }
        if (KEY_NEW_GAME_DELAY.equals(key)) {
            return DEFAULT_NEW_GAME_DELAY_MS;
        }
        if (KEY_THINK_MS.equals(key)) {
            return DEFAULT_THINK_MS;
        }
        if (KEY_THREADS.equals(key)) {
            return 1;
        }
        if (KEY_HASH_MB.equals(key)) {
            return 16;
        }
        return 0;
    }

    private static int numberMin(String key) {
        if (KEY_THINK_MS.equals(key)) {
            return MIN_THINK_MS;
        }
        if (KEY_THREADS.equals(key)) {
            return 1;
        }
        if (KEY_HASH_MB.equals(key)) {
            return HASH_STEP_MB;
        }
        return 0;
    }

    private static int numberMax(String key) {
        if (KEY_MIN_MOVE_MS.equals(key)) {
            return MAX_MIN_MOVE_MS;
        }
        if (KEY_NEW_GAME_DELAY.equals(key)) {
            return MAX_NEW_GAME_DELAY_MS;
        }
        if (KEY_THINK_MS.equals(key)) {
            return MAX_THINK_MS;
        }
        if (KEY_DEPTH.equals(key)) {
            return MAX_DEPTH;
        }
        if (KEY_THREADS.equals(key)) {
            return MAX_THREADS;
        }
        if (KEY_HASH_MB.equals(key)) {
            return MAX_HASH_MB;
        }
        return 100;
    }

    private static int numberStep(String key) {
        if (KEY_MIN_MOVE_MS.equals(key)) {
            return MIN_MOVE_STEP_MS;
        }
        if (KEY_NEW_GAME_DELAY.equals(key)) {
            return NEW_GAME_DELAY_STEP_MS;
        }
        if (KEY_THINK_MS.equals(key)) {
            return 100;
        }
        if (KEY_HASH_MB.equals(key)) {
            return HASH_STEP_MB;
        }
        return 1;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static volatile boolean dialogOpen;
    private static java.lang.ref.WeakReference<AlertDialog> openDialog =
            new java.lang.ref.WeakReference<AlertDialog>(null);

    static void showDialog(final Context context) {
        AlertDialog previous = openDialog.get();
        if (previous != null) {
            boolean showing = false;
            try {
                showing = previous.isShowing();
            } catch (Throwable ignored) {
            }
            if (showing) {
                Debug.log("setelan", "sudah terbuka");
                return;
            }
            openDialog = new java.lang.ref.WeakReference<AlertDialog>(null);
        }
        dialogOpen = true;
        Debug.attach(context);
        final SharedPreferences prefs = prefs(context);
        Debug.log("setelan", "buka autoBaru=" + prefs.getBoolean(KEY_AUTO_NEW_GAME, false));
        int padding = dp(context, 20);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(padding, padding, padding, padding);

        final CheckBox enable = new CheckBox(context);
        enable.setText("Tampilkan panah langkah terbaik");
        enable.setChecked(prefs.getBoolean(KEY_ARROWS, true));
        box.addView(enable);

        final CheckBox auto = new CheckBox(context);
        auto.setText("Terapkan langkah terbaik otomatis");
        auto.setChecked(autoPlay(context));
        box.addView(auto);

        final TextView minMoveLabel = new TextView(context);
        minMoveLabel.setText(minMoveText(minMoveMs(context)));
        box.addView(minMoveLabel);

        final SeekBar minMove = new SeekBar(context);
        minMove.setMax(MAX_MIN_MOVE_MS / MIN_MOVE_STEP_MS);
        minMove.setProgress(minMoveMs(context) / MIN_MOVE_STEP_MS);
        minMove.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                minMoveLabel.setText(minMoveText(progress * MIN_MOVE_STEP_MS));
            }
        });
        box.addView(minMove);

        final CheckBox autoNew = new CheckBox(context);
        autoNew.setText("Mulai permainan baru otomatis setelah selesai");
        autoNew.setChecked(autoNewGame(context));
        autoNew.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                setAutoNewGame(button.getContext(), checked);
            }
        });
        box.addView(autoNew);

        final TextView newGameLabel = new TextView(context);
        newGameLabel.setText(newGameText(newGameDelayMs(context)));
        box.addView(newGameLabel);

        final SeekBar newGameDelay = new SeekBar(context);
        newGameDelay.setMax(MAX_NEW_GAME_DELAY_MS / NEW_GAME_DELAY_STEP_MS);
        newGameDelay.setProgress(newGameDelayMs(context) / NEW_GAME_DELAY_STEP_MS);
        newGameDelay.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                newGameLabel.setText(newGameText(progress * NEW_GAME_DELAY_STEP_MS));
            }
        });
        box.addView(newGameDelay);

        final CheckBox autoPuzzle = new CheckBox(context);
        autoPuzzle.setText("Selesaikan puzzle otomatis");
        autoPuzzle.setChecked(autoPuzzle(context));
        box.addView(autoPuzzle);

        final CheckBox background = new CheckBox(context);
        background.setText("Lanjut bertanding saat aplikasi di latar belakang");
        background.setChecked(backgroundPlay(context));
        box.addView(background);

        final CheckBox backgroundSound = new CheckBox(context);
        backgroundSound.setText("Bunyikan langkah saat di latar belakang");
        backgroundSound.setChecked(backgroundSound(context));
        box.addView(backgroundSound);

        final TextView thinkLabel = new TextView(context);
        thinkLabel.setText("Waktu pikir: " + thinkMs(context) + " ms");
        box.addView(thinkLabel);

        final SeekBar think = new SeekBar(context);
        think.setMax((MAX_THINK_MS - MIN_THINK_MS) / 100);
        think.setProgress((thinkMs(context) - MIN_THINK_MS) / 100);
        think.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                thinkLabel.setText("Waktu pikir: " + (MIN_THINK_MS + progress * 100) + " ms");
            }
        });
        box.addView(think);

        final TextView depthLabel = new TextView(context);
        depthLabel.setText(depthLabel(depth(context)));
        box.addView(depthLabel);

        final SeekBar depth = new SeekBar(context);
        depth.setMax(MAX_DEPTH);
        depth.setProgress(depth(context));
        depth.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                depthLabel.setText(depthLabel(progress));
                boolean auto = progress == 0;
                think.setEnabled(auto);
                thinkLabel.setAlpha(auto ? 1f : 0.4f);
            }
        });
        box.addView(depth);

        boolean autoDepth = depth(context) == 0;
        think.setEnabled(autoDepth);
        thinkLabel.setAlpha(autoDepth ? 1f : 0.4f);

        final TextView threadsLabel = new TextView(context);
        threadsLabel.setText("Thread: " + threads(context));
        box.addView(threadsLabel);

        final SeekBar threads = new SeekBar(context);
        threads.setMax(MAX_THREADS - 1);
        threads.setProgress(threads(context) - 1);
        threads.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                threadsLabel.setText("Thread: " + (progress + 1));
            }
        });
        box.addView(threads);

        final TextView hashLabel = new TextView(context);
        hashLabel.setText("Hash: " + hashMb(context) + " MB");
        box.addView(hashLabel);

        final SeekBar hash = new SeekBar(context);
        hash.setMax(MAX_HASH_MB / HASH_STEP_MB - 1);
        hash.setProgress(hashMb(context) / HASH_STEP_MB - 1);
        hash.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                hashLabel.setText("Hash: " + ((progress + 1) * HASH_STEP_MB) + " MB");
            }
        });
        box.addView(hash);

        final TextView status = new TextView(context);
        status.setText(engineLine(context));
        status.setPadding(0, padding, 0, 0);
        box.addView(status);

        final Handler handler = new Handler(Looper.getMainLooper());
        Button test = new Button(context);
        test.setText("Muat ulang / tes engine");
        test.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                StockfishEngine.get(context).restart();
                status.setText("Engine: memulai...");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String result = StockfishEngine.get(context).test();
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                status.setText(engineLine(context));
                            }
                        });
                    }
                }, "copyfen-sf-test").start();
            }
        });
        box.addView(test);

        final TextView diagnostics = new TextView(context);
        diagnostics.setText(coloredDiagnostics(context));
        diagnostics.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        diagnostics.setPadding(0, dp(context, 12), 0, 0);
        box.addView(diagnostics, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button analyze = new Button(context);
        analyze.setText("Analisa posisi sekarang");
        analyze.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                status.setText("Engine: menganalisa...");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String move = BestMoveArrows.analyzeNow(context);
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                status.setText(move == null
                                        ? "Stockfish 11: gagal / FEN belum terbaca"
                                        : "Stockfish 11: langkah terbaik " + move);
                                diagnostics.setText(coloredDiagnostics(context));
                            }
                        });
                    }
                }, "copyfen-sf-now").start();
            }
        });
        box.addView(analyze);

        TextView logLabel = new TextView(context);
        logLabel.setText("Log alur (terbaru di bawah)");
        logLabel.setPadding(0, dp(context, 14), 0, dp(context, 4));
        box.addView(logLabel);

        final TextView logView = new TextView(context);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setText(Debug.dump(60));
        final ScrollView logScroll = new ScrollView(context);
        logScroll.addView(logView);
        box.addView(logScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 220)));

        LinearLayout logButtons = new LinearLayout(context);
        logButtons.setOrientation(LinearLayout.HORIZONTAL);
        Button refreshLog = new Button(context);
        refreshLog.setText("Segarkan");
        Button copyLog = new Button(context);
        copyLog.setText("Salin");
        Button clearLog = new Button(context);
        clearLog.setText("Bersihkan");
        logButtons.addView(refreshLog);
        logButtons.addView(copyLog);
        logButtons.addView(clearLog);
        box.addView(logButtons);

        refreshLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                logView.setText(Debug.dump(60));
            }
        });
        copyLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager) v.getContext()
                                    .getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(
                            android.content.ClipData.newPlainText("CopyFen log",
                                    BestMoveArrows.diagnostics(v.getContext())
                                            + "\n--- log ---\n" + Debug.dump(1000)));
                    Toast.makeText(v.getContext(), "Log disalin", Toast.LENGTH_SHORT).show();
                } catch (Throwable t) {
                    Toast.makeText(v.getContext(), "Gagal menyalin", Toast.LENGTH_SHORT).show();
                }
            }
        });
        clearLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Debug.clear();
                logView.setText(Debug.dump(60));
            }
        });

        ScrollView scroll = new ScrollView(context);
        scroll.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle("Pengaturan panah")
                .setView(scroll)
                .setPositiveButton("Simpan", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Debug.log("setelan", "simpan autoBaru="
                                + prefs.getBoolean(KEY_AUTO_NEW_GAME, false));
                        prefs.edit()
                                .putBoolean(KEY_ARROWS, enable.isChecked())
                                .putBoolean(KEY_AUTO, auto.isChecked())
                                .putInt(KEY_MIN_MOVE_MS,
                                        minMove.getProgress() * MIN_MOVE_STEP_MS)
                                .putBoolean(KEY_AUTO_NEW_GAME,
                                        prefs.getBoolean(KEY_AUTO_NEW_GAME, false))
                                .putInt(KEY_NEW_GAME_DELAY,
                                        newGameDelay.getProgress() * NEW_GAME_DELAY_STEP_MS)
                                .putBoolean(KEY_AUTO_PUZZLE, autoPuzzle.isChecked())
                                .putBoolean(KEY_BACKGROUND, background.isChecked())
                                .putBoolean(KEY_BACKGROUND_SOUND, backgroundSound.isChecked())
                                .putInt(KEY_THINK_MS, MIN_THINK_MS + think.getProgress() * 100)
                                .putInt(KEY_DEPTH, depth.getProgress())
                                .putInt(KEY_THREADS, threads.getProgress() + 1)
                                .putInt(KEY_HASH_MB, (hash.getProgress() + 1) * HASH_STEP_MB)
                                .apply();
                        BestMoveArrows.onSettingsChanged(context);
                    }
                })
                .setNegativeButton("Batal", null)
                .create();

        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                diagnostics.setText(coloredDiagnostics(context));
                status.setText(engineLine(context));
                logView.setText(Debug.dump(60));
                logScroll.post(new Runnable() {
                    @Override
                    public void run() {
                        logScroll.fullScroll(View.FOCUS_DOWN);
                    }
                });
                handler.postDelayed(this, 500);
            }
        };
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface ignored) {
                handler.post(refresh);
            }
        });
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface ignored) {
                handler.removeCallbacks(refresh);
                dialogOpen = false;
            }
        });
        openDialog = new java.lang.ref.WeakReference<AlertDialog>(dialog);
        try {
            dialog.show();
        } catch (Throwable t) {
            dialogOpen = false;
            openDialog = new java.lang.ref.WeakReference<AlertDialog>(null);
            Debug.log("setelan", "gagal tampil " + t.getClass().getSimpleName());
        }
    }

    private static String newGameText(int value) {
        return "Jeda permainan baru: " + value + " ms";
    }

    private static String minMoveText(int value) {
        return value <= 0
                ? "Jeda minimal jalan: langsung"
                : "Jeda minimal jalan: " + value + " ms";
    }

    private static String depthLabel(int depth) {
        return depth == 0
                ? "Kedalaman: otomatis (pakai waktu pikir)"
                : "Kedalaman: " + depth + " ply";
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private abstract static class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar bar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar bar) {
        }
    }
}
