package br.com.brendler.tecnicoanalyzer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Optional visual traceroute screen. Map lookup is opt-in because it sends public hop IPs to a third party. */
public final class VisualTraceActivity extends Activity {
    private Palette palette;
    private ConnectivityManager connectivity;
    private EditText hostInput;
    private RadioButton ipv4, ipv6;
    private CheckBox mapToggle;
    private Button startButton, exportButton;
    private TextView status;
    private LinearLayout hopList;
    private WebView map;
    private VisualTraceRunner runner;
    private final ExecutorService mapWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService traceWorker = Executors.newSingleThreadExecutor();
    private final ArrayList<String> pendingMapPoints = new ArrayList<>();
    private final Set<String> mappedAddresses = ConcurrentHashMap.newKeySet();
    private boolean mapReady;
    private int mappedCount;
    private StringBuilder report = new StringBuilder("Brendler Visual Trace\n");

    @Override protected void onCreate(Bundle state) {
        boolean dark = getSharedPreferences("ui", MODE_PRIVATE).getString("theme", "system").equals("dark")
                || ("system".equals(getSharedPreferences("ui", MODE_PRIVATE).getString("theme", "system"))
                && (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES);
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(state);
        palette = dark ? Palette.dark() : Palette.light();
        connectivity = getSystemService(ConnectivityManager.class);
        getWindow().setDecorFitsSystemWindows(false);
        buildUi();
    }

    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(palette.bg);
        root.setPadding(dp(16), dp(10), dp(16), dp(8));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(dp(16) + bars.left, dp(10) + bars.top, dp(16) + bars.right, dp(8) + bars.bottom);
            return insets;
        });

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button("‹  Testes", false);
        back.setOnClickListener(v -> finish());
        toolbar.addView(back);
        TextView title = text("Visual Trace", 22);
        title.setTypeface(null, Typeface.BOLD);
        title.setPadding(dp(12), 0, 0, 0);
        toolbar.addView(title);
        root.addView(toolbar);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(10), 0, dp(16));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView intro = text("Mostra as respostas dos roteadores à medida que o TTL aumenta, até 30 saltos.", 13);
        intro.setTextColor(palette.textSecondary);
        content.addView(intro);

        hostInput = new EditText(this);
        hostInput.setSingleLine(true);
        hostInput.setText("dns.google");
        hostInput.setHint("Domínio ou IP");
        hostInput.setTextColor(palette.text);
        hostInput.setHintTextColor(palette.textMuted);
        hostInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        hostInput.setBackground(roundRect(palette.surface, dp(12), palette.border));
        hostInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(-1, -2);
        hostLp.topMargin = dp(10);
        content.addView(hostInput, hostLp);

        RadioGroup families = new RadioGroup(this);
        families.setOrientation(RadioGroup.HORIZONTAL);
        ipv4 = new RadioButton(this); ipv4.setText("IPv4"); ipv4.setTextColor(palette.text); ipv4.setChecked(true);
        ipv6 = new RadioButton(this); ipv6.setText("IPv6"); ipv6.setTextColor(palette.text);
        families.addView(ipv4); families.addView(ipv6);
        content.addView(families);

        mapToggle = new CheckBox(this);
        mapToggle.setText("Localização aproximada dos IPs públicos no mapa");
        mapToggle.setTextColor(palette.text);
        content.addView(mapToggle);
        TextView privacy = text("Opcional. Ao ativar, IPs públicos dos saltos são enviados a ipwho.is; o mapa usa Leaflet e OpenStreetMap. A posição é aproximada e as linhas não mostram cabos nem o caminho físico. Até 10 saltos localizados.", 12);
        privacy.setTextColor(palette.textSecondary);
        content.addView(privacy);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        startButton = button("Iniciar", true);
        startButton.setOnClickListener(v -> startTrace());
        exportButton = button("Exportar", false);
        exportButton.setEnabled(false);
        exportButton.setOnClickListener(v -> exportReport());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1f);
        half.rightMargin = dp(5);
        actions.addView(startButton, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, -2, 1f);
        half2.leftMargin = dp(5);
        actions.addView(exportButton, half2);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, -2);
        actionsLp.topMargin = dp(8);
        content.addView(actions, actionsLp);

        status = text("Pronto · uma sonda por salto · máximo de 30 saltos", 13);
        status.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
        statusLp.topMargin = dp(10);
        content.addView(status, statusLp);

        map = new WebView(this);
        map.setBackgroundColor(palette.surfaceAlt);
        map.getSettings().setJavaScriptEnabled(true);
        map.getSettings().setAllowFileAccess(false);
        map.getSettings().setAllowContentAccess(false);
        map.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                mapReady = true;
                for (String call : pendingMapPoints) map.evaluateJavascript(call, null);
                pendingMapPoints.clear();
            }
        });
        map.setVisibility(View.GONE);
        LinearLayout.LayoutParams mapLp = new LinearLayout.LayoutParams(-1, dp(210));
        mapLp.topMargin = dp(8);
        content.addView(map, mapLp);

        hopList = new LinearLayout(this);
        hopList.setOrientation(LinearLayout.VERTICAL);
        hopList.setPadding(dp(12), dp(8), dp(12), dp(8));
        hopList.setBackground(roundRect(palette.surface, dp(12), palette.border));
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(-1, -2);
        listLp.topMargin = dp(10);
        content.addView(hopList, listLp);

        TextView caveat = text("* indica que não houve resposta no limite da sonda; não confirma que o roteador ou a rede falhou.", 12);
        caveat.setTextColor(palette.textSecondary);
        LinearLayout.LayoutParams caveatLp = new LinearLayout.LayoutParams(-1, -2);
        caveatLp.topMargin = dp(8);
        content.addView(caveat, caveatLp);
        setContentView(root);
    }

    private void startTrace() {
        if (runner != null) {
            runner.cancel();
            status.setText("Interrompendo…");
            return;
        }
        String host = hostInput.getText().toString().trim();
        if (!NetUtils.isValidHost(host)) {
            hostInput.setError("Informe somente um domínio ou IP, sem https:// ou porta.");
            return;
        }
        boolean v6 = ipv6.isChecked();
        final boolean useMap = mapToggle.isChecked();
        runner = new VisualTraceRunner(connectivity);
        hostInput.setEnabled(false);
        ipv4.setEnabled(false);
        ipv6.setEnabled(false);
        mapToggle.setEnabled(false);
        startButton.setText("Parar");
        exportButton.setEnabled(false);
        hopList.removeAllViews();
        mappedAddresses.clear();
        mappedCount = 0;
        mapReady = false;
        pendingMapPoints.clear();
        report = new StringBuilder("Brendler Visual Trace 1.00\nDestino: ").append(host)
                .append("\nProtocolo: ").append(v6 ? "IPv6" : "IPv4").append('\n');
        if (useMap) {
            map.setVisibility(View.VISIBLE);
            map.loadUrl("file:///android_asset/visual_trace_map.html");
        } else {
            map.setVisibility(View.GONE);
        }
        status.setText("Resolvendo destino…");
        VisualTraceRunner active = runner;
        traceWorker.execute(() -> active.run(host, v6, new VisualTraceRunner.Listener() {
            @Override public void onTarget(String address) {
                runOnUiThread(() -> {
                    status.setText("Rastreando " + address);
                    report.append("IP utilizado: ").append(address).append('\n');
                });
            }

            @Override public void onHop(VisualTraceRunner.Hop hop) {
                runOnUiThread(() -> addHop(hop));
                if (useMap && !hop.address.startsWith("*")
                        && "externo".equals(NetUtils.scope(hop.address)) && mappedCount < 10
                        && mappedAddresses.add(hop.address)) {
                    mappedCount++;
                    mapWorker.execute(() -> locatePublicHop(hop.address, hop.ttl));
                }
            }

            @Override public void onFinished(String message) {
                runOnUiThread(() -> {
                    report.append(message).append('\n');
                    status.setText(message);
                    runner = null;
                    startButton.setText("Iniciar");
                    hostInput.setEnabled(true);
                    ipv4.setEnabled(true);
                    ipv6.setEnabled(true);
                    mapToggle.setEnabled(true);
                    exportButton.setEnabled(report.length() > 30);
                });
            }
        }));
    }

    private void addHop(VisualTraceRunner.Hop hop) {
        report.append(hop.label()).append('\n');
        TextView row = text(hop.label(), 14);
        row.setTypeface(Typeface.MONOSPACE);
        hopList.addView(row);
        status.setText("Consultando salto " + hop.ttl + " de 30…");
    }

    private void locatePublicHop(String ip, int ttl) {
        HttpURLConnection connection = null;
        try {
            String encoded = ip.replace(":", "%3A");
            connection = (HttpURLConnection) new URL("https://ipwho.is/" + encoded).openConnection();
            connection.setConnectTimeout(2500);
            connection.setReadTimeout(2500);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null && body.length() < 100000) body.append(line);
                JSONObject data = new JSONObject(body.toString());
                if (!data.optBoolean("success")) return;
                JSONObject point = new JSONObject();
                point.put("lat", data.getDouble("latitude"));
                point.put("lon", data.getDouble("longitude"));
                point.put("label", ttl + " · " + ip + " · " + data.optString("city") + ", " + data.optString("country"));
                String call = "addPoint(" + point + ")";
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (mapReady) map.evaluateJavascript(call, null);
                    else pendingMapPoints.add(call);
                });
            }
        } catch (Exception ignored) {
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void exportReport() {
        if (report.length() == 0) return;
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, report.toString());
        startActivity(Intent.createChooser(send, "Exportar relatório"));
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(palette.text);
        view.setTextSize(size);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }

    private Button button(String label, boolean primary) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setTextSize(14);
        view.setTextColor(palette.text);
        view.setBackground(roundRect(palette.surface, dp(12), primary ? palette.accent : palette.border));
        view.setMinHeight(dp(46));
        return view;
    }

    private android.graphics.drawable.GradientDrawable roundRect(int fill, int radius, int stroke) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius);
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    @Override protected void onDestroy() {
        if (runner != null) runner.cancel();
        traceWorker.shutdownNow();
        mapWorker.shutdownNow();
        if (map != null) {
            map.stopLoading();
            map.destroy();
        }
        super.onDestroy();
    }
}
