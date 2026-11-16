package br.com.brendler.tecnicoanalyzer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Regras do band steering, sem dependência do Android (cobertas por teste).
 *
 * <p>Recebe as leituras de varredura do <b>mesmo SSID</b> (com a banda de cada BSSID) e a leitura
 * conectada, e devolve: a melhor leitura de 2,4/5/6 GHz, um veredito e a linha compacta usada na
 * aba Wi-Fi.
 */
final class BandSteering {

    static final int BAND_24 = 1;
    static final int BAND_5 = 2;
    static final int BAND_6 = 3;

    enum Severity { GOOD, INFO, WARN }

    /** Uma leitura de varredura (ou da conexão atual). */
    static final class Reading {
        final int band;
        final int frequency;
        final int level;
        final String bssid;
        /** Largura de canal no código do ScanResult (0=20, 1=40, 2=80, 3=160…). */
        final int width;

        Reading(int band, int frequency, int level, String bssid, int width) {
            this.band = band;
            this.frequency = frequency;
            this.level = level;
            this.bssid = bssid;
            this.width = width;
        }
    }

    static final class Comparison {
        final Reading band24;
        final Reading band5;
        final Reading band6;
        final Reading connected;
        final String verdict;
        final Severity severity;
        final String summary;

        Comparison(Reading band24, Reading band5, Reading band6, Reading connected,
                   String verdict, Severity severity, String summary) {
            this.band24 = band24;
            this.band5 = band5;
            this.band6 = band6;
            this.connected = connected;
            this.verdict = verdict;
            this.severity = severity;
            this.summary = summary;
        }

        Reading forBand(int band) {
            if (band == BAND_24) return band24;
            if (band == BAND_5) return band5;
            if (band == BAND_6) return band6;
            return null;
        }
    }

    private BandSteering() {
    }

    static int bandOf(int frequency) {
        if (frequency >= 5925 && frequency <= 7125) return BAND_6;
        if (frequency >= 4900 && frequency < 5925) return BAND_5;
        if (frequency >= 2400 && frequency <= 2500) return BAND_24;
        return 0;
    }

    static String bandName(int band) {
        switch (band) {
            case BAND_24: return "2,4 GHz";
            case BAND_5: return "5 GHz";
            case BAND_6: return "6 GHz";
            default: return "—";
        }
    }

    /** Melhor leitura de cada banda entre as do mesmo SSID. */
    static Comparison compare(List<Reading> sameSsid, Reading connected) {
        Reading best24 = null, best5 = null, best6 = null;
        for (Reading r : sameSsid) {
            if (r == null) continue;
            if (r.band == BAND_24 && (best24 == null || r.level > best24.level)) best24 = r;
            if (r.band == BAND_5 && (best5 == null || r.level > best5.level)) best5 = r;
            if (r.band == BAND_6 && (best6 == null || r.level > best6.level)) best6 = r;
        }
        // A própria conexão vale como leitura da banda dela, mesmo sem varredura recente.
        if (connected != null) {
            if (connected.band == BAND_24 && (best24 == null || connected.level > best24.level)) best24 = connected;
            if (connected.band == BAND_5 && (best5 == null || connected.level > best5.level)) best5 = connected;
            if (connected.band == BAND_6 && (best6 == null || connected.level > best6.level)) best6 = connected;
        }

        int connectedBand = connected == null ? 0 : connected.band;
        String verdict;
        Severity severity;
        if (best24 != null && best5 != null) {
            int diff = best24.level - best5.level; // positivo: 2,4 melhor
            if (connectedBand == BAND_5 && best5.level <= -67 && diff >= 8) {
                verdict = "Você está no 5 GHz em " + best5.level + " dBm e o 2,4 GHz está em "
                        + best24.level + " dBm: a rede não está te movendo.";
                severity = Severity.WARN;
            } else if (connectedBand == BAND_5 && diff >= 8) {
                verdict = "O 2,4 GHz está " + diff + " dB melhor; observe se a rede move você ao se afastar.";
                severity = Severity.INFO;
            } else if (connectedBand == BAND_5 && diff <= -8) {
                verdict = "Você está no 5 GHz, que está " + (-diff) + " dB melhor que o 2,4 GHz.";
                severity = Severity.GOOD;
            } else if (connectedBand == BAND_24 && diff <= -8) {
                verdict = "Você está no 2,4 GHz e o 5 GHz está " + (-diff) + " dB melhor: aproxime-se do AP.";
                severity = Severity.INFO;
            } else if (connectedBand == BAND_24 && diff >= 8) {
                verdict = "Você está no 2,4 GHz, que está " + diff + " dB melhor que o 5 GHz.";
                severity = Severity.GOOD;
            } else {
                verdict = "Bandas equilibradas (" + Math.abs(diff) + " dB de diferença).";
                severity = Severity.GOOD;
            }
        } else if (best24 != null || best5 != null) {
            verdict = "Só uma banda visível para este SSID: sem comparação de steering.";
            severity = Severity.INFO;
        } else {
            verdict = "Aguardando a varredura para comparar as bandas.";
            severity = Severity.INFO;
        }
        return new Comparison(best24, best5, best6, connected, verdict, severity, summary(best24, best5, connectedBand));
    }

    /** Linha compacta: "2,4 -28 · 5 -35 (conectado)" — usada na aba Wi-Fi. */
    static String summary(Reading band24, Reading band5, int connectedBand) {
        StringBuilder sb = new StringBuilder();
        sb.append("2,4 ").append(band24 == null ? "—" : band24.level + " dBm");
        sb.append(" · 5 ").append(band5 == null ? "—" : band5.level + " dBm");
        if (connectedBand == BAND_24) sb.append(" · 2,4 GHz");
        else if (connectedBand == BAND_5) sb.append(" · 5 GHz");
        else if (connectedBand == BAND_6) sb.append(" · 6 GHz");
        return sb.toString();
    }

    /** Texto da largura de canal a partir do código do ScanResult. */
    static String widthLabel(int width) {
        switch (width) {
            case 0: return "20 MHz";
            case 1: return "40 MHz";
            case 2: return "80 MHz";
            case 3: return "160 MHz";
            case 4: return "80+80 MHz";
            case 5: return "320 MHz";
            default: return "";
        }
    }

    /** "…:B3" — últimos dois octetos, para o técnico diferenciar os rádios. */
    static String shortBssid(String bssid) {
        if (bssid == null) return "";
        String[] parts = bssid.split(":");
        if (parts.length < 2) return bssid;
        return "…:" + parts[parts.length - 2] + ":" + parts[parts.length - 1];
    }

    /** Formata segundos como "0:23". */
    static String clock(long seconds) {
        long m = seconds / 60, s = seconds % 60;
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    /** Cópia ordenada por banda (para depuração/teste). */
    static List<Reading> byBand(List<Reading> readings) {
        List<Reading> out = new ArrayList<Reading>(readings.size());
        for (int band : new int[]{BAND_24, BAND_5, BAND_6}) {
            for (Reading r : readings) {
                if (r != null && r.band == band) out.add(r);
            }
        }
        return out;
    }
}
