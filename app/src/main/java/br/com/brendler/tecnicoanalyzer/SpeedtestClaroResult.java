package br.com.brendler.tecnicoanalyzer;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Resultado de uma medicao feita pelo {@link SpeedtestClaro}.
 *
 * <p>As unidades seguem o CLI oficial da Ookla: banda em bits por segundo, bytes em bytes e
 * tempos em milissegundos. {@link #toJson()} devolve o mesmo formato do
 * {@code speedtest -f json}, para reaproveitar o que o app ja faz com o JSON da Ookla.
 */
public final class SpeedtestClaroResult {

    public final long timestampUtcMs;
    public final double pingMs;
    public final double jitterMs;
    public final double pingMinMs;
    public final double pingMaxMs;
    public final long downloadBytes;
    public final long downloadElapsedMs;
    public final double downloadBandwidthBps;
    public final long uploadBytes;
    public final long uploadElapsedMs;
    public final double uploadBandwidthBps;
    public final SpeedtestClaroTable.Server server;
    public final String isp;
    public final String resultId;

    SpeedtestClaroResult(long timestampUtcMs,
                         double pingMs, double jitterMs, double pingMinMs, double pingMaxMs,
                         long downloadBytes, long downloadElapsedMs,
                         long uploadBytes, long uploadElapsedMs,
                         SpeedtestClaroTable.Server server, String isp) {
        this.timestampUtcMs = timestampUtcMs;
        this.pingMs = pingMs;
        this.jitterMs = jitterMs;
        this.pingMinMs = pingMinMs;
        this.pingMaxMs = pingMaxMs;
        this.downloadBytes = downloadBytes;
        this.downloadElapsedMs = downloadElapsedMs;
        this.downloadBandwidthBps = bandwidth(downloadBytes, downloadElapsedMs);
        this.uploadBytes = uploadBytes;
        this.uploadElapsedMs = uploadElapsedMs;
        this.uploadBandwidthBps = bandwidth(uploadBytes, uploadElapsedMs);
        this.server = server;
        this.isp = isp;
        this.resultId = UUID.randomUUID().toString();
    }

    private static double bandwidth(long bytes, long elapsedMs) {
        if (elapsedMs <= 0) return 0d;
        return (bytes * 8d * 1000d) / elapsedMs;
    }

    public double downloadMbps() {
        return downloadBandwidthBps / 1e6;
    }

    public double uploadMbps() {
        return uploadBandwidthBps / 1e6;
    }

    /** JSON no mesmo formato do {@code speedtest -f json}. */
    public String toJson() {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"type\":\"result\",\"timestamp\":\"").append(iso(timestampUtcMs)).append('"');
        sb.append(",\"ping\":{\"jitter\":").append(num(jitterMs))
                .append(",\"latency\":").append(num(pingMs))
                .append(",\"low\":").append(num(pingMinMs))
                .append(",\"high\":").append(num(pingMaxMs)).append('}');
        sb.append(",\"download\":{\"bandwidth\":").append(num(downloadBandwidthBps))
                .append(",\"bytes\":").append(downloadBytes)
                .append(",\"elapsed\":").append(downloadElapsedMs).append('}');
        sb.append(",\"upload\":{\"bandwidth\":").append(num(uploadBandwidthBps))
                .append(",\"bytes\":").append(uploadBytes)
                .append(",\"elapsed\":").append(uploadElapsedMs).append('}');
        if (isp != null) {
            sb.append(",\"isp\":\"").append(escape(isp)).append('"');
        }
        sb.append(",\"server\":{\"id\":").append(server.id)
                .append(",\"name\":\"").append(escape(server.sponsor)).append('"')
                .append(",\"location\":\"").append(escape(server.city)).append('"')
                .append(",\"country\":\"Brazil\"")
                .append(",\"host\":\"").append(escape(server.host)).append('"')
                .append(",\"port\":").append(server.port).append('}');
        sb.append(",\"result\":{\"id\":\"").append(resultId).append("\",\"persisted\":false}}");
        return sb.toString();
    }

    /** Uma linha legivel, para log/relatorio rapido. */
    public String resumo() {
        return String.format(Locale.US, "%s: ping %.1f ms (jitter %.1f), ↓ %.1f Mbps, ↑ %.1f Mbps",
                server.city, pingMs, jitterMs, downloadMbps(), uploadMbps());
    }

    private static String num(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "0";
        return String.format(Locale.US, "%.3f", v);
    }

    private static String iso(long utcMs) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(utcMs));
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.toString();
    }
}
