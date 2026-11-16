package br.com.brendler.tecnicoanalyzer;

import android.net.ConnectivityManager;
import android.net.Network;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Executes one TTL-limited ICMP probe at a time. No hop is fabricated when a router does not reply. */
final class VisualTraceRunner {
    interface Listener {
        void onTarget(String numericAddress);
        void onHop(Hop hop);
        void onFinished(String message);
    }

    static final class Hop {
        final int ttl;
        final String address;
        final String latency;
        final boolean destination;

        Hop(int ttl, String address, String latency, boolean destination) {
            this.ttl = ttl;
            this.address = address;
            this.latency = latency;
            this.destination = destination;
        }

        String label() {
            return String.format(Locale.ROOT, "%02d   %s   %s%s", ttl, address, latency,
                    destination ? "   destino" : "");
        }
    }

    private static final Pattern TIME = Pattern.compile("time[=<]([0-9.]+)\\s*ms");
    private final ConnectivityManager connectivity;
    private volatile boolean cancelled;
    private volatile Process process;

    VisualTraceRunner(ConnectivityManager connectivity) {
        this.connectivity = connectivity;
    }

    void cancel() {
        cancelled = true;
        Process current = process;
        if (current != null) current.destroy();
    }

    void run(String host, boolean ipv6, Listener listener) {
        String end = "Consulta interrompida.";
        try {
            Network network = connectivity.getActiveNetwork();
            if (network == null) throw new IOException("Sem rede ativa.");
            InetAddress destination = null;
            for (InetAddress candidate : network.getAllByName(host)) {
                if ((candidate instanceof Inet6Address) == ipv6) {
                    destination = candidate;
                    break;
                }
            }
            if (destination == null) throw new IOException("O destino não tem endereço " + (ipv6 ? "IPv6" : "IPv4") + ".");
            final InetAddress target = destination;
            final String numeric = target.getHostAddress();
            listener.onTarget(numeric);

            for (int ttl = 1; ttl <= 30 && !cancelled; ttl++) {
                String output = probe(numeric, ipv6, ttl);
                if (cancelled) break;
                if (output.contains("Operation not permitted") || output.contains("Permission denied")) {
                    throw new IOException("O Android bloqueou a sonda ICMP neste aparelho.");
                }
                if (output.contains("invalid option") || output.contains("Usage:")) {
                    throw new IOException("O ping deste Android não aceita TTL para traceroute.");
                }

                String address = parseAddress(output);
                Matcher time = TIME.matcher(output);
                String latency = time.find() ? time.group(1) + " ms" : "—";
                boolean reached = address != null && sameAddress(address, target)
                        && output.toLowerCase(Locale.ROOT).contains("bytes from");
                listener.onHop(new Hop(ttl, address == null ? "* sem resposta" : address, latency, reached));
                if (reached) {
                    end = "Destino alcançado.";
                    return;
                }
            }
            if (cancelled) end = "Consulta interrompida.";
            else end = "Limite de 30 saltos atingido; destino não confirmado.";
        } catch (Exception e) {
            end = cancelled ? "Consulta interrompida." : "Não foi possível concluir: " + safeMessage(e);
        } finally {
            destroyProcess();
            listener.onFinished(end);
        }
    }

    private String probe(String address, boolean ipv6, int ttl) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        String binary = ipv6 && new java.io.File("/system/bin/ping6").canExecute()
                ? "/system/bin/ping6" : "/system/bin/ping";
        command.add(binary);
        if (ipv6 && binary.endsWith("/ping")) command.add("-6");
        command.add("-n");
        command.add("-c");
        command.add("1");
        command.add("-W");
        command.add("1");
        command.add("-t");
        command.add(String.valueOf(ttl));
        command.add(address);
        Process current = new ProcessBuilder(command).redirectErrorStream(true).start();
        process = current;
        StringBuilder output = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(current.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null && output.length() < 12000) {
                    synchronized (output) { output.append(line).append('\n'); }
                }
            } catch (IOException ignored) { }
        }, "visual-trace-output");
        reader.start();
        boolean ended;
        try {
            ended = current.waitFor(4, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            current.destroy();
            Thread.currentThread().interrupt();
            throw e;
        }
        if (!ended) current.destroyForcibly();
        reader.join(500);
        process = null;
        synchronized (output) { return output.toString(); }
    }

    private void destroyProcess() {
        Process current = process;
        process = null;
        if (current != null) {
            current.destroy();
            try {
                if (!current.waitFor(250, TimeUnit.MILLISECONDS)) current.destroyForcibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                current.destroyForcibly();
            }
        }
    }

    private static String parseAddress(String output) {
        for (String line : output.split("\\n")) {
            int marker = line.indexOf("bytes from ");
            if (marker < 0 && !line.startsWith("From ")) continue;
            Matcher parenthesized = Pattern.compile("\\(([0-9a-fA-F:.%]+)\\)").matcher(line);
            if (parenthesized.find()) return parenthesized.group(1);
            String value = marker >= 0 ? line.substring(marker + "bytes from ".length()).trim()
                    : line.substring("From ".length()).trim();
            String token = value.split("\\s+", 2)[0];
            if (token.endsWith(":")) token = token.substring(0, token.length() - 1);
            if (token.matches("[0-9a-fA-F:.%]+") && (token.contains(".") || token.contains(":"))) return token;
        }
        return null;
    }

    private static boolean sameAddress(String candidate, InetAddress target) {
        try {
            String plain = candidate.replaceAll("%.*$", "");
            return InetAddress.getByName(plain).equals(target);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String safeMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
