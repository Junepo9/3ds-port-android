package com.junepo9.ports3ds;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.util.Log;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.junepo9.ports3ds.core.CartImage;
import com.junepo9.ports3ds.core.CoreStatus;

import java.util.Locale;

/**
 * Frontend shell for the 3DS Android port.
 *
 * Version 0.2 contains a working input layer and the first stage of the emulator core:
 * the loader, which parses NCSD, NCCH and ExeFS headers out of the user's own file and
 * reports exactly what it found. There is no CPU yet, so nothing is executed; the screen
 * says so instead of showing a fake boot.
 */
public class MainActivity extends Activity {

    private static final String TAG = "3DSPort";
    private static final int REQ_OPEN_GAME = 1001;

    private FrameLayout root;
    private LinearLayout landing;
    private TextView statusLine;
    private GamepadView gamepad;
    private CartImage.Report lastReport;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyImmersive();

        root = (FrameLayout) findViewById(R.id.root);
        landing = (LinearLayout) findViewById(R.id.landing);
        statusLine = (TextView) findViewById(R.id.status_line);

        findViewById(R.id.btn_pick).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickGame();
            }
        });
        findViewById(R.id.btn_info).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDeviceReport();
            }
        });
        findViewById(R.id.btn_core).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCoreStatus();
            }
        });

        ((TextView) findViewById(R.id.footer)).setText(buildFooter());
    }

    private String buildFooter() {
        String version = "0.2-core";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        return "Build " + version + " · loader + input · no CPU, GPU or audio yet · "
                + "no ROMs, keys or firmware bundled";
    }

    private void applyImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    private void pickGame() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_OPEN_GAME);
        } catch (Exception e) {
            Log.w(TAG, "no document picker", e);
            statusLine.setText("No file picker available on this device.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_OPEN_GAME || resultCode != RESULT_OK || data == null) {
            return;
        }
        final Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // Not fatal: the URI still works for this session.
        }

        statusLine.setText("Loading cartridge headers\u2026");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final GameProbe.Result result = GameProbe.inspect(getContentResolver(), uri);
                CartImage.Report report = null;
                try {
                    UriCartSource source = UriCartSource.open(getContentResolver(), uri);
                    try {
                        report = CartImage.probe(source);
                    } finally {
                        source.close();
                    }
                } catch (Exception e) {
                    Log.w(TAG, "loader could not read the file", e);
                }
                final CartImage.Report cart = report;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        onLoaded(result, cart);
                    }
                });
            }
        }, "core-loader").start();
    }

    private void onLoaded(GameProbe.Result r, CartImage.Report cart) {
        Log.i(TAG, "file: " + r.describe());
        if (cart != null) {
            Log.i(TAG, "core: " + cart.describe());
        }
        lastReport = cart;

        statusLine.setText(CoreStatus.headline(cart));

        StringBuilder body = new StringBuilder();
        body.append(r.name).append(" \u00b7 ").append(sizeText(r.size)).append("\n\n");
        body.append(cart != null ? cart.describe() : r.describe()).append('\n');
        body.append(CoreStatus.bootBlocker(cart));

        new AlertDialog.Builder(this)
                .setTitle("Core: loader report")
                .setMessage(body.toString())
                .setPositiveButton("Open viewport", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        openSession(r, cart);
                    }
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void openSession(GameProbe.Result r, CartImage.Report cart) {
        if (gamepad == null) {
            gamepad = new GamepadView(this);
            gamepad.setListener(new GamepadView.Listener() {
                @Override
                public void onButton(String label, boolean pressed) {
                    if (pressed) {
                        Log.i(TAG, "input: " + label);
                    }
                }
            });
        }

        String meta = cart != null && cart.executable() != null
                ? "loaded \u00b7 " + (cart.executable().productCode != null
                ? cart.executable().productCode : "unknown title")
                : r.describe();

        gamepad.setGame(
                r.name,
                meta + " \u00b7 " + sizeText(r.size),
                "no CPU yet \u2014 controls recorded, nothing executed");

        if (gamepad.getParent() == null) {
            root.addView(gamepad, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        gamepad.bringToFront();
        gamepad.requestLayout();
        landing.setVisibility(View.GONE);
        gamepad.requestFocus();
    }

    private void closeSession() {
        if (gamepad != null && gamepad.getParent() != null) {
            root.removeView(gamepad);
        }
        landing.setVisibility(View.VISIBLE);
        statusLine.setText(R.string.status_idle);
    }

    @Override
    public void onBackPressed() {
        if (gamepad != null && gamepad.getParent() != null) {
            closeSession();
            return;
        }
        super.onBackPressed();
    }

    private void showCoreStatus() {
        StringBuilder body = new StringBuilder();
        body.append("Core ").append(CoreStatus.VERSION).append("\n\n");
        body.append(CoreStatus.report());
        if (lastReport != null) {
            body.append('\n').append(CoreStatus.bootBlocker(lastReport));
        }
        new AlertDialog.Builder(this)
                .setTitle("Core status")
                .setMessage(body.toString())
                .setPositiveButton(R.string.close, null)
                .show();
    }

    private void showDeviceReport() {
        new AlertDialog.Builder(this)
                .setTitle("Device report")
                .setMessage(DeviceInfo.report(this))
                .setPositiveButton(R.string.close, null)
                .show();
    }

    static String sizeText(long bytes) {
        if (bytes < 0) {
            return "size unknown";
        }
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024.0) {
            return String.format(Locale.US, "%.2f GB", mb / 1024.0);
        }
        return String.format(Locale.US, "%.1f MB", mb);
    }
}
