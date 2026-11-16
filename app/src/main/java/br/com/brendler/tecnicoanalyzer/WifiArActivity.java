package br.com.brendler.tecnicoanalyzer;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * RSSI "no ar": prévia da câmera com manchas de calor do Wi-Fi fixadas na direção em que foram
 * medidas (giroscópio/bússola), no espírito do Signal Mapper do Wi-Fi Man.
 *
 * <p>Sem ARCore não há ancoragem no espaço (o tablet não é certificado): o rótulo guarda o par
 * (yaw, pitch) do momento e é reprojetado conforme você gira o aparelho. Andar para frente não
 * desloca a mancha — é uma aproximação, não um mapa métrico.
 *
 * <p>Verde = sinal bom, amarelo = regular, vermelho = fraco (mesmas faixas do restante do app).
 */
public class WifiArActivity extends Activity implements SensorEventListener, SurfaceHolder.Callback {

    private static final int REQ_CAMERA = 51;
    /** Abertura aproximada da câmera traseira, usada só para projetar os rótulos. */
    private static final float H_FOV_DEG = 66f;
    private static final float V_FOV_DEG = 42f;

    private static final class Blob {
        final float yaw;
        final float pitch;
        final int rssi;

        Blob(float yaw, float pitch, int rssi) {
            this.yaw = yaw;
            this.pitch = pitch;
            this.rssi = rssi;
        }
    }

    private final List<Blob> blobs = new ArrayList<Blob>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private SurfaceView preview;
    private ArOverlay overlay;
    private TextView ssidView, rssiView, phyView, countView;
    private Camera camera;
    private SensorManager sensors;
    private WifiManager wifi;
    private float yaw, pitch;
    private int currentRssi = -127;
    private boolean opened;
    private int lensFacing = Camera.CameraInfo.CAMERA_FACING_BACK;
    private View bottomPanel;
    private int sensorOrientation = 90;

    private final Runnable sampler = new Runnable() {
        @Override public void run() {
            readWifi();
            handler.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sensors != null) {
            Sensor rotation = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (rotation != null) {
                sensors.registerListener(this, rotation, SensorManager.SENSOR_DELAY_GAME);
            }
        }
        handler.post(sampler);
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(sampler);
        if (sensors != null) sensors.unregisterListener(this);
        releaseCamera();
        super.onPause();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0E11);

        preview = new SurfaceView(this);
        preview.getHolder().addCallback(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        overlay = new ArOverlay();
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable topBg = new GradientDrawable();
        topBg.setColor(0xCC0B0E11);
        topBg.setCornerRadius(dp(14));
        top.setBackground(topBg);
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(-1, -2);
        topLp.setMargins(dp(12), dp(12), dp(12), 0);
        root.addView(top, topLp);

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        ssidView = new TextView(this);
        ssidView.setText("—");
        ssidView.setTextColor(0xFFF1F2F4);
        ssidView.setTextSize(16);
        rssiView = new TextView(this);
        rssiView.setText("—");
        rssiView.setTextSize(24);
        rssiView.setTextColor(0xFFF1F2F4);
        line.addView(ssidView, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(rssiView);
        top.addView(line);

        phyView = new TextView(this);
        phyView.setTextColor(0xFFAAAFB8);
        phyView.setTextSize(12);
        top.addView(phyView);

        countView = new TextView(this);
        countView.setTextColor(0xFFAAAFB8);
        countView.setTextSize(12);
        countView.setText("Nenhum ponto fixado");
        top.addView(countView);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(12), dp(10), dp(12), dp(14));
        GradientDrawable bottomBg = new GradientDrawable();
        bottomBg.setColor(0xCC0B0E11);
        bottomBg.setCornerRadius(dp(14));
        bottom.setBackground(bottomBg);
        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(-1, -2);
        bottomLp.gravity = Gravity.BOTTOM;
        bottomLp.setMargins(dp(12), 0, dp(12), dp(12));
        root.addView(bottom, bottomLp);
        bottomPanel = bottom;

        // Duas linhas de dois botões: cabe no celular em retrato e também no tablet.
        Button pin = makeButton("Fixar ponto", true);
        pin.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pinPoint(); }
        });
        Button clear = makeButton("Limpar", false);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { blobs.clear(); updateCount(); overlay.invalidate(); }
        });
        Button flip = makeButton("Virar câmera", false);
        flip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchCamera(); }
        });
        Button close = makeButton("Sair", false);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout firstRow = new LinearLayout(this);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, -2, 1);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, -2, 1);
        p2.leftMargin = dp(6);
        firstRow.addView(pin, p1);
        firstRow.addView(clear, p2);
        bottom.addView(firstRow);
        LinearLayout secondRow = new LinearLayout(this);
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(0, -2, 1);
        LinearLayout.LayoutParams p4 = new LinearLayout.LayoutParams(0, -2, 1);
        p3.topMargin = dp(6); p3.rightMargin = dp(6);
        p4.topMargin = dp(6);
        secondRow.addView(flip, p3);
        secondRow.addView(close, p4);
        bottom.addView(secondRow);

        TextView hint = new TextView(this);
        hint.setText("Aponte para o ambiente e toque em Fixar ponto em cada local. Gire o aparelho: os pontos ficam na direção em que foram medidos.");
        hint.setTextColor(0xFFAAAFB8);
        hint.setTextSize(11);
        hint.setPadding(0, dp(8), 0, 0);
        bottom.addView(hint);

        return root;
    }

    private Button makeButton(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(primary ? 0xFF262A31 : 0xFF1A2127);
        bg.setStroke(dp(1), 0xFF2F3137);
        b.setBackground(bg);
        b.setTextColor(0xFFF1F2F4);
        return b;
    }

    private void updateCount() {
        if (countView == null) return;
        countView.setText(blobs.isEmpty() ? "Nenhum ponto fixado"
                : blobs.size() + (blobs.size() == 1 ? " ponto fixado" : " pontos fixados"));
    }

    // ------------------------------------------------------------------ Wi-Fi

    @SuppressWarnings("deprecation")
    private void readWifi() {
        WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
        if (info == null || info.getFrequency() <= 0) {
            currentRssi = -127;
            if (ssidView != null) ssidView.setText("Sem Wi-Fi conectado");
            if (rssiView != null) {
                rssiView.setText("—");
                rssiView.setTextColor(0xFF7D828C);
            }
            if (phyView != null) phyView.setText("Conecte ao Wi-Fi que vai mapear.");
            return;
        }
        currentRssi = info.getRssi();
        String ssid = info.getSSID();
        if (ssid == null || ssid.equals("<unknown ssid>")) ssid = "Wi-Fi conectado";
        ssidView.setText(ssid.replace("\"", ""));
        rssiView.setText(currentRssi + " dBm");
        rssiView.setTextColor(signalColor(currentRssi));
        phyView.setText(String.format(Locale.US, "↓ %d  ↑ %d Mbps · %s · canal %d · AP %s",
                info.getRxLinkSpeedMbps(), info.getTxLinkSpeedMbps(),
                bandLabel(info.getFrequency()),
                NetUtils.channel(info.getFrequency()), accessPoint(info.getBSSID())));
    }

    private static String bandLabel(int frequency) {
        if (frequency >= 5925 && frequency <= 7125) return "6 GHz";
        if (frequency >= 4900) return "5 GHz";
        return "2,4 GHz";
    }

    private static String accessPoint(String bssid) {
        return bssid == null || bssid.equals("02:00:00:00:00:00") ? "—" : bssid;
    }

    private int signalColor(int rssi) {
        if (rssi >= -60) return 0xFF3DCB7A;
        if (rssi >= -70) return 0xFFE8B04A;
        return 0xFFEF5A5F;
    }

    private void pinPoint() {
        if (currentRssi == -127) {
            Toast.makeText(this, "Sem Wi-Fi conectado para medir.", Toast.LENGTH_SHORT).show();
            return;
        }
        blobs.add(new Blob(yaw, pitch, currentRssi));
        updateCount();
        overlay.invalidate();
    }

    // ------------------------------------------------------------------ sensores

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR) return;
        float[] matrix = new float[9];
        SensorManager.getRotationMatrixFromVector(matrix, event.values);
        float[] orientation = new float[3];
        SensorManager.getOrientation(matrix, orientation);
        yaw = (float) Math.toDegrees(orientation[0]);
        pitch = (float) Math.toDegrees(orientation[1]);
        if (overlay != null) overlay.invalidate();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ------------------------------------------------------------------ câmera

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
    }

    @SuppressWarnings("deprecation")
    private void openCamera() {
        if (opened || preview == null || preview.getHolder().getSurface() == null) return;
        try {
            int id = cameraId(lensFacing);
            if (id < 0) id = cameraId(Camera.CameraInfo.CAMERA_FACING_BACK);
            camera = id >= 0 ? Camera.open(id) : Camera.open();
            Camera.Parameters parameters = camera.getParameters();
            Camera.Size size = bestPreviewSize(parameters.getSupportedPreviewSizes(), 1280, 720);
            if (size != null) parameters.setPreviewSize(size.width, size.height);
            camera.setParameters(parameters);
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(id >= 0 ? id : 0, info);
            sensorOrientation = info.orientation;
            applyDisplayOrientation();
            camera.setPreviewDisplay(preview.getHolder());
            camera.startPreview();
            opened = true;
        } catch (Exception e) {
            if (camera != null) {
                camera.release();
                camera = null;
            }
            opened = false;
            Toast.makeText(this, "Câmera indisponível: " + e.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    @SuppressWarnings("deprecation")
    private void applyDisplayOrientation() {
        if (camera == null) return;
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        int degrees = rotation == android.view.Surface.ROTATION_90 ? 90
                : rotation == android.view.Surface.ROTATION_180 ? 180
                : rotation == android.view.Surface.ROTATION_270 ? 270 : 0;
        int displayOrientation;
        if (lensFacing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
            displayOrientation = (sensorOrientation + degrees) % 360;
            displayOrientation = (360 - displayOrientation) % 360;
        } else {
            displayOrientation = (sensorOrientation - degrees + 360) % 360;
        }
        try { camera.setDisplayOrientation(displayOrientation); } catch (Exception ignored) { }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyDisplayOrientation();
        if (overlay != null) overlay.invalidate();
    }

    @SuppressWarnings("deprecation")
    private int cameraId(int facing) {
        int count = Camera.getNumberOfCameras();
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < count; i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == facing) return i;
        }
        return -1;
    }

    @SuppressWarnings("deprecation")
    private static Camera.Size bestPreviewSize(List<Camera.Size> sizes, int wantWidth, int wantHeight) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size best = null;
        long bestDiff = Long.MAX_VALUE;
        for (Camera.Size size : sizes) {
            long diff = Math.abs((long) size.width - wantWidth) + Math.abs((long) size.height - wantHeight);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = size;
            }
        }
        return best;
    }

    private void switchCamera() {
        lensFacing = lensFacing == Camera.CameraInfo.CAMERA_FACING_BACK
                ? Camera.CameraInfo.CAMERA_FACING_FRONT
                : Camera.CameraInfo.CAMERA_FACING_BACK;
        releaseCamera();
        openCamera();
        Toast.makeText(this, lensFacing == Camera.CameraInfo.CAMERA_FACING_FRONT
                ? "Câmera frontal" : "Câmera traseira", Toast.LENGTH_SHORT).show();
    }

    private void releaseCamera() {
        if (camera != null) {
            try { camera.stopPreview(); } catch (Exception ignored) { }
            camera.release();
            camera = null;
        }
        opened = false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openCamera();
            } else {
                Toast.makeText(this, "Sem permissão de câmera: o mapa aparece sobre fundo escuro.", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ------------------------------------------------------------------ desenho

    private final class ArOverlay extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ArOverlay() {
            super(WifiArActivity.this);
            textPaint.setTextSize(dp(12));
            textPaint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float centerX = w / 2f;
            float centerY = h / 2f;
            // Em retrato a imagem da câmera gira: a horizontal da tela cobre o FOV vertical do sensor.
            boolean portrait = h > w;
            float spanX = portrait ? V_FOV_DEG : H_FOV_DEG;
            float spanY = portrait ? H_FOV_DEG : V_FOV_DEG;
            float pxPerDegX = w / spanX;
            float pxPerDegY = h / spanY;

            for (Blob blob : blobs) {
                float dx = normalize(blob.yaw - yaw);
                float dy = blob.pitch - pitch;
                if (Math.abs(dx) > spanX || Math.abs(dy) > spanY) continue;
                float x = centerX + dx * pxPerDegX;
                float y = centerY - dy * pxPerDegY;
                int color = signalColor(blob.rssi);
                float radius = dp(90);
                paint.setShader(new RadialGradient(x, y, radius,
                        new int[]{withAlpha(color, 190), withAlpha(color, 90), withAlpha(color, 0)},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawCircle(x, y, radius, paint);
                paint.setShader(null);

                textPaint.setColor(0xFFFFFFFF);
                String label = blob.rssi + " dBm";
                float tw = textPaint.measureText(label);
                paint.setColor(0x99000000);
                canvas.drawRoundRect(x - tw / 2 - dp(6), y - dp(10), x + tw / 2 + dp(6), y + dp(10), dp(6), dp(6), paint);
                canvas.drawText(label, x - tw / 2, y + dp(4), textPaint);
            }

            // Mira central.
            paint.setColor(0xCCFFFFFF);
            paint.setStrokeWidth(dp(1));
            canvas.drawLine(centerX - dp(10), centerY, centerX + dp(10), centerY, paint);
            canvas.drawLine(centerX, centerY - dp(10), centerX, centerY + dp(10), paint);

            drawLegend(canvas, w, h);
        }

        private void drawLegend(Canvas canvas, float w, float h) {
            float panelTop = h - dp(12);
            if (bottomPanel != null && bottomPanel.getHeight() > 0) {
                panelTop = h - bottomPanel.getHeight() - dp(16);
            }
            float left = dp(18), right = w - dp(18), top = panelTop - dp(26), bottom = top + dp(10);
            int[] colors = {0xFFEF5A5F, 0xFFE8B04A, 0xFF3DCB7A};
            paint.setShader(new android.graphics.LinearGradient(left, top, right, top, colors, null,
                    Shader.TileMode.CLAMP));
            canvas.drawRoundRect(left, top, right, bottom, dp(5), dp(5), paint);
            paint.setShader(null);
            textPaint.setColor(0xFFE6E9ED);
            textPaint.setTextSize(dp(10));
            String[] marks = {"-90", "-70", "-60", "-30"};
            for (int i = 0; i < marks.length; i++) {
                float x = left + (right - left) * i / (marks.length - 1);
                canvas.drawText(marks[i], x - textPaint.measureText(marks[i]) / 2, bottom + dp(12), textPaint);
            }
        }

        private int withAlpha(int color, int alpha) {
            return (color & 0x00FFFFFF) | (alpha << 24);
        }

        private float normalize(float angle) {
            while (angle > 180f) angle -= 360f;
            while (angle < -180f) angle += 360f;
            return angle;
        }
    }

    private int dp(int n) {
        return (int) (getResources().getDisplayMetrics().density * n);
    }
}

