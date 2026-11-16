package br.com.brendler.tecnicoanalyzer;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tela de diagnóstico do band steering: 2,4/5/6 GHz do mesmo SSID lado a lado, veredito colorido,
 * teste guiado de caminhada (registra a troca de banda com hora e níveis) e atalho para os ajustes
 * de Wi-Fi do Android.
 */
public class BandSteeringActivity extends Activity {

    private static final int REQ_PERM = 61;
    private static final int WALK_TIMEOUT_S = 90;

    private Palette c;
    private WifiManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> walkLines = new ArrayDeque<String>();

    private TextView row24, row5, row6, verdictView, walkStatus, walkLogView;
    private Button walkButton;
    private Runnable ticker, walkTicker;
    private boolean walking;
    private long walkStartMs;
    private int walkStartBand;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        c = night ? Palette.dark() : Palette.light();
        wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        setContentView(buildUi());
        ensurePermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ticker = new Runnable() {
            @Override public void run() { refresh(); handler.postDelayed(this, 1500); }
        };
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        if (ticker != null) handler.removeCallbacks(ticker);
        stopWalk(false);
        super.onPause();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(c.bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(24));
        scroll.addView(root, new LinearLayout.LayoutParams(-1, -2));

        TextView title = new TextView(this);
        title.setText("Band steering");
        title.setTextColor(c.text);
        title.setTextSize(20);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Compara as bandas do mesmo SSID: onde você está, o delta e se a rede deveria ter mudado.");
        subtitle.setTextColor(c.textSecondary);
        subtitle.setTextSize(13);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        LinearLayout card = card();
        row24 = addBandRow(card, "2,4 GHz");
        row5 = addBandRow(card, "5 GHz");
        row6 = addBandRow(card, "6 GHz");
        verdictView = new TextView(this);
        verdictView.setTextColor(c.textSecondary);
        verdictView.setTextSize(13);
        verdictView.setPadding(0, dp(8), 0, 0);
        card.addView(verdictView);
        root.addView(card, cardParams());

        LinearLayout walk = card();
        TextView walkTitle = new TextView(this);
        walkTitle.setText("Teste de caminhada");
        walkTitle.setTextColor(c.text);
        walkTitle.setTextSize(15);
        walkTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        walk.addView(walkTitle);
        TextView walkHint = new TextView(this);
        walkHint.setText("Afaste-se do ponto de acesso até o 5 GHz cair. A tela registra a troca de banda com hora e níveis.");
        walkHint.setTextColor(c.textSecondary);
        walkHint.setTextSize(12);
        walkHint.setPadding(0, dp(4), 0, dp(6));
        walk.addView(walkHint);
        walkStatus = new TextView(this);
        walkStatus.setText("Parado.");
        walkStatus.setTextColor(c.textSecondary);
        walkStatus.setTextSize(13);
        walk.addView(walkStatus);
        walkLogView = new TextView(this);
        walkLogView.setTextColor(c.textSecondary);
        walkLogView.setTextSize(12);
        walkLogView.setTypeface(android.graphics.Typeface.MONOSPACE);
        walkLogView.setPadding(0, dp(6), 0, 0);
        walk.addView(walkLogView);
        walkButton = button("Iniciar caminhada", true);
        walkButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (walking) stopWalk(true); else startWalk();
            }
        });
        LinearLayout.LayoutParams walkLp = new LinearLayout.LayoutParams(-1, -2);
        walkLp.topMargin = dp(8);
        walk.addView(walkButton, walkLp);
        root.addView(walk, cardParams());

        LinearLayout actions = new LinearLayout(this);
        Button wifiSettings = button("Ajustes de Wi-Fi", false);
        wifiSettings.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openWifiSettings(); }
        });
        Button close = button("Sair", false);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, -2, 1f);
        a2.leftMargin = dp(6);
        actions.addView(wifiSettings, a1);
        actions.addView(close, a2);
        root.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        return scroll;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(c.surface);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), c.border);
        card.setBackground(bg);
        return card;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        return lp;
    }

    private TextView addBandRow(LinearLayout card, String label) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(13);
        name.setTextColor(c.text);
        name.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        row.addView(name, new LinearLayout.LayoutParams(dp(78), -2));
        TextView detail = new TextView(this);
        detail.setText("—");
        detail.setTextSize(12);
        detail.setTextColor(c.textMuted);
        row.addView(detail, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(row);
        return detail;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(primary ? c.surfaceAlt : c.surface);
        bg.setStroke(dp(1), c.border);
        b.setBackground(bg);
        b.setTextColor(c.text);
        return b;
    }

    // ------------------------------------------------------------------ dados

    private void ensurePermissions() {
        List<String> missing = new ArrayList<String>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED) {
            missing.add("android.permission.NEARBY_WIFI_DEVICES");
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQ_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) refresh();
    }

    @SuppressWarnings("deprecation")
    private void refresh() {
        if (isFinishing() || isDestroyed()) return;
        WifiInfo info = wm == null ? null : wm.getConnectionInfo();
        if (info == null || info.getFrequency() <= 0 || info.getBSSID() == null) {
            row24.setText("—");
            row5.setText("—");
            row6.setText("—");
            verdictView.setText("Conecte ao Wi-Fi para comparar as bandas.");
            verdictView.setTextColor(c.textSecondary);
            return;
        }
        String ssid = info.getSSID() == null ? "" : info.getSSID().replace("\"", "");
        BandSteering.Reading connected = reading(info.getFrequency(), info.getRssi(), info.getBSSID(), 0);
        List<BandSteering.Reading> readings = scanReadings(ssid, info.getBSSID());
        BandSteering.Comparison cmp = BandSteering.compare(readings, connected);

        fillRow(row24, cmp.band24, connected != null && connected.band == BandSteering.BAND_24);
        fillRow(row5, cmp.band5, connected != null && connected.band == BandSteering.BAND_5);
        fillRow(row6, cmp.band6, connected != null && connected.band == BandSteering.BAND_6);

        verdictView.setText(cmp.verdict);
        verdictView.setTextColor(cmp.severity == BandSteering.Severity.GOOD ? c.good
                : cmp.severity == BandSteering.Severity.WARN ? c.warn : c.textSecondary);

        if (walking) updateWalkStatus(info, readings);
    }

    private void fillRow(TextView view, BandSteering.Reading reading, boolean isConnected) {
        if (reading == null) {
            view.setText("não visível");
            view.setTextColor(c.textMuted);
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("canal ").append(NetUtils.channel(reading.frequency));
        String width = BandSteering.widthLabel(reading.width);
        if (!width.isEmpty()) sb.append(" · ").append(width);
        String bssid = BandSteering.shortBssid(reading.bssid);
        if (!bssid.isEmpty()) sb.append(" · ").append(bssid);
        sb.append(" · ").append(reading.level).append(" dBm");
        if (isConnected) sb.append("  •  conectado");
        view.setText(sb.toString());
        view.setTextColor(isConnected ? c.text : c.textSecondary);
    }

    private BandSteering.Reading reading(int frequency, int level, String bssid, int width) {
        int band = BandSteering.bandOf(frequency);
        if (band == 0) return null;
        return new BandSteering.Reading(band, frequency, level, bssid, width);
    }

    @SuppressWarnings("deprecation")
    private List<BandSteering.Reading> scanReadings(String ssid, String connectedBssid) {
        List<BandSteering.Reading> out = new ArrayList<BandSteering.Reading>();
        List<ScanResult> results;
        try {
            results = wm == null ? null : wm.getScanResults();
        } catch (SecurityException e) {
            results = null;
        }
        if (results == null) return out;
        String family = family(connectedBssid);
        List<BandSteering.Reading> fallback = new ArrayList<BandSteering.Reading>();
        for (ScanResult scan : results) {
            if (scan.SSID == null || !scan.SSID.equals(ssid)) continue;
            BandSteering.Reading r = reading(scan.frequency, scan.level, scan.BSSID, scan.channelWidth);
            if (r == null) continue;
            String scanFamily = family(scan.BSSID);
            if (family != null && scanFamily != null && family.equals(scanFamily)) out.add(r);
            else fallback.add(r);
        }
        // Roteadores que usam bases de MAC diferentes por banda: completa pelo SSID.
        for (BandSteering.Reading r : fallback) {
            if (!hasBand(out, r.band)) out.add(r);
        }
        return out;
    }

    private static boolean hasBand(List<BandSteering.Reading> list, int band) {
        for (BandSteering.Reading r : list) if (r.band == band) return true;
        return false;
    }

    private static String family(String bssid) {
        if (bssid == null) return null;
        String[] parts = bssid.split(":");
        if (parts.length < 5) return null;
        return (parts[0] + ":" + parts[1] + ":" + parts[2] + ":" + parts[3] + ":" + parts[4]).toUpperCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ teste de caminhada

    private void startWalk() {
        walking = true;
        walkStartMs = System.currentTimeMillis();
        WifiInfo info = wm == null ? null : wm.getConnectionInfo();
        walkStartBand = info == null ? 0 : BandSteering.bandOf(info.getFrequency());
        walkLines.clear();
        walkLogView.setText("");
        walkButton.setText("Parar caminhada");
        walkStatus.setText("Caminhando… afaste-se do AP.");
        walkTicker = new Runnable() {
            @Override public void run() {
                if (!walking) return;
                refresh();
                WifiInfo now = wm == null ? null : wm.getConnectionInfo();
                int band = now == null ? 0 : BandSteering.bandOf(now.getFrequency());
                long seconds = (System.currentTimeMillis() - walkStartMs) / 1000L;
                if (band != 0 && walkStartBand != 0 && band != walkStartBand) {
                    logWalk("trocou para " + BandSteering.bandName(band) + " em " + BandSteering.clock(seconds)
                            + " (" + now.getRssi() + " dBm)");
                    stopWalk(true);
                    return;
                }
                if (seconds >= WALK_TIMEOUT_S) {
                    logWalk("sem troca em " + WALK_TIMEOUT_S + " s ("
                            + BandSteering.bandName(band) + " " + (now == null ? "—" : now.getRssi() + " dBm") + ")");
                    stopWalk(true);
                    return;
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(walkTicker);
    }

    private void stopWalk(boolean evaluate) {
        if (walkTicker != null) handler.removeCallbacks(walkTicker);
        boolean wasWalking = walking;
        walking = false;
        if (walkButton != null) walkButton.setText("Iniciar caminhada");
        if (!wasWalking || !evaluate || walkStatus == null) {
            if (walkStatus != null && wasWalking) walkStatus.setText("Parado.");
            return;
        }
        WifiInfo info = wm == null ? null : wm.getConnectionInfo();
        int band = info == null ? 0 : BandSteering.bandOf(info.getFrequency());
        long seconds = (System.currentTimeMillis() - walkStartMs) / 1000L;
        if (band != 0 && walkStartBand != 0 && band != walkStartBand) {
            walkStatus.setText("Steering atuou: trocou para " + BandSteering.bandName(band)
                    + " em " + BandSteering.clock(seconds) + ".");
            walkStatus.setTextColor(c.good);
        } else {
            walkStatus.setText("Sem troca em " + BandSteering.clock(seconds)
                    + " — veja o veredito acima para saber se a rede deveria ter mudado.");
            walkStatus.setTextColor(c.warn);
        }
    }

    private void updateWalkStatus(WifiInfo info, List<BandSteering.Reading> readings) {
        long seconds = (System.currentTimeMillis() - walkStartMs) / 1000L;
        String band = BandSteering.bandName(BandSteering.bandOf(info.getFrequency()));
        StringBuilder sb = new StringBuilder();
        sb.append("Caminhando… ").append(BandSteering.clock(seconds));
        sb.append(" · ").append(band).append(" ").append(info.getRssi()).append(" dBm");
        for (BandSteering.Reading r : readings) {
            if (r.band != BandSteering.bandOf(info.getFrequency())) {
                sb.append(" · ").append(BandSteering.bandName(r.band)).append(" ").append(r.level).append(" dBm");
            }
        }
        walkStatus.setText(sb.toString());
    }

    private void logWalk(String line) {
        String time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                .format(new java.util.Date());
        walkLines.addFirst(time + " · " + line);
        while (walkLines.size() > 6) walkLines.removeLast();
        StringBuilder sb = new StringBuilder();
        for (String l : walkLines) sb.append(l).append('\n');
        walkLogView.setText(sb.toString());
    }

    private void openWifiSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "Não foi possível abrir os ajustes de Wi-Fi.", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int n) {
        return (int) (getResources().getDisplayMetrics().density * n);
    }
}
