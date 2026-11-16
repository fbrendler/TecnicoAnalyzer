package br.com.brendler.tecnicoanalyzer;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tela do medidor embarcado: escolhe o servidor Claro (pela cidade ou pela localização do aparelho)
 * e mede latência, download e upload sem sair do app.
 *
 * <p>Abrir com {@code startActivity(new Intent(context, SpeedtestClaroActivity.class))}. Nao precisa de
 * nenhuma permissao alem de INTERNET; a localizacao e opcional (se ja houver permissao concedida,
 * usa a ultima conhecida para sugerir o servidor mais proximo).
 */
public class SpeedtestClaroActivity extends Activity {

    private static final int REQ_LOCATION = 41;
    private static final int BACKGROUND = 0xFF0F1418;
    private static final int SURFACE = 0xFF1A2127;
    private static final int TEXT = 0xFFEEF2F5;
    private static final int TEXT_DIM = 0xFF9FB0BC;
    private static final int ACCENT = 0xFFE3262E;

    private final List<SpeedtestClaroTable.Server> servers = new ArrayList<SpeedtestClaroTable.Server>();
    private Spinner spinner;
    private TextView status;
    private TextView resultView;
    private Button startButton;
    private Button cancelButton;
    private SpeedtestClaro.Canceller canceller;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
    }

    @Override
    protected void onDestroy() {
        if (canceller != null) canceller.cancel();
        super.onDestroy();
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(18), dp(18), dp(24));
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -2));

        TextView title = new TextView(this);
        title.setText("Speedtest CLI Android");
        title.setTextColor(TEXT);
        title.setTextSize(20);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Mede latência, download e upload contra o servidor Claro da cidade, sem abrir outro app.");
        subtitle.setTextColor(TEXT_DIM);
        subtitle.setTextSize(13);
        subtitle.setPadding(0, dp(6), 0, dp(12));
        root.addView(subtitle);

        for (SpeedtestClaroTable.Server s : SpeedtestClaroTable.all()) {
            servers.add(s);
        }
        List<String> labels = new ArrayList<String>();
        for (SpeedtestClaroTable.Server s : servers) {
            labels.add(s.city + "/" + s.uf + " — " + s.sponsor + " (id " + s.id + ")");
        }
        spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        root.addView(spinner, new LinearLayout.LayoutParams(-1, -2));

        Button locate = makeButton("Usar minha localização", false);
        locate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { useLastLocation(); }
        });
        LinearLayout.LayoutParams locateLp = new LinearLayout.LayoutParams(-1, -2);
        locateLp.topMargin = dp(10);
        root.addView(locate, locateLp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1f);
        half.topMargin = dp(10);

        startButton = makeButton("Iniciar teste", true);
        startButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startTest(); }
        });
        row.addView(startButton, half);

        cancelButton = makeButton("Cancelar", false);
        cancelButton.setEnabled(false);
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (canceller != null) canceller.cancel();
                status.setText("Cancelando…");
            }
        });
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, -2, 1f);
        cancelLp.topMargin = dp(10);
        cancelLp.leftMargin = dp(6);
        row.addView(cancelButton, cancelLp);
        root.addView(row, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setTextColor(TEXT_DIM);
        status.setTextSize(14);
        status.setPadding(0, dp(14), 0, dp(6));
        status.setText("Escolha a cidade e toque em Iniciar teste.");
        root.addView(status);

        resultView = new TextView(this);
        resultView.setTextColor(TEXT);
        resultView.setTextSize(14);
        resultView.setTextIsSelectable(true);
        resultView.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(resultView);

        Button copy = makeButton("Copiar JSON", false);
        copy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String text = resultView.getText().toString();
                if (TextUtils.isEmpty(text)) return;
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("speedtest", text));
                Toast.makeText(SpeedtestClaroActivity.this, "JSON copiado", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(copy, new LinearLayout.LayoutParams(-1, -2));

        TextView hint = new TextView(this);
        hint.setText("Usa os servidores Claro (Ookla). Em rede móvel o resultado depende da cobertura e da franquia; "
                + "cada etapa termina assim que a velocidade estabiliza (3 a 10 s), mas em links rápidos o teste ainda pode gastar centenas de MB.");
        hint.setTextColor(TEXT_DIM);
        hint.setTextSize(12);
        hint.setPadding(0, dp(16), 0, 0);
        root.addView(hint);

        return scroll;
    }

    private Button makeButton(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(SURFACE);
        if (primary) {
            bg.setColor(0xFF262A31);
        }
        bg.setStroke(dp(1), 0xFF2F3137);
        b.setTextColor(TEXT);
        b.setBackground(bg);
        return b;
    }

    private SpeedtestClaroTable.Server selectedServer() {
        int i = spinner.getSelectedItemPosition();
        if (i < 0 || i >= servers.size()) return servers.get(0);
        return servers.get(i);
    }

    private void selectServer(SpeedtestClaroTable.Server server) {
        int index = servers.indexOf(server);
        if (index >= 0) spinner.setSelection(index);
    }

    private void useLastLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        Location location = lastKnown();
        if (location == null) {
            Toast.makeText(this, "Sem localização recente; escolha a cidade na lista.", Toast.LENGTH_LONG).show();
            return;
        }
        SpeedtestClaroTable.Server nearest = SpeedtestClaroTable.nearest(
                location.getLatitude(), location.getLongitude());
        selectServer(nearest);
        Toast.makeText(this, "Servidor mais próximo: " + nearest.city, Toast.LENGTH_SHORT).show();
    }

    private Location lastKnown() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        String[] providers = new String[]{LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER};
        for (String p : providers) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException ignored) {
                // permissao revogada no meio do caminho
            } catch (Exception ignored) {
                // provedor indisponivel
            }
        }
        return best;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                useLastLocation();
            } else {
                Toast.makeText(this, "Sem permissão de localização: escolha a cidade na lista.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startTest() {
        final SpeedtestClaroTable.Server server = selectedServer();
        final SpeedtestClaro.Config config = new SpeedtestClaro.Config();
        config.isp = "Claro NET";
        final SpeedtestClaro.Canceller c = new SpeedtestClaro.Canceller();
        canceller = c;

        startButton.setEnabled(false);
        cancelButton.setEnabled(true);
        resultView.setText("");
        status.setText("Conectando em " + server.city + "…");

        SpeedtestClaro.runAsync(server, config, new SpeedtestClaro.Listener() {
            @Override public void onPhase(final SpeedtestClaro.Phase phase) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        status.setText(SpeedtestClaro.phaseLabel(phase) + " • " + server.city + "/" + server.uf);
                    }
                });
            }

            @Override public void onProgress(final SpeedtestClaro.Phase phase, final double mbps, final long bytes) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        status.setText(String.format(Locale.US, "%s • %.1f Mbps",
                                SpeedtestClaro.phaseLabel(phase), mbps));
                    }
                });
            }

            @Override public void onResult(final SpeedtestClaroResult result) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        finishTest();
                        status.setText(result.resumo());
                        resultView.setText(pretty(result));
                    }
                });
            }

            @Override public void onError(final Exception error) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        finishTest();
                        status.setText("Falhou: " + error.getMessage());
                    }
                });
            }
        }, c);
    }

    private void finishTest() {
        startButton.setEnabled(true);
        cancelButton.setEnabled(false);
        canceller = null;
    }

    private String pretty(SpeedtestClaroResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append("Servidor  ").append(r.server.sponsor).append('\n');
        sb.append("Cidade    ").append(r.server.city).append('/').append(r.server.uf).append('\n');
        sb.append("Ping      ").append(String.format(Locale.US, "%.1f ms", r.pingMs))
          .append("  (jitter ").append(String.format(Locale.US, "%.1f ms", r.jitterMs)).append(")\n");
        sb.append("Download  ").append(String.format(Locale.US, "%.1f Mbps", r.downloadMbps())).append('\n');
        sb.append("Upload    ").append(String.format(Locale.US, "%.1f Mbps", r.uploadMbps())).append("\n\n");
        sb.append(r.toJson());
        return sb.toString();
    }

    private int dp(int n) {
        return (int) (getResources().getDisplayMetrics().density * n);
    }
}

