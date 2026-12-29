package dev.kagonn.copyfen;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Settings panel drawn above other apps. Values are read from and written to the
 * host app through broadcasts, because the preferences live in its process.
 */
final class OverlayPanel {

    interface Host {
        void sendCommand(String key, String value);

        void openHost();

        void closePanel();
    }

    private final Context context;
    private final Host host;
    private final LinearLayout root;
    private final LinearLayout header;
    private final TextView hint;

    private final CheckBox arrows;
    private final CheckBox auto;
    private final CheckBox puzzle;
    private final CheckBox background;
    private final CheckBox sound;

    private final SeekBar minMove;
    private final TextView minMoveLabel;
    private final SeekBar think;
    private final TextView thinkLabel;
    private final SeekBar depth;
    private final TextView depthLabel;
    private final SeekBar threads;
    private final TextView threadsLabel;
    private final SeekBar hash;
    private final TextView hashLabel;

    private boolean binding;

    OverlayPanel(Context context, Host host) {
        this.context = context;
        this.host = host;

        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable panelBackground = new GradientDrawable();
        panelBackground.setColor(0xF21F2124);
        panelBackground.setCornerRadius(dp(12));
        panelBackground.setStroke(dp(1), 0xFF3F8F45);
        root.setBackground(panelBackground);
        int pad = dp(12);
        root.setPadding(pad, dp(6), pad, pad);

        header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = new TextView(context);
        title.setText("Copy FEN");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView app = new TextView(context);
        app.setText("Buka app");
        app.setTextColor(0xFF8BC34A);
        app.setTextSize(13);
        app.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                OverlayPanel.this.host.openHost();
            }
        });
        header.addView(app);
        TextView close = new TextView(context);
        close.setText("  \u2715  ");
        close.setTextColor(Color.WHITE);
        close.setTextSize(16);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                OverlayPanel.this.host.closePanel();
            }
        });
        header.addView(close);
        root.addView(header);

        hint = new TextView(context);
        hint.setText("Menyambung ke CheckMate...");
        hint.setTextColor(0xFFFFB74D);
        hint.setTextSize(11);
        root.addView(hint);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        arrows = check(content, "Panah langkah terbaik", true, "arrows");
        auto = check(content, "Terapkan langkah otomatis", false, "auto");
        puzzle = check(content, "Selesaikan puzzle otomatis", false, "auto_puzzle");
        background = check(content, "Lanjut saat di latar belakang", true, "background");
        sound = check(content, "Suara langkah di latar belakang", false, "background_sound");

        minMoveLabel = label(content, "");
        minMove = seek(content, 0, 20, new Step() {
            @Override
            public void onStep(int progress) {
                minMoveLabel.setText(minMoveText(progress * 250));
                send("min_move_ms", progress * 250);
            }
        });
        minMoveLabel.setText(minMoveText(1000));

        thinkLabel = label(content, "");
        think = seek(content, 0, 19, new Step() {
            @Override
            public void onStep(int progress) {
                thinkLabel.setText("Waktu pikir: " + (100 + progress * 100) + " ms");
                send("think_ms", 100 + progress * 100);
            }
        });
        thinkLabel.setText("Waktu pikir: 600 ms");

        depthLabel = label(content, "");
        depth = seek(content, 0, 24, new Step() {
            @Override
            public void onStep(int progress) {
                depthLabel.setText(progress == 0
                        ? "Kedalaman: otomatis" : "Kedalaman: " + progress + " ply");
                send("depth", progress);
            }
        });
        depthLabel.setText("Kedalaman: otomatis");

        threadsLabel = label(content, "");
        threads = seek(content, 0, 7, new Step() {
            @Override
            public void onStep(int progress) {
                threadsLabel.setText("Thread: " + (progress + 1));
                send("threads", progress + 1);
            }
        });
        threadsLabel.setText("Thread: 1");

        hashLabel = label(content, "");
        hash = seek(content, 0, 31, new Step() {
            @Override
            public void onStep(int progress) {
                hashLabel.setText("Hash: " + ((progress + 1) * 8) + " MB");
                send("hash_mb", (progress + 1) * 8);
            }
        });
        hashLabel.setText("Hash: 16 MB");

        MaxScrollView scroll = new MaxScrollView(context, dp(360));
        scroll.addView(content);
        root.addView(scroll);
    }

    View view() {
        return root;
    }

    View header() {
        return header;
    }

    /** Applies the values the host reported. */
    void update(Intent state) {
        binding = true;
        arrows.setChecked(state.getBooleanExtra("arrows", true));
        auto.setChecked(state.getBooleanExtra("auto", false));
        puzzle.setChecked(state.getBooleanExtra("auto_puzzle", false));
        background.setChecked(state.getBooleanExtra("background", true));
        sound.setChecked(state.getBooleanExtra("background_sound", false));

        minMove.setProgress(state.getIntExtra("min_move_ms", 1000) / 250);
        minMoveLabel.setText(minMoveText(state.getIntExtra("min_move_ms", 1000)));

        think.setProgress((state.getIntExtra("think_ms", 600) - 100) / 100);
        thinkLabel.setText("Waktu pikir: " + state.getIntExtra("think_ms", 600) + " ms");

        depth.setProgress(state.getIntExtra("depth", 0));
        depthLabel.setText(state.getIntExtra("depth", 0) == 0
                ? "Kedalaman: otomatis"
                : "Kedalaman: " + state.getIntExtra("depth", 0) + " ply");

        threads.setProgress(state.getIntExtra("threads", 1) - 1);
        threadsLabel.setText("Thread: " + state.getIntExtra("threads", 1));

        hash.setProgress(state.getIntExtra("hash_mb", 16) / 8 - 1);
        hashLabel.setText("Hash: " + state.getIntExtra("hash_mb", 16) + " MB");

        binding = false;
        hint.setText("Tersambung ke CheckMate");
        hint.setTextColor(0xFF8BC34A);
    }

    void showHint(String text) {
        hint.setText(text);
        hint.setTextColor(0xFFFFB74D);
    }

    private void send(String key, int value) {
        if (!binding) {
            host.sendCommand(key, String.valueOf(value));
        }
    }

    private void send(String key, boolean value) {
        if (!binding) {
            host.sendCommand(key, String.valueOf(value));
        }
    }

    private CheckBox check(LinearLayout parent, String text, boolean checked,
                           final String key) {
        CheckBox box = new CheckBox(context);
        box.setText(text);
        box.setTextColor(0xFFE0E0E0);
        box.setChecked(checked);
        box.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton button, boolean value) {
                send(key, value);
            }
        });
        parent.addView(box);
        return box;
    }

    private TextView label(LinearLayout parent, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(0xFFBDBDBD);
        view.setTextSize(12);
        view.setPadding(0, dp(6), 0, 0);
        parent.addView(view);
        return view;
    }

    private SeekBar seek(LinearLayout parent, int max, final int ignored, final Step step) {
        SeekBar bar = new SeekBar(context);
        bar.setMax(max);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    step.onStep(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        parent.addView(bar);
        return bar;
    }

    private String minMoveText(int value) {
        return value <= 0 ? "Jeda minimal: langsung" : "Jeda minimal: " + value + " ms";
    }

    private int dp(int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density);
    }

    private interface Step {
        void onStep(int progress);
    }

    private static final class MaxScrollView extends ScrollView {
        private final int maxHeight;

        MaxScrollView(Context context, int maxHeight) {
            super(context);
            this.maxHeight = maxHeight;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            if (getMeasuredHeight() > maxHeight) {
                setMeasuredDimension(getMeasuredWidth(), maxHeight);
            }
        }
    }
}
