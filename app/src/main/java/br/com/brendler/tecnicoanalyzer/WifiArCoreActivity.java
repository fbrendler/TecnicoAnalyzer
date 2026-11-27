package br.com.brendler.tecnicoanalyzer;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.ar.core.Anchor;
import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Camera;
import com.google.ar.core.Config;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.UnavailableException;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * RSSI "no ar" com ARCore: cada ponto fixado fica ancorado no local real onde foi medido. O técnico anda
 * pelo ambiente e vê as manchas de calor (verde/amarelo/vermelho) no lugar certo, com a distância em metros.
 *
 * <p>O RSSI é a medição do aparelho no ponto onde ele estava; por isso a âncora é criada na posição da câmera
 * no toque. Sem suporte a ARCore (ou se o usuário recusar instalar o "Google Play Services para AR"),
 * abre a versão por giroscópio, {@link WifiArActivity}.
 */
public class WifiArCoreActivity extends Activity implements GLSurfaceView.Renderer {

    private static final int REQ_CAMERA = 52;

    /** Distância (m) percorrida entre dois pontos automáticos e altura da etiqueta abaixo do aparelho. */
    private static final float AUTO_STEP_M = 2f;
    private static final float DROP_BELOW_M = 0.5f;
    /** Largura real da etiqueta no mundo: ela encolhe com a distância, como um objeto de verdade. */
    private static final float TAG_SIZE_M = 0.55f;
    /** Etiquetas além disto (m) não são desenhadas; a partir de FADE_START_M elas vão esmaecendo. */
    private static final float MAX_DISTANCE_M = 25f, FADE_START_M = 8f;

    private static final class Marker {
        final Anchor anchor;
        final int rssi, latencyMs;
        Marker(Anchor anchor, int rssi, int latencyMs) { this.anchor = anchor; this.rssi = rssi; this.latencyMs = latencyMs; }
    }

    private static final class ScreenPoint {
        final float x, y, distance, size;
        final int rssi, latencyMs;
        ScreenPoint(float x, float y, float distance, float size, int rssi, int latencyMs) {
            this.x = x; this.y = y; this.distance = distance; this.size = size;
            this.rssi = rssi; this.latencyMs = latencyMs;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private GLSurfaceView glView;
    private ArOverlay overlay;
    private TextView ssidView, rssiView, phyView, countView, stateView;
    private View bottomPanel;
    private WifiManager wifi;
    private boolean installRequested;
    private boolean fellBack;

    private volatile Session session;
    private volatile int currentRssi = -127;
    private volatile int currentLatencyMs = -1;
    private volatile boolean autoDrop = true;
    private final java.util.concurrent.ExecutorService latencyWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean latencyBusy = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile boolean tracking;
    private volatile int markerCount;
    private volatile ScreenPoint[] points = new ScreenPoint[0];
    private final ConcurrentLinkedQueue<int[]> pinQueue = new ConcurrentLinkedQueue<int[]>();
    private float[] lastDrop; // posição da câmera no último ponto (thread do GL)
    private volatile boolean clearRequested;

    // Só a thread do GL mexe nestes.
    private final List<Marker> markers = new ArrayList<Marker>();
    private int textureId = -1, program, posAttrib, texAttrib;
    private boolean textureBound;
    private int viewportW, viewportH, displayRotation;
    private boolean viewportChanged;
    private FloatBuffer quadCoords, quadTexCoords;
    private final float[] proj = new float[16], view = new float[16], viewProj = new float[16];

    private final Runnable sampler = new Runnable() {
        @Override public void run() {
            readWifi();
            measureLatencyAsync();
            updateStatus();
            handler.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        setContentView(buildUi());
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        if (!ensureSession()) return;
        try {
            session.resume();
        } catch (CameraNotAvailableException e) {
            Toast.makeText(this, "Câmera indisponível. Feche outros apps que a usam.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        glView.onResume();
        handler.post(sampler);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(sampler);
        glView.onPause();
        Session s = session;
        if (s != null) s.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        latencyWorker.shutdownNow();
        Session s = session;
        session = null;
        if (s != null) s.close();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA
                && (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED)) {
            Toast.makeText(this, "Sem permissão da câmera.", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    /** Cria a sessão do ARCore; sem suporte, cai na versão por giroscópio. */
    private boolean ensureSession() {
        if (session != null) return true;
        try {
            ArCoreApk.InstallStatus status = ArCoreApk.getInstance().requestInstall(this, !installRequested);
            if (status == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                installRequested = true; // o app volta aqui depois da instalação
                return false;
            }
            Session s = new Session(this);
            Config config = new Config(s);
            config.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
            config.setPlaneFindingMode(Config.PlaneFindingMode.DISABLED); // só o rastreio de movimento
            config.setLightEstimationMode(Config.LightEstimationMode.DISABLED);
            s.configure(config);
            session = s;
            return true;
        } catch (UnavailableException e) {
            fallBack("Este aparelho não usa ARCore: abrindo o modo por giroscópio.");
        } catch (RuntimeException e) {
            fallBack("Não foi possível iniciar o ARCore: abrindo o modo por giroscópio.");
        }
        return false;
    }

    private void fallBack(String message) {
        if (fellBack) return;
        fellBack = true;
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        startActivity(new Intent(this, WifiArActivity.class));
        finish();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0E11);

        glView = new GLSurfaceView(this);
        glView.setPreserveEGLContextOnPause(true);
        glView.setEGLContextClientVersion(2);
        glView.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        glView.setRenderer(this);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        root.addView(glView, new FrameLayout.LayoutParams(-1, -1));

        overlay = new ArOverlay();
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        final LinearLayout top = panel();
        top.setPadding(dp(16), dp(12), dp(16), dp(12));
        final FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(-1, -2);
        topLp.setMargins(dp(12), dp(12), dp(12), 0);
        root.addView(top, topLp);

        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        ssidView = text("—", 16, 0xFFF1F2F4);
        rssiView = text("—", 24, 0xFFF1F2F4);
        line.addView(ssidView, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(rssiView);
        top.addView(line);
        phyView = text("", 12, 0xFFAAAFB8);
        top.addView(phyView);
        countView = text("Nenhum ponto fixado", 12, 0xFFAAAFB8);
        top.addView(countView);
        stateView = text("Iniciando o rastreio…", 12, 0xFFE8B04A);
        top.addView(stateView);

        final LinearLayout bottom = panel();
        bottom.setPadding(dp(12), dp(10), dp(12), dp(14));
        final FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(-1, -2);
        bottomLp.gravity = Gravity.BOTTOM;
        bottomLp.setMargins(dp(12), 0, dp(12), dp(12));
        root.addView(bottom, bottomLp);
        bottomPanel = bottom;

        // Tela inteira (Android 15+): afasta os painéis das barras de status e de navegação.
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                topLp.setMargins(dp(12) + bars.left, dp(12) + bars.top, dp(12) + bars.right, 0);
                bottomLp.setMargins(dp(12) + bars.left, 0, dp(12) + bars.right, dp(12) + bars.bottom);
                top.setLayoutParams(topLp);
                bottom.setLayoutParams(bottomLp);
                return android.view.WindowInsets.CONSUMED;
            }
        });

        Button pin = makeButton("Fixar ponto");
        pin.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pinPoint(); }
        });
        final Button auto = makeButton("Auto: ligado");
        auto.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                autoDrop = !autoDrop;
                auto.setText(autoDrop ? "Auto: ligado" : "Auto: desligado");
            }
        });
        Button clear = makeButton("Limpar");
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearRequested = true; }
        });
        Button close = makeButton("Sair");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout row = new LinearLayout(this);
        row.addView(pin, new LinearLayout.LayoutParams(0, -2, 1.3f));
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(0, -2, 1.3f);
        autoLp.leftMargin = dp(6);
        row.addView(auto, autoLp);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(0, -2, 1);
        clearLp.leftMargin = dp(6);
        row.addView(clear, clearLp);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(0, -2, 1);
        closeLp.leftMargin = dp(6);
        row.addView(close, closeLp);
        bottom.addView(row);

        TextView hint = text("Ande pelo ambiente: com Auto ligado, uma etiqueta de sinal (dBm e latência) fica fixa a cada "
                + "2 m percorridos. Fixar ponto marca o lugar onde você está.", 11, 0xFFAAAFB8);
        hint.setPadding(0, dp(8), 0, 0);
        bottom.addView(hint);
        return root;
    }

    private LinearLayout panel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCC0B0E11);
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);
        return box;
    }

    private TextView text(String value, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private Button makeButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(0xFF262A31);
        bg.setStroke(dp(1), 0xFF2F3137);
        b.setBackground(bg);
        b.setTextColor(0xFFF1F2F4);
        return b;
    }

    private void updateStatus() {
        int n = markerCount;
        countView.setText(n == 0 ? "Nenhum ponto fixado" : n + (n == 1 ? " ponto fixado" : " pontos fixados"));
        if (tracking) {
            stateView.setText("Rastreio ativo");
            stateView.setTextColor(0xFF3DCB7A);
        } else {
            stateView.setText("Mova o aparelho devagar para a câmera reconhecer o ambiente");
            stateView.setTextColor(0xFFE8B04A);
        }
    }

    private void pinPoint() {
        if (currentRssi == -127) {
            Toast.makeText(this, "Sem Wi-Fi conectado para medir.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!tracking) {
            Toast.makeText(this, "Aguarde o rastreio: mova o aparelho devagar.", Toast.LENGTH_SHORT).show();
            return;
        }
        pinQueue.add(new int[]{currentRssi, currentLatencyMs});
    }

    /** Latência até o gateway: tempo de uma conexão TCP (aceita ou recusada, ambas respondem pelo roteador). */
    private void measureLatencyAsync() {
        if (!latencyBusy.compareAndSet(false, true)) return;
        latencyWorker.execute(new Runnable() {
            @Override public void run() {
                try {
                    currentLatencyMs = pingGateway();
                } finally {
                    latencyBusy.set(false);
                }
            }
        });
    }

    private int pingGateway() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network network = cm.getActiveNetwork();
            android.net.LinkProperties lp = network == null ? null : cm.getLinkProperties(network);
            if (lp == null) return -1;
            java.net.InetAddress gateway = null;
            for (android.net.RouteInfo route : lp.getRoutes()) {
                if (route.isDefaultRoute() && route.getGateway() instanceof java.net.Inet4Address) { gateway = route.getGateway(); break; }
            }
            if (gateway == null) return -1;
            long start = System.nanoTime();
            java.net.Socket socket = new java.net.Socket();
            try {
                network.bindSocket(socket);
                socket.connect(new java.net.InetSocketAddress(gateway, 80), 800);
            } catch (java.net.ConnectException refused) {
                // porta fechada: o roteador respondeu com RST, o tempo continua sendo o da rede
            } finally {
                try { socket.close(); } catch (java.io.IOException ignored) { }
            }
            return (int) Math.min(999, (System.nanoTime() - start) / 1_000_000L);
        } catch (java.net.SocketTimeoutException timeout) {
            return -1;
        } catch (Exception e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ Wi-Fi

    @SuppressWarnings("deprecation")
    private void readWifi() {
        WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
        if (info == null || info.getFrequency() <= 0) {
            currentRssi = -127;
            ssidView.setText("Sem Wi-Fi conectado");
            rssiView.setText("—");
            rssiView.setTextColor(0xFF7D828C);
            phyView.setText("Conecte ao Wi-Fi que vai mapear.");
            return;
        }
        currentRssi = info.getRssi();
        String ssid = info.getSSID();
        if (ssid == null || ssid.equals("<unknown ssid>")) ssid = "Wi-Fi conectado";
        ssidView.setText(ssid.replace("\"", ""));
        rssiView.setText(currentRssi + " dBm");
        rssiView.setTextColor(signalColor(currentRssi));
        String bssid = info.getBSSID();
        phyView.setText(String.format(Locale.US, "↓ %d  ↑ %d Mbps · %s · canal %d · AP %s",
                info.getRxLinkSpeedMbps(), info.getTxLinkSpeedMbps(), bandLabel(info.getFrequency()),
                NetUtils.channel(info.getFrequency()),
                bssid == null || bssid.equals("02:00:00:00:00:00") ? "—" : bssid));
    }

    private static String bandLabel(int frequency) {
        if (frequency >= 5925 && frequency <= 7125) return "6 GHz";
        if (frequency >= 4900) return "5 GHz";
        return "2,4 GHz";
    }

    private static int signalColor(int rssi) {
        if (rssi >= -60) return 0xFF3DCB7A;
        if (rssi >= -70) return 0xFFE8B04A;
        return 0xFFEF5A5F;
    }

    // ------------------------------------------------------------------ GL (thread do renderizador)

    private static final String VERTEX_SHADER =
            "attribute vec4 a_Position;\nattribute vec2 a_TexCoord;\nvarying vec2 v_TexCoord;\n"
            + "void main() { gl_Position = a_Position; v_TexCoord = a_TexCoord; }\n";
    private static final String FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float;\n"
            + "varying vec2 v_TexCoord;\nuniform samplerExternalOES u_Texture;\n"
            + "void main() { gl_FragColor = texture2D(u_Texture, v_TexCoord); }\n";

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glClearColor(0.04f, 0.055f, 0.067f, 1f);
        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        textureId = tex[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);

        int vs = compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);
        posAttrib = GLES20.glGetAttribLocation(program, "a_Position");
        texAttrib = GLES20.glGetAttribLocation(program, "a_TexCoord");

        quadCoords = buffer(new float[]{-1f, -1f, -1f, 1f, 1f, -1f, 1f, 1f});
        quadTexCoords = buffer(new float[8]);
        textureBound = false;
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        GLES20.glViewport(0, 0, width, height);
        viewportW = width;
        viewportH = height;
        displayRotation = getWindowManager().getDefaultDisplay().getRotation();
        viewportChanged = true;
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        Session s = session;
        if (s == null || textureId < 0) return;
        try {
            if (!textureBound) { s.setCameraTextureName(textureId); textureBound = true; }
            if (viewportChanged) {
                s.setDisplayGeometry(displayRotation, viewportW, viewportH);
                viewportChanged = false;
            }
            Frame frame = s.update();
            Camera camera = frame.getCamera();
            if (frame.hasDisplayGeometryChanged()) {
                quadCoords.position(0);
                frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quadCoords,
                        Coordinates2d.TEXTURE_NORMALIZED, quadTexCoords);
            }
            drawBackground();

            boolean isTracking = camera.getTrackingState() == TrackingState.TRACKING;
            tracking = isTracking;
            if (clearRequested) {
                for (Marker m : markers) m.anchor.detach();
                markers.clear();
                lastDrop = null;
                clearRequested = false;
            }
            float[] camPos = camera.getPose().getTranslation();
            int[] manual;
            while ((manual = pinQueue.poll()) != null) {
                if (isTracking) drop(s, camPos, manual[0], manual[1]);
            }
            // Auto: solta uma etiqueta a cada AUTO_STEP_M percorridos (e a primeira assim que houver rastreio).
            int liveRssi = currentRssi;
            if (autoDrop && isTracking && liveRssi != -127) {
                boolean far = lastDrop == null;
                if (!far) {
                    float dx = camPos[0] - lastDrop[0], dy = camPos[1] - lastDrop[1], dz = camPos[2] - lastDrop[2];
                    far = Math.sqrt(dx * dx + dy * dy + dz * dz) >= AUTO_STEP_M;
                }
                if (far) drop(s, camPos, liveRssi, currentLatencyMs);
            }
            markerCount = markers.size();
            project(camera);
        } catch (CameraNotAvailableException e) {
            // a câmera foi tomada por outro app: o próximo onResume tenta de novo
        } catch (RuntimeException e) {
            // quadro inválido durante pausa/retomada: ignora e segue no próximo quadro
        }
    }

    /** Cria a âncora um pouco abaixo do aparelho (alinhada ao mundo: y = para cima). */
    private void drop(Session s, float[] camPos, int rssi, int latencyMs) {
        com.google.ar.core.Pose pose = com.google.ar.core.Pose.makeTranslation(camPos[0], camPos[1] - DROP_BELOW_M, camPos[2]);
        markers.add(new Marker(s.createAnchor(pose), rssi, latencyMs));
        lastDrop = new float[]{camPos[0], camPos[1], camPos[2]};
    }

    private void project(Camera camera) {
        if (camera.getTrackingState() != TrackingState.TRACKING || markers.isEmpty()) {
            points = new ScreenPoint[0];
            overlay.postInvalidate();
            return;
        }
        camera.getProjectionMatrix(proj, 0, 0.05f, 50f);
        camera.getViewMatrix(view, 0);
        Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0);
        float[] cam = camera.getPose().getTranslation();
        List<ScreenPoint> out = new ArrayList<ScreenPoint>();
        float[] in = new float[4], clip = new float[4];
        for (Marker m : markers) {
            if (m.anchor.getTrackingState() != TrackingState.TRACKING) continue;
            float[] t = m.anchor.getPose().getTranslation();
            float dx = t[0] - cam[0], dy = t[1] - cam[1], dz = t[2] - cam[2];
            float distance = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance < 0.6f || distance > MAX_DISTANCE_M) continue; // perto demais cobriria a tela; longe demais não se lê
            in[0] = t[0]; in[1] = t[1]; in[2] = t[2]; in[3] = 1f;
            Matrix.multiplyMV(clip, 0, viewProj, 0, in, 0);
            if (clip[3] <= 0.05f) continue; // atrás da câmera
            float nx = clip[0] / clip[3], ny = clip[1] / clip[3];
            if (Math.abs(nx) > 1.6f || Math.abs(ny) > 1.6f) continue;
            // Perspectiva real: tamanho em pixels = tamanho no mundo × distância focal em pixels ÷ distância.
            float focalPx = proj[5] * viewportH / 2f;
            float size = TAG_SIZE_M * focalPx / distance;
            out.add(new ScreenPoint((nx * 0.5f + 0.5f) * viewportW, (1f - (ny * 0.5f + 0.5f)) * viewportH,
                    distance, size, m.rssi, m.latencyMs));
        }
        points = out.toArray(new ScreenPoint[0]);
        overlay.postInvalidate();
    }

    private void drawBackground() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId);
        GLES20.glUseProgram(program);
        quadCoords.position(0);
        quadTexCoords.position(0);
        GLES20.glVertexAttribPointer(posAttrib, 2, GLES20.GL_FLOAT, false, 0, quadCoords);
        GLES20.glVertexAttribPointer(texAttrib, 2, GLES20.GL_FLOAT, false, 0, quadTexCoords);
        GLES20.glEnableVertexAttribArray(posAttrib);
        GLES20.glEnableVertexAttribArray(texAttrib);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(posAttrib);
        GLES20.glDisableVertexAttribArray(texAttrib);
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
    }

    private static int compile(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        return shader;
    }

    private static FloatBuffer buffer(float[] data) {
        FloatBuffer b = ByteBuffer.allocateDirect(data.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(data);
        b.position(0);
        return b;
    }

    // ------------------------------------------------------------------ sobreposição 2D

    private final class ArOverlay extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF arc = new android.graphics.RectF();

        ArOverlay() {
            super(WifiArCoreActivity.this);
            textPaint.setTextSize(dp(12));
            textPaint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            // Os mais distantes primeiro: as etiquetas próximas ficam por cima.
            ScreenPoint[] list = points.clone();
            java.util.Arrays.sort(list, (a, b) -> Float.compare(b.distance, a.distance));
            for (ScreenPoint p : list) drawTag(canvas, p);
            drawLiveReading(canvas, w, h);
            drawLegend(canvas, w, h);
        }

        /** Etiqueta de sinal: ícone Wi-Fi, dBm grande e latência, com o tamanho dado pela perspectiva. */
        private void drawTag(Canvas canvas, ScreenPoint p) {
            // Limites largos: a diferença entre perto e longe fica bem visível (maior = mais próximo).
            float size = Math.max(dp(14), Math.min(dp(340), p.size));
            // Esmaece com a distância: de 100% em FADE_START_M até ~35% em MAX_DISTANCE_M.
            float fade = p.distance <= FADE_START_M ? 1f
                    : Math.max(0.35f, 1f - 0.65f * (p.distance - FADE_START_M) / (MAX_DISTANCE_M - FADE_START_M));
            int color = signalColor(p.rssi);
            int ink = p.rssi >= -70 ? 0xFF1B1D20 : 0xFFFFFFFF;
            float half = size / 2f;
            float top = p.y - half, bottom = p.y + half;
            // Caixa colorida semitransparente.
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(color, (int) (215 * fade)));
            canvas.drawRoundRect(p.x - half, top, p.x + half, bottom, size * 0.06f, size * 0.06f, paint);
            // Ícone Wi-Fi acima da caixa (ponto + 3 arcos).
            drawWifiIcon(canvas, p.x, top - size * 0.05f, size * 0.62f, withAlpha(color, (int) (230 * fade)));
            // Muito longe: só a caixa colorida e o ícone (texto ilegível).
            if (size < dp(30)) return;
            // dBm grande e "dBm" pequeno.
            String number = String.valueOf(p.rssi);
            textPaint.setColor(withAlpha(ink, (int) (255 * fade)));
            textPaint.setTextSize(size * 0.34f);
            float numberW = textPaint.measureText(number);
            textPaint.setTextSize(size * 0.17f);
            float unitW = textPaint.measureText(" dBm");
            float startX = p.x - (numberW + unitW) / 2f;
            textPaint.setTextSize(size * 0.34f);
            canvas.drawText(number, startX, p.y + size * 0.05f, textPaint);
            textPaint.setTextSize(size * 0.17f);
            canvas.drawText(" dBm", startX + numberW, p.y + size * 0.05f, textPaint);
            // Latência até o gateway e, nas etiquetas maiores, a distância até ela.
            String latency = p.latencyMs >= 0 ? p.latencyMs + " ms" : "— ms";
            textPaint.setTextSize(size * 0.17f);
            canvas.drawText(latency, p.x - textPaint.measureText(latency) / 2f, p.y + size * 0.27f, textPaint);
            if (size >= dp(70)) {
                String away = String.format(Locale.US, "%.1f m", p.distance);
                canvas.drawText(away, p.x - textPaint.measureText(away) / 2f, p.y + size * 0.44f, textPaint);
            }
            textPaint.setTextSize(dp(12));
        }

        private void drawWifiIcon(Canvas canvas, float cx, float baseY, float size, int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(dp(2), size * 0.09f));
            float[] radii = {size * 0.32f, size * 0.56f, size * 0.80f};
            for (float r : radii) {
                arc.set(cx - r, baseY - r, cx + r, baseY + r);
                canvas.drawArc(arc, 225f, 90f, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, baseY, Math.max(dp(2), size * 0.07f), paint);
        }

        /** Leitura atual em destaque, no canto direito, como no apps de referência. */
        private void drawLiveReading(Canvas canvas, float w, float h) {
            int rssi = currentRssi;
            if (rssi == -127) return;
            float right = w - dp(18), y = h * 0.52f;
            String number = String.valueOf(rssi);
            textPaint.setColor(signalColor(rssi));
            textPaint.setTextSize(dp(44));
            float numberW = textPaint.measureText(number);
            textPaint.setTextSize(dp(18));
            float unitW = textPaint.measureText(" dBm");
            textPaint.setTextSize(dp(44));
            canvas.drawText(number, right - numberW - unitW, y, textPaint);
            textPaint.setTextSize(dp(18));
            canvas.drawText(" dBm", right - unitW, y, textPaint);
            textPaint.setColor(0xFFE6E9ED);
            textPaint.setTextSize(dp(14));
            String label = "Sinal agora";
            canvas.drawText(label, right - textPaint.measureText(label), y + dp(22), textPaint);
            textPaint.setTextSize(dp(12));
        }

        private void drawLegend(Canvas canvas, float w, float h) {
            float panelTop = h - dp(12);
            if (bottomPanel != null && bottomPanel.getHeight() > 0) panelTop = bottomPanel.getTop() - dp(4);
            float left = dp(18), right = w - dp(18), top = panelTop - dp(26), bottom = top + dp(10);
            paint.setShader(new android.graphics.LinearGradient(left, top, right, top,
                    new int[]{0xFFEF5A5F, 0xFFE8B04A, 0xFF3DCB7A}, null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(left, top, right, bottom, dp(5), dp(5), paint);
            paint.setShader(null);
            textPaint.setColor(0xFFE6E9ED);
            textPaint.setTextSize(dp(10));
            String[] marks = {"-90", "-70", "-60", "-30"};
            for (int i = 0; i < marks.length; i++) {
                float x = left + (right - left) * i / (marks.length - 1);
                canvas.drawText(marks[i], x - textPaint.measureText(marks[i]) / 2, bottom + dp(12), textPaint);
            }
            textPaint.setTextSize(dp(12));
        }

        private int withAlpha(int color, int alpha) {
            return (color & 0x00FFFFFF) | (alpha << 24);
        }
    }

    private int dp(int n) {
        return (int) (getResources().getDisplayMetrics().density * n);
    }
}
