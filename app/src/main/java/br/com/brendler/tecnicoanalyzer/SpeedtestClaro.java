package br.com.brendler.tecnicoanalyzer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Medidor de velocidade que roda <b>dentro do app</b> contra os servidores Claro (Ookla),
 * sem depender do binario do CLI (que o Android bloqueia por seccomp em processo de app).
 *
 * <p>Faz tres etapas, como o Speedtest:
 * <ol>
 *   <li>latencia: N requisicoes pequenas a {@code /speedtest/latency.txt};</li>
 *   <li>download: leituras paralelas de {@code /download?size=...} por ~10 s;</li>
 *   <li>upload: POSTs paralelos para {@code /speedtest/upload.php} por ~8 s.</li>
 * </ol>
 *
 * <p>Uso tipico (fora da thread de UI):
 * <pre>{@code
 * SpeedtestClaroTable.Server server = SpeedtestClaroTable.byCity("Florianopolis");
 * SpeedtestClaro.Canceller canceller = new SpeedtestClaro.Canceller();
 * SpeedtestClaro.runAsync(server, new SpeedtestClaro.Config(), listener, canceller);
 * }</pre>
 *
 * <p>Nao usa nenhuma API do Android: da para rodar o mesmo codigo na JVM (testes/CI).
 */
public final class SpeedtestClaro {

    /** Etapas reportadas ao listener. */
    public enum Phase { LATENCY, DOWNLOAD, UPLOAD, DONE }

    /** Callbacks de progresso. Chamados em thread de background: publique na UI com runOnUiThread. */
    public interface Listener {
        void onPhase(Phase phase);

        /** {@code mbps} e a taxa parcial da etapa atual; {@code bytes} e o total do teste. */
        void onProgress(Phase phase, double mbps, long bytes);

        void onResult(SpeedtestClaroResult result);

        void onError(Exception error);
    }

    /** Parametros do teste. Os padroes imitam o CLI (10 s down, 8 s up) e funcionam bem em 4G/5G. */
    public static final class Config {
        public int latencySamples = 10;
        /** Primeiras amostras sao descartadas (TCP/TLS aquecendo). */
        public int latencyWarmup = 2;
        public int downloadSeconds = 10;
        public int uploadSeconds = 8;
        /** Bytes medidos so depois deste aquecimento. */
        public int downloadWarmupMs = 1500;
        public int uploadWarmupMs = 1000;
        public int downloadStreams = 4;
        public int uploadStreams = 3;
        /** Tamanho de cada requisicao de download. */
        public int downloadRequestBytes = 25_000_000;
        /** Tamanho de cada POST de upload. */
        public int uploadChunkBytes = 2_000_000;
        public int connectTimeoutMs = 10_000;
        public int readTimeoutMs = 30_000;
        /**
         * Parada antecipada: depois deste tempo medindo, a etapa termina quando a média ficou estável
         * (variação até {@link #stableTolerance}) nos últimos {@link #stableWindowMs}. Gasta menos
         * dados e tempo; os tempos acima viram limite máximo. 0 = sempre usar o tempo inteiro.
         */
        public int minMeasureMs = 3_000;
        public int stableWindowMs = 2_000;
        public double stableTolerance = 0.04;
        /** Opcional: operadora medida, para sair no JSON igual ao CLI da Ookla. */
        public String isp;
    }

    /** Permite abortar um teste em andamento (botao "cancelar"). */
    public static final class Canceller {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);

        public void cancel() {
            cancelled.set(true);
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    private SpeedtestClaro() {
    }

    /** Roda em uma thread propria e devolve a thread (da para dar join/interrupt). */
    public static Thread runAsync(final SpeedtestClaroTable.Server server,
                                  final Config config,
                                  final Listener listener,
                                  final Canceller canceller) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SpeedtestClaroResult result = SpeedtestClaro.run(server, config, listener, canceller);
                    if (listener != null) listener.onResult(result);
                } catch (Exception e) {
                    if (listener != null) listener.onError(e);
                }
            }
        }, "speedtest-claro");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** Versao sincrona: bloqueia ate terminar. Chame de uma thread de background. */
    public static SpeedtestClaroResult run(SpeedtestClaroTable.Server server,
                                           Config config,
                                           Listener listener,
                                           Canceller canceller) throws IOException {
        if (server == null) throw new IllegalArgumentException("servidor nulo");
        if (config == null) config = new Config();
        if (canceller == null) canceller = new Canceller();
        long startedAt = System.currentTimeMillis();

        emitPhase(listener, Phase.LATENCY);
        double[] lat = measureLatency(server, config, listener, canceller);

        emitPhase(listener, Phase.DOWNLOAD);
        long[] down = measureDownload(server, config, listener, canceller);
        if (down[0] <= 0) {
            throw new IOException("Download nao transferiu nenhum byte em " + server.baseUrl());
        }

        emitPhase(listener, Phase.UPLOAD);
        long[] up = measureUpload(server, config, listener, canceller);
        if (up[0] <= 0) {
            throw new IOException("Upload nao transferiu nenhum byte em " + server.baseUrl());
        }

        emitPhase(listener, Phase.DONE);
        return new SpeedtestClaroResult(startedAt, lat[0], lat[3], lat[1], lat[2],
                down[0], down[1], up[0], up[1], server, config.isp);
    }

    // ------------------------------------------------------------------ latencia

    /** Devolve {media, min, max, jitter} em ms. */
    private static double[] measureLatency(SpeedtestClaroTable.Server server, Config cfg,
                                           Listener listener, Canceller canceller) throws IOException {
        String url = server.baseUrl() + "/speedtest/latency.txt";
        List<Double> samples = new ArrayList<Double>();
        IOException last = null;
        for (int i = 0; i < cfg.latencySamples; i++) {
            checkCancelled(canceller);
            long t0 = System.nanoTime();
            try {
                // Sem disconnect(): a conexão fica viva (keep-alive) e as amostras seguintes medem só
                // a ida e volta da requisição, sem abrir TCP de novo a cada vez.
                HttpURLConnection conn = open(url, cfg);
                readAll(conn.getInputStream());
                double ms = (System.nanoTime() - t0) / 1e6;
                if (i >= cfg.latencyWarmup) samples.add(Double.valueOf(ms));
            } catch (IOException e) {
                last = e;
            }
        }
        if (samples.isEmpty()) {
            throw last != null ? last : new IOException("Sem amostras de latencia");
        }
        double sum = 0, min = Double.MAX_VALUE, max = 0;
        for (double v : samples) {
            sum += v;
            if (v < min) min = v;
            if (v > max) max = v;
        }
        double avg = sum / samples.size();
        double jitter = 0;
        for (int i = 1; i < samples.size(); i++) {
            jitter += Math.abs(samples.get(i) - samples.get(i - 1));
        }
        if (samples.size() > 1) jitter /= (samples.size() - 1);
        if (listener != null) listener.onProgress(Phase.LATENCY, 0, 0);
        return new double[]{avg, min, max, jitter};
    }

    // ------------------------------------------------------------------ download

    /** Devolve {bytes medidos, duracao ms}. */
    private static long[] measureDownload(final SpeedtestClaroTable.Server server, final Config cfg,
                                          final Listener listener, final Canceller canceller) throws IOException {
        final AtomicLong totalBytes = new AtomicLong();
        final AtomicBoolean stop = new AtomicBoolean(false);
        final String url = server.baseUrl() + "/download?size=" + cfg.downloadRequestBytes;
        ExecutorService pool = Executors.newFixedThreadPool(cfg.downloadStreams, namedThreads("speedtest-down"));
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (int i = 0; i < cfg.downloadStreams; i++) {
            futures.add(pool.submit(new Callable<Void>() {
                @Override public Void call() {
                    // Buffer por conexão; as threads só somam bytes (o progresso é calculado por quem espera).
                    byte[] buffer = new byte[64 * 1024];
                    int failures = 0;
                    while (!stop.get() && !canceller.isCancelled()) {
                        HttpURLConnection conn = null;
                        try {
                            conn = open(url, cfg);
                            InputStream in = conn.getInputStream();
                            int n;
                            while (!stop.get() && (n = in.read(buffer)) > 0) totalBytes.addAndGet(n);
                            failures = 0;
                        } catch (IOException e) {
                            if (++failures >= 3) return null;
                        } finally {
                            // Ao parar no meio de uma requisição, fecha a conexão para não baixar o resto.
                            if (conn != null) conn.disconnect();
                        }
                    }
                    return null;
                }
            }));
        }
        long[] measured = watch(Phase.DOWNLOAD, cfg.downloadWarmupMs, cfg.downloadSeconds, cfg,
                totalBytes, stop, pool, futures, listener, canceller);
        checkCancelled(canceller);
        return measured;
    }

    // ------------------------------------------------------------------ upload

    /** Devolve {bytes medidos, duracao ms}. */
    private static long[] measureUpload(final SpeedtestClaroTable.Server server, final Config cfg,
                                        final Listener listener, final Canceller canceller) throws IOException {
        final AtomicLong totalBytes = new AtomicLong();
        final AtomicBoolean stop = new AtomicBoolean(false);
        final byte[] payload = new byte[Math.max(64 * 1024, cfg.uploadChunkBytes)];
        new Random(42).nextBytes(payload);
        final String url = server.baseUrl() + "/speedtest/upload.php";
        ExecutorService pool = Executors.newFixedThreadPool(cfg.uploadStreams, namedThreads("speedtest-up"));
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (int i = 0; i < cfg.uploadStreams; i++) {
            futures.add(pool.submit(new Callable<Void>() {
                @Override public Void call() {
                    int failures = 0;
                    while (!stop.get() && !canceller.isCancelled()) {
                        HttpURLConnection conn = null;
                        try {
                            conn = open(url, cfg);
                            conn.setRequestMethod("POST");
                            conn.setDoOutput(true);
                            conn.setFixedLengthStreamingMode(payload.length);
                            conn.setRequestProperty("Content-Type", "application/octet-stream");
                            OutputStream out = conn.getOutputStream();
                            int offset = 0;
                            while (offset < payload.length && !stop.get()) {
                                int chunk = Math.min(32 * 1024, payload.length - offset);
                                out.write(payload, offset, chunk);
                                offset += chunk;
                                totalBytes.addAndGet(chunk);
                            }
                            if (offset < payload.length) return null; // parou no meio: só fecha
                            out.close();
                            readAll(conn.getInputStream());
                            failures = 0;
                        } catch (IOException e) {
                            if (++failures >= 3) return null;
                        } finally {
                            if (conn != null) conn.disconnect();
                        }
                    }
                    return null;
                }
            }));
        }
        long[] measured = watch(Phase.UPLOAD, cfg.uploadWarmupMs, cfg.uploadSeconds, cfg,
                totalBytes, stop, pool, futures, listener, canceller);
        checkCancelled(canceller);
        return measured;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Acompanha uma etapa a cada 250 ms: descarta o aquecimento, informa o progresso e encerra no
     * tempo máximo ou antes, quando a média estabiliza ({@link #isStable}). Devolve {bytes, ms}.
     */
    private static long[] watch(Phase phase, int warmupMs, int maxSeconds, Config cfg,
                                AtomicLong totalBytes, AtomicBoolean stop, ExecutorService pool,
                                List<Future<?>> futures, Listener listener, Canceller canceller) {
        final long tickMs = 250;
        long start = System.nanoTime();
        long deadline = start + maxSeconds * 1_000_000_000L;
        long warmupEnd = start + warmupMs * 1_000_000L;
        long baseBytes = -1, baseAt = 0, measuredBytes = 0, measuredMs = 1;
        List<Double> averages = new ArrayList<Double>();
        try {
            while (!canceller.isCancelled() && !allDone(futures)) {
                try {
                    Thread.sleep(tickMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                long now = System.nanoTime();
                long bytes = totalBytes.get();
                if (now < warmupEnd) continue;
                if (baseBytes < 0) { baseBytes = bytes; baseAt = now; continue; }
                measuredBytes = bytes - baseBytes;
                measuredMs = Math.max(1, (now - baseAt) / 1_000_000L);
                double mbps = (measuredBytes * 8d / 1000d) / measuredMs;
                averages.add(Double.valueOf(mbps));
                if (listener != null) listener.onProgress(phase, mbps, bytes);
                if (now >= deadline) break;
                if (isStable(averages, measuredMs, cfg, tickMs)) break;
            }
        } finally {
            stop.set(true);
            for (Future<?> f : futures) {
                try {
                    f.get(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    f.cancel(true);
                }
            }
            pool.shutdownNow();
        }
        if (baseBytes < 0) { // terminou antes do fim do aquecimento (link muito lento ou erro): usa tudo
            measuredBytes = totalBytes.get();
            measuredMs = Math.max(1, (System.nanoTime() - start) / 1_000_000L);
        }
        return new long[]{measuredBytes, measuredMs};
    }

    /** Média estável: depois de {@code minMeasureMs}, as médias da janela variam até a tolerância. */
    static boolean isStable(List<Double> averages, long measuredMs, Config cfg, long tickMs) {
        if (cfg.minMeasureMs <= 0 || measuredMs < cfg.minMeasureMs) return false;
        int window = (int) Math.max(2, cfg.stableWindowMs / tickMs);
        if (averages.size() < window) return false;
        double min = Double.MAX_VALUE, max = 0;
        for (int i = averages.size() - window; i < averages.size(); i++) {
            double v = averages.get(i);
            if (v < min) min = v;
            if (v > max) max = v;
        }
        return max > 0 && (max - min) / max <= cfg.stableTolerance;
    }

    private static boolean allDone(List<Future<?>> futures) {
        for (Future<?> f : futures) if (!f.isDone()) return false;
        return true;
    }

    private static ThreadFactory namedThreads(final String prefix) {
        final AtomicInteger counter = new AtomicInteger();
        return new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, prefix + "-" + counter.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        };
    }

    private static HttpURLConnection open(String url, Config cfg) throws IOException {
        URLConnection urlConnection = URI.create(url).toURL().openConnection();
        HttpURLConnection conn = (HttpURLConnection) urlConnection;
        conn.setConnectTimeout(cfg.connectTimeoutMs);
        conn.setReadTimeout(cfg.readTimeoutMs);
        conn.setUseCaches(false);
        conn.setRequestProperty("User-Agent", "TecnicoAnalyzer/1.0");
        conn.setRequestProperty("Cache-Control", "no-cache");
        return conn;
    }

    private static void emitPhase(Listener listener, Phase phase) {
        if (listener != null) listener.onPhase(phase);
    }

    private static void checkCancelled(Canceller canceller) throws InterruptedIOException {
        if (canceller.isCancelled()) throw new InterruptedIOException("Teste cancelado");
    }

    private static void readAll(InputStream in) throws IOException {
        try {
            byte[] buf = new byte[16 * 1024];
            while (in.read(buf) > 0) {
                // descarta: so queremos consumir a resposta
            }
        } finally {
            in.close();
        }
    }

    /** Texto pronto para a UI (etapa atual). */
    public static String phaseLabel(Phase phase) {
        switch (phase) {
            case LATENCY: return "Medindo latência";
            case DOWNLOAD: return "Medindo download";
            case UPLOAD: return "Medindo upload";
            default: return "Concluído";
        }
    }

    /** Util para logs: "12,3 Mbps" no padrao pt-BR. */
    public static String formatMbps(double mbps) {
        return String.format(Locale.US, "%.1f Mbps", mbps);
    }
}

