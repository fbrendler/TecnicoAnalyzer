package br.com.brendler.tecnicoanalyzer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Traduz o código do modelo (Build.MODEL, ex.: "SM-S938B") para o nome comercial ("Samsung Galaxy S25 Ultra").
 * Duas fontes: uma tabela embutida (funciona offline) e a lista oficial de aparelhos do Google Play,
 * consultada online para os lançamentos que a tabela ainda não conhece.
 */
final class DeviceModelCatalog {
    private DeviceModelCatalog() { }

    /** Lista pública do Google Play: Retail Branding, Marketing Name, Device, Model (UTF-16, ~MBs). */
    static final String SUPPORTED_DEVICES_URL = "https://storage.googleapis.com/play_public/supported_devices.csv";

    /**
     * Samsung: chave = "SM-" + 4 caracteres (a letra final é só a região: B, U, N, E, M, 0...).
     * Para incluir lançamentos novos, basta acrescentar uma linha aqui.
     */
    private static final Map<String, String> EMBEDDED = new HashMap<>();
    private static void add(String name, String... codes) { for (String code : codes) EMBEDDED.put(code, name); }
    static {
        // Galaxy S
        add("Samsung Galaxy S25 Ultra", "SM-S938");
        add("Samsung Galaxy S25+", "SM-S936");
        add("Samsung Galaxy S25", "SM-S931");
        add("Samsung Galaxy S25 Edge", "SM-S937");
        add("Samsung Galaxy S25 FE", "SM-S731");
        add("Samsung Galaxy S24 Ultra", "SM-S928");
        add("Samsung Galaxy S24+", "SM-S926");
        add("Samsung Galaxy S24", "SM-S921");
        add("Samsung Galaxy S24 FE", "SM-S721");
        add("Samsung Galaxy S23 Ultra", "SM-S918");
        add("Samsung Galaxy S23+", "SM-S916");
        add("Samsung Galaxy S23", "SM-S911");
        add("Samsung Galaxy S23 FE", "SM-S711");
        // Galaxy Z
        add("Samsung Galaxy Z Fold7", "SM-F966");
        add("Samsung Galaxy Z Flip7", "SM-F766");
        add("Samsung Galaxy Z Flip7 FE", "SM-F761");
        add("Samsung Galaxy Z Fold6", "SM-F956");
        add("Samsung Galaxy Z Flip6", "SM-F741");
        add("Samsung Galaxy Z Fold5", "SM-F946");
        add("Samsung Galaxy Z Flip5", "SM-F731");
        // Galaxy A
        add("Samsung Galaxy A56 5G", "SM-A566");
        add("Samsung Galaxy A36 5G", "SM-A366");
        add("Samsung Galaxy A26 5G", "SM-A266");
        add("Samsung Galaxy A16 5G", "SM-A166");
        add("Samsung Galaxy A16", "SM-A165");
        add("Samsung Galaxy A06", "SM-A065");
        add("Samsung Galaxy A55 5G", "SM-A556");
        add("Samsung Galaxy A35 5G", "SM-A356");
        add("Samsung Galaxy A25 5G", "SM-A256");
        add("Samsung Galaxy A15 5G", "SM-A156");
        add("Samsung Galaxy A15", "SM-A155");
        add("Samsung Galaxy A05s", "SM-A057");
        add("Samsung Galaxy A05", "SM-A055");
        add("Samsung Galaxy A54 5G", "SM-A546");
        add("Samsung Galaxy A34 5G", "SM-A346");
        add("Samsung Galaxy A24", "SM-A245");
        add("Samsung Galaxy A14 5G", "SM-A146");
        add("Samsung Galaxy A14", "SM-A145");
        // Galaxy M
        add("Samsung Galaxy M55 5G", "SM-M556");
        add("Samsung Galaxy M35 5G", "SM-M356");
        add("Samsung Galaxy M15 5G", "SM-M156");
        add("Samsung Galaxy M54 5G", "SM-M546");
        add("Samsung Galaxy M34 5G", "SM-M346");
        add("Samsung Galaxy M14 5G", "SM-M146");
    }

    /** Chave de busca na tabela embutida: "SM-S938B/DS" -> "SM-S938". Outros fabricantes: o próprio código. */
    static String embeddedKey(String model) {
        if (model == null) return "";
        String m = model.trim().toUpperCase(Locale.ROOT);
        int slash = m.indexOf('/');
        if (slash > 0) m = m.substring(0, slash);
        if (m.startsWith("SM-") && m.length() >= 7) return m.substring(0, 7);
        return m;
    }

    /** Nome comercial na tabela embutida, ou "" se o modelo não estiver nela. */
    static String lookupEmbedded(String model) {
        String name = EMBEDDED.get(embeddedKey(model));
        return name == null ? "" : name;
    }

    /** Separa uma linha CSV respeitando aspas (campos com vírgula e "" como aspas literais). */
    static List<String> parseCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                    else quoted = false;
                } else cur.append(ch);
            } else if (ch == '"') quoted = true;
            else if (ch == ',') { out.add(cur.toString()); cur.setLength(0); }
            else cur.append(ch);
        }
        out.add(cur.toString());
        return out;
    }

    /**
     * Procura o modelo no CSV do Google Play (colunas: marca, nome comercial, device, model).
     * Casa primeiro pela coluna Model; se não achar, pelo codinome (Build.DEVICE). Devolve "" se não achar.
     */
    static String findInCsv(Reader source, String model, String device) throws IOException {
        String wantModel = model == null ? "" : model.trim();
        String wantDevice = device == null ? "" : device.trim();
        String byDevice = "";
        try (BufferedReader r = new BufferedReader(source)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '﻿' && line.length() == 1) continue;
                List<String> f = parseCsvLine(line.charAt(0) == '﻿' ? line.substring(1) : line);
                if (f.size() < 4) continue;
                String name = displayName(f.get(0), f.get(1));
                if (name.isEmpty()) continue;
                if (!wantModel.isEmpty() && f.get(3).trim().equalsIgnoreCase(wantModel)) return name;
                if (byDevice.isEmpty() && !wantDevice.isEmpty() && f.get(2).trim().equalsIgnoreCase(wantDevice)) byDevice = name;
            }
        }
        return byDevice;
    }

    /** "samsung" + "Galaxy S25 Ultra" -> "Samsung Galaxy S25 Ultra"; "Xiaomi" + "POCO X5 Pro 5G" fica sem a marca. */
    static String displayName(String brand, String marketing) {
        String name = marketing == null ? "" : marketing.trim();
        if (name.isEmpty()) return "";
        if (name.startsWith("Galaxy")) return "Samsung " + name;
        if (name.toLowerCase(Locale.ROOT).startsWith("moto") && brand != null && brand.trim().equalsIgnoreCase("motorola"))
            return "Motorola " + name;
        return name;
    }

    /** Consulta online (bloqueante; chamar fora da thread principal). "" se não achar. */
    static String fetchOnline(String model, String device) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(SUPPORTED_DEVICES_URL).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            // O arquivo do Google é UTF-16 com BOM; "UTF-16" lê o BOM e escolhe a ordem dos bytes.
            return findInCsv(new InputStreamReader(c.getInputStream(), "UTF-16"), model, device);
        } finally {
            c.disconnect();
        }
    }
}
