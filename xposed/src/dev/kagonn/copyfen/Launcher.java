package dev.kagonn.copyfen;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Grants the overlay permission and starts or stops the floating icon. */
public final class Launcher extends Activity {

    private TextView info;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);

        info = new TextView(this);
        info.setText("Ikon mengambang tampil di atas semua aplikasi. Ketuk ikon "
                + "untuk membuka pengaturan modul.");
        box.addView(info);

        Button permission = new Button(this);
        permission.setText("1. Izinkan tampil di atas aplikasi");
        permission.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                try {
                    startActivity(intent);
                } catch (Throwable t) {
                    info.setText("Buka Pengaturan > Aplikasi > izin tampil di atas aplikasi.");
                }
            }
        });
        box.addView(permission);

        Button start = new Button(this);
        start.setText("2. Mulai ikon mengambang");
        start.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(Launcher.this)) {
                    info.setText("Izin 'tampil di atas aplikasi' belum diberikan.");
                    return;
                }
                startService(new Intent(Launcher.this, OverlayService.class));
                info.setText("Ikon mengambang aktif.");
            }
        });
        box.addView(start);

        Button stop = new Button(this);
        stop.setText("Hentikan ikon");
        stop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                stopService(new Intent(Launcher.this, OverlayService.class));
                info.setText("Ikon mengambang dihentikan.");
            }
        });
        box.addView(stop);

        setContentView(box);
    }
}
