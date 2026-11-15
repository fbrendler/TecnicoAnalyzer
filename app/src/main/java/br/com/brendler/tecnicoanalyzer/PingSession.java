package br.com.brendler.tecnicoanalyzer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Owns one foreground continuous ping process; cancellation also covers the startup race. */
final class PingSession {
    private Process process;
    private volatile boolean stopped;

    static List<String> command(String host) {
        if (!NetUtils.isValidHost(host)) throw new IllegalArgumentException("Informe um IP ou domínio válido.");
        // No Android, -t muda o TTL; sem -c o ping é contínuo, como o PING -t do Windows.
        // -O imprime "no answer yet" para cada pacote sem resposta: permite contar a perda em tempo real.
        return Arrays.asList(NetUtils.isIpv6Literal(host)?"/system/bin/ping6":"/system/bin/ping", "-n", "-O", "-i", "1", "-W", "2", host);
    }

    synchronized void stop() {
        stopped = true;
        if (process != null) process.destroy();
    }

    void run(String host, Consumer<String> output) throws IOException, InterruptedException {
        synchronized (this) {
            if (stopped) return;
            process = new ProcessBuilder(command(host)).redirectErrorStream(true).start();
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (!stopped && (line = reader.readLine()) != null) output.accept(line);
            if (!stopped) {
                int code = process.waitFor();
                output.accept("Ping encerrado pelo sistema. Código de saída: " + code);
            }
        } catch (IOException e) {
            if (!stopped) throw e;
        } finally {
            process.destroy();
            if (!process.waitFor(300,TimeUnit.MILLISECONDS)) process.destroyForcibly();
        }
    }

    /** Estatística do ping contínuo a partir das linhas do ping (respostas e "no answer yet" do -O). */
    static final class Stats {
        private static final java.util.regex.Pattern SEQ=java.util.regex.Pattern.compile("icmp_seq=(\\d+)");
        private static final java.util.regex.Pattern TIME=java.util.regex.Pattern.compile("time[=<]([0-9.]+)\\s*ms");
        private int sent, received;
        private double min=Double.MAX_VALUE, max, sum;
        void accept(String line) {
            java.util.regex.Matcher seq=SEQ.matcher(line);
            if(seq.find()) sent=Math.max(sent,Integer.parseInt(seq.group(1)));
            java.util.regex.Matcher time=TIME.matcher(line);
            if(line.contains("bytes from")&&time.find()) {
                double ms=Double.parseDouble(time.group(1));
                received++; sum+=ms; min=Math.min(min,ms); max=Math.max(max,ms);
            }
        }
        int sent() { return sent; }
        int received() { return received; }
        /** Ex.: "Enviados 10 · Recebidos 9 · Perda 10% · Mín 4.1 / Méd 6.3 / Máx 12.0 ms". */
        String summary() {
            if(sent==0) return "Nenhum pacote enviado.";
            int loss=(int)Math.round(100.0*(sent-Math.min(received,sent))/sent);
            String s=String.format(java.util.Locale.ROOT,"Enviados %d · Recebidos %d · Perda %d%%",sent,received,loss);
            if(received>0) s+=String.format(java.util.Locale.ROOT," · Mín %.1f / Méd %.1f / Máx %.1f ms",min,sum/received,max);
            return s;
        }
    }

    static final class Output {
        private final ArrayDeque<String> lines = new ArrayDeque<>();
        private final int limit;
        Output(int limit) { if(limit<1) throw new IllegalArgumentException("Limite inválido"); this.limit=limit; }
        String append(String line) {
            lines.addLast(line.length()>1000?line.substring(0,1000):line);
            while(lines.size()>limit) lines.removeFirst();
            return String.join("\n",lines);
        }
    }
}
