package br.com.brendler.tecnicoanalyzer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.SocketFactory;

/**
 * Gera tráfego de teste para uma porta específica — para medir vazão por porta, testar QoS/firewall
 * ou validar um serviço recém-instalado.
 *
 * <p>TCP: abre conexão e envia blocos de 64 KB até o total pedido (a porta precisa estar aberta).
 * <p>UDP: envia datagramas sem conexão (a porta pode estar fechada; nesse caso nada é confirmado).
 * <p>Taxa: 0 = sem limite (o mais rápido que a rede permitir); &gt;0 = tenta manter esse teto em Mbps.
 */
public final class TrafficGen {

    public interface Listener {
        void onProgress(long sentBytes, long elapsedMs, double mbps);

        void onDone(long sentBytes, long elapsedMs, double mbps, String detail);

        void onError(Exception error);
    }

    private TrafficGen() {
    }

    public static Thread tcp(final SocketFactory factory, final InetAddress address, final int port,
                             final long totalBytes, final int rateMbps,
                             final Listener listener, final AtomicBoolean cancel) {
        Thread thread = new Thread(new Runnable() {
            @Override public void run() {
                long sent = 0;
                long started = System.nanoTime();
                Socket socket = null;
                try {
                    socket = factory.createSocket();
                    socket.connect(new InetSocketAddress(address, port), 5000);
                    socket.setTcpNoDelay(true);
                    OutputStream out = socket.getOutputStream();
                    byte[] buffer = new byte[64 * 1024];
                    new Random(42).nextBytes(buffer);
                    long lastReport = 0;
                    while (sent < totalBytes && !cancel.get()) {
                        int chunk = (int) Math.min(buffer.length, totalBytes - sent);
                        out.write(buffer, 0, chunk);
                        sent += chunk;
                        lastReport = throttle(started, sent, rateMbps, lastReport, listener, totalBytes);
                    }
                    out.flush();
                    long elapsed = (System.nanoTime() - started) / 1_000_000L;
                    if (listener != null) {
                        listener.onDone(sent, elapsed, mbps(sent, elapsed), "TCP " + address.getHostAddress() + ":" + port);
                    }
                } catch (IOException e) {
                    if (listener != null) listener.onError(e);
                } finally {
                    if (socket != null) {
                        try { socket.close(); } catch (IOException ignored) { }
                    }
                }
            }
        }, "trafego-tcp");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    public static Thread udp(final InetAddress address, final int port, final long totalBytes,
                             final int payloadBytes, final int rateMbps,
                             final Listener listener, final AtomicBoolean cancel) {
        Thread thread = new Thread(new Runnable() {
            @Override public void run() {
                long sent = 0;
                long started = System.nanoTime();
                DatagramSocket socket = null;
                try {
                    socket = new DatagramSocket();
                    socket.connect(address, port);
                    int size = Math.max(64, Math.min(payloadBytes, 60_000));
                    byte[] payload = new byte[size];
                    new Random(42).nextBytes(payload);
                    long lastReport = 0;
                    while (sent < totalBytes && !cancel.get()) {
                        int chunk = (int) Math.min(payload.length, totalBytes - sent);
                        socket.send(new DatagramPacket(payload, chunk));
                        sent += chunk;
                        lastReport = throttle(started, sent, rateMbps, lastReport, listener, totalBytes);
                    }
                    long elapsed = (System.nanoTime() - started) / 1_000_000L;
                    if (listener != null) {
                        listener.onDone(sent, elapsed, mbps(sent, elapsed),
                                "UDP " + address.getHostAddress() + ":" + port + " • " + size + " B/datagrama");
                    }
                } catch (IOException e) {
                    if (listener != null) listener.onError(e);
                } finally {
                    if (socket != null) socket.close();
                }
            }
        }, "trafego-udp");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    /** Progresso a cada ~250 ms e respeita o teto de taxa. Devolve o instante do último relatório. */
    private static long throttle(long started, long sent, int rateMbps, long lastReport,
                                 Listener listener, long totalBytes) {
        if (rateMbps > 0) {
            long targetNs = sent * 8000L / rateMbps;
            long elapsedNs = System.nanoTime() - started;
            if (elapsedNs < targetNs) {
                try {
                    Thread.sleep(Math.max(1L, (targetNs - elapsedNs) / 1_000_000L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        long now = System.nanoTime();
        if (now - lastReport > 250_000_000L) {
            if (listener != null) {
                long elapsedMs = (now - started) / 1_000_000L;
                listener.onProgress(sent, elapsedMs, mbps(sent, elapsedMs));
            }
            return now;
        }
        return lastReport;
    }

    static double mbps(long bytes, long elapsedMs) {
        if (elapsedMs <= 0) return 0;
        return (bytes * 8d / 1000d) / elapsedMs;
    }

    /** "12,3 MB" no padrão usado no relatório. */
    static String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024d);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / (1024d * 1024d));
        return String.format(Locale.US, "%.2f GB", bytes / (1024d * 1024d * 1024d));
    }
}
