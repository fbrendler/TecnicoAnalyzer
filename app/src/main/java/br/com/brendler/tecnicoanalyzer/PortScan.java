package br.com.brendler.tecnicoanalyzer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.SocketFactory;

/**
 * Varredura de portas em paralelo, sem depender de root.
 *
 * <p>TCP: connect() em várias threads (rápido e confiável). FECHADA = o host respondeu "recusado"
 * (porta realmente fechada); SEM RESPOSTA = pacote descartado (filtro/firewall ou host fora).
 * Para portas que falam primeiro (SSH, telnet, RTSP…) o banner é lido; em HTTP/8080 é enviado um
 * HEAD para confirmar que o serviço responde.
 *
 * <p>UDP: envia uma sonda adequada ao serviço (DNS, NTP, SSDP, mDNS) e espera resposta. ABERTA =
 * respondeu; FECHADA = ICMP porta inalcançável; SEM RESPOSTA = aberta ou filtrada (UDP não permite
 * separar os dois casos sem root).
 */
public final class PortScan {

    public enum State { OPEN, CLOSED, FILTERED, ERROR }

    /** Uma porta testada, já formatada para o relatório. */
    public static final class Hit {
        public final int port;
        public final String protocol;
        public final State state;
        public final long rttMs;
        public final String detail;

        Hit(int port, String protocol, State state, long rttMs, String detail) {
            this.port = port;
            this.protocol = protocol;
            this.state = state;
            this.rttMs = rttMs;
            this.detail = detail == null ? "" : detail;
        }

        public String line() {
            String label;
            switch (state) {
                case OPEN: label = "ABERTA"; break;
                case CLOSED: label = "FECHADA"; break;
                case FILTERED: label = "SEM RESPOSTA"; break;
                default: label = "ERRO"; break;
            }
            StringBuilder sb = new StringBuilder();
            sb.append(String.format(Locale.US, "%5d/%-3s %-12s", port, protocol, label));
            if (state == State.OPEN && rttMs > 0) sb.append(String.format(Locale.US, " %4d ms", rttMs));
            String service = NetUtils.serviceName(port);
            if (!service.equals("—")) sb.append("  ").append(service);
            if (!detail.isEmpty()) sb.append("  ").append(detail);
            return sb.toString();
        }
    }

    public interface Listener {
        void onHit(Hit hit);

        /** Chamado no fim: abertas, fechadas, filtradas, erros e duração. */
        void onDone(int open, int closed, int filtered, int errors, long elapsedMs);

        void onError(Exception error);
    }

    private PortScan() {
    }

    public static Thread scanTcp(final SocketFactory factory, final InetAddress address,
                                 final List<Integer> ports, final int timeoutMs, final int parallelism,
                                 final Listener listener, final AtomicBoolean cancel) {
        Thread thread = new Thread(new Runnable() {
            @Override public void run() {
                final AtomicInteger open = new AtomicInteger(), closed = new AtomicInteger(),
                        filtered = new AtomicInteger(), errors = new AtomicInteger();
                long started = System.currentTimeMillis();
                ExecutorService pool = Executors.newFixedThreadPool(
                        Math.max(1, Math.min(parallelism, ports.size())), threads("porta-tcp"));
                List<Future<?>> futures = new ArrayList<Future<?>>();
                try {
                    for (final Integer portBox : ports) {
                        futures.add(pool.submit(new Runnable() {
                            @Override public void run() {
                                if (cancel.get()) return;
                                Hit hit = probeTcp(factory, address, portBox.intValue(), timeoutMs);
                                count(hit, open, closed, filtered, errors);
                                if (listener != null) listener.onHit(hit);
                            }
                        }));
                    }
                    for (Future<?> future : futures) {
                        try {
                            future.get();
                        } catch (Exception ignored) {
                            // a porta apenas não entra no relatório
                        }
                    }
                } finally {
                    pool.shutdownNow();
                }
                if (listener != null && !cancel.get()) {
                    listener.onDone(open.get(), closed.get(), filtered.get(), errors.get(),
                            System.currentTimeMillis() - started);
                }
            }
        }, "portscan-tcp");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    public static Thread scanUdp(final InetAddress address, final List<Integer> ports,
                                 final int timeoutMs, final int parallelism,
                                 final Listener listener, final AtomicBoolean cancel) {
        Thread thread = new Thread(new Runnable() {
            @Override public void run() {
                final AtomicInteger open = new AtomicInteger(), closed = new AtomicInteger(),
                        filtered = new AtomicInteger(), errors = new AtomicInteger();
                long started = System.currentTimeMillis();
                ExecutorService pool = Executors.newFixedThreadPool(
                        Math.max(1, Math.min(parallelism, ports.size())), threads("porta-udp"));
                List<Future<?>> futures = new ArrayList<Future<?>>();
                try {
                    for (final Integer portBox : ports) {
                        futures.add(pool.submit(new Runnable() {
                            @Override public void run() {
                                if (cancel.get()) return;
                                Hit hit = probeUdp(address, portBox.intValue(), timeoutMs);
                                count(hit, open, closed, filtered, errors);
                                if (listener != null) listener.onHit(hit);
                            }
                        }));
                    }
                    for (Future<?> future : futures) {
                        try {
                            future.get();
                        } catch (Exception ignored) {
                            // idem
                        }
                    }
                } finally {
                    pool.shutdownNow();
                }
                if (listener != null && !cancel.get()) {
                    listener.onDone(open.get(), closed.get(), filtered.get(), errors.get(),
                            System.currentTimeMillis() - started);
                }
            }
        }, "portscan-udp");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    // ------------------------------------------------------------------ TCP

    private static Hit probeTcp(SocketFactory factory, InetAddress address, int port, int timeoutMs) {
        long started = System.nanoTime();
        Socket socket = null;
        try {
            socket = factory.createSocket();
            socket.connect(new InetSocketAddress(address, port), timeoutMs);
            long rtt = (System.nanoTime() - started) / 1_000_000L;
            String detail = banner(socket, port);
            return new Hit(port, "TCP", State.OPEN, rtt, detail);
        } catch (SocketTimeoutException e) {
            return new Hit(port, "TCP", State.FILTERED, 0, "");
        } catch (ConnectException e) {
            String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
            boolean refused = message.contains("refused") || message.contains("recus");
            return new Hit(port, "TCP", refused ? State.CLOSED : State.FILTERED, 0, "");
        } catch (IOException e) {
            return new Hit(port, "TCP", State.ERROR, 0, "");
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** Lê o banner de quem fala primeiro; em HTTP tenta um HEAD para confirmar o serviço. */
    private static String banner(Socket socket, int port) {
        try {
            boolean http = port == 80 || port == 8080 || port == 8008 || port == 9000;
            if (http) {
                OutputStream out = socket.getOutputStream();
                out.write("HEAD / HTTP/1.0\r\nUser-Agent: TecnicoAnalyzer\r\n\r\n".getBytes("UTF-8"));
                out.flush();
            }
            socket.setSoTimeout(400);
            InputStream in = socket.getInputStream();
            byte[] buffer = new byte[96];
            int read = in.read(buffer);
            if (read <= 0) return "";
            String text = new String(buffer, 0, read, "UTF-8").trim();
            if (http) {
                int nl = text.indexOf('\r');
                if (nl < 0) nl = text.indexOf('\n');
                if (nl > 0) text = text.substring(0, nl);
            }
            text = text.replaceAll("\\s+", " ");
            return text.length() > 48 ? text.substring(0, 48) : text;
        } catch (IOException e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ UDP

    private static Hit probeUdp(InetAddress address, int port, int timeoutMs) {
        long started = System.nanoTime();
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.connect(address, port);
            socket.setSoTimeout(timeoutMs);
            byte[] probe = udpProbe(port);
            socket.send(new DatagramPacket(probe, probe.length));
            byte[] buffer = new byte[2048];
            DatagramPacket answer = new DatagramPacket(buffer, buffer.length);
            socket.receive(answer);
            long rtt = (System.nanoTime() - started) / 1_000_000L;
            return new Hit(port, "UDP", State.OPEN, rtt, preview(answer.getData(), answer.getLength()));
        } catch (PortUnreachableException e) {
            return new Hit(port, "UDP", State.CLOSED, 0, "");
        } catch (SocketTimeoutException e) {
            return new Hit(port, "UDP", State.FILTERED, 0, "");
        } catch (IOException e) {
            return new Hit(port, "UDP", State.ERROR, 0, "");
        } finally {
            if (socket != null) socket.close();
        }
    }

    /** Sonda por serviço: sem payload adequado, muitos serviços simplesmente ignoram o pacote. */
    static byte[] udpProbe(int port) {
        switch (port) {
            case 53:
            case 5353:
                // DNS: consulta A para example.com (id 0x1234, RD, 1 pergunta).
                return new byte[]{
                        0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                        0x07, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 0x03, 'c', 'o', 'm', 0x00,
                        0x00, 0x01, 0x00, 0x01};
            case 123:
                // NTP: modo cliente, versão 3.
                byte[] ntp = new byte[48];
                ntp[0] = 0x1b;
                return ntp;
            case 1900:
                // SSDP M-SEARCH
                return ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n"
                        + "MAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            default:
                byte[] generic = new byte[24];
                new java.util.Random(7).nextBytes(generic);
                return generic;
        }
    }

    private static String preview(byte[] data, int length) {
        if (length <= 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length && i < 32; i++) {
            int b = data[i] & 0xff;
            sb.append(b >= 0x20 && b < 0x7f ? (char) b : '.');
        }
        return sb.toString().trim();
    }

    // ------------------------------------------------------------------ comum

    private static void count(Hit hit, AtomicInteger open, AtomicInteger closed,
                              AtomicInteger filtered, AtomicInteger errors) {
        switch (hit.state) {
            case OPEN: open.incrementAndGet(); break;
            case CLOSED: closed.incrementAndGet(); break;
            case FILTERED: filtered.incrementAndGet(); break;
            default: errors.incrementAndGet(); break;
        }
    }

    private static ThreadFactory threads(final String prefix) {
        final AtomicInteger counter = new AtomicInteger();
        return new ThreadFactory() {
            @Override public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        };
    }
}

