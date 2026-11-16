package br.com.brendler.tecnicoanalyzer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Funções puras, sem dependência do Android, usadas pela Activity e cobertas por testes unitários. */
final class NetUtils {
    static final int MAX_PORTS = 64;
    // Primeiro caractere alfanumérico ou ':' (IPv6 como ::1). Nunca '-', para não virar opção do ping.
    private static final Pattern HOST = Pattern.compile("[a-zA-Z0-9:][a-zA-Z0-9.:%_-]{0,252}");

    private NetUtils() { }

    static boolean isValidHost(String host) {
        return host != null && HOST.matcher(host).matches() && !host.contains("..");
    }

    static boolean isIpv6Literal(String host) {
        return host != null && host.indexOf(':') >= 0;
    }

    static int channel(int f) {
        if (f == 2484) return 14;
        if (f >= 2412 && f <= 2472) return (f - 2407) / 5;
        if (f == 5935) return 2;
        if (f >= 5955 && f <= 7115) return (f - 5950) / 5;
        if (f >= 5000 && f <= 5895) return (f - 5000) / 5;
        return -1;
    }

    /**
     * Segurança resumida a partir de ScanResult.capabilities, ex.: "[WPA2-PSK-CCMP-128][RSN-PSK-CCMP-128][ESS][WPS]" → "WPA2 (AES)".
     * AES = CCMP/GCMP; TKIP aparece só quando é a única cifra (rede antiga).
     */
    static String securityLabel(String caps) {
        if (caps == null || caps.isBlank()) return "Não informada";
        String c = caps.toUpperCase(java.util.Locale.ROOT);
        String mode;
        if (c.contains("EAP-SUITE-B") || c.contains("EAP_SUITE_B")) mode = "WPA3-Enterprise";
        else if (c.contains("EAP")) mode = c.contains("WPA3") ? "WPA3-Enterprise" : "WPA2-Enterprise";
        else if (c.contains("SAE") && c.contains("PSK")) mode = "WPA2/WPA3";
        else if (c.contains("SAE")) mode = "WPA3";
        else if (c.contains("OWE")) mode = "Aberta (OWE)";
        else if (c.contains("RSN") || c.contains("WPA2")) mode = "WPA2";
        else if (c.contains("WPA")) mode = "WPA";
        else if (c.contains("WEP")) return "WEP";
        else return "Aberta";
        if (c.contains("CCMP") || c.contains("GCMP")) return mode + " (AES)";
        if (c.contains("TKIP")) return mode + " (TKIP)";
        return mode;
    }

    static String width(int w) {
        return switch (w) {
            case 0 -> "20";
            case 1 -> "40";
            case 2 -> "80";
            case 3 -> "160";
            case 4 -> "80+80";
            case 5 -> "320";
            default -> "?";
        };
    }

    /** Aceita "22, 80,,443" e faixas "8000-8010". Itens vazios são ignorados; duplicados, removidos. */
    static List<Integer> parsePorts(String list) {
        LinkedHashSet<Integer> ports = new LinkedHashSet<>();
        for (String raw : (list == null ? "" : list).split(",")) {
            String item = raw.trim();
            if (item.isEmpty()) continue;
            int dash = item.indexOf('-');
            int from, to;
            try {
                if (dash > 0) {
                    from = Integer.parseInt(item.substring(0, dash).trim());
                    to = Integer.parseInt(item.substring(dash + 1).trim());
                } else {
                    from = to = Integer.parseInt(item);
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Porta inválida: \"" + item + "\". Use números de 1 a 65535 separados por vírgula, ou faixas como 8000-8010.");
            }
            if (from < 1 || to > 65535 || from > to)
                throw new IllegalArgumentException("Porta ou faixa inválida: " + item + " (use 1 a 65535).");
            for (int port = from; port <= to; port++) {
                ports.add(port);
                if (ports.size() > MAX_PORTS)
                    throw new IllegalArgumentException("Máximo de " + MAX_PORTS + " portas por teste.");
            }
        }
        if (ports.isEmpty()) throw new IllegalArgumentException("Informe ao menos uma porta TCP.");
        return new ArrayList<>(ports);
    }

    // ---------- MAC ----------

    private static final Pattern MAC_SEPARATED = Pattern.compile(
            "(?i)(?<![0-9a-f])([0-9a-f]{2})([:-])([0-9a-f]{2})\\2([0-9a-f]{2})\\2([0-9a-f]{2})\\2([0-9a-f]{2})\\2([0-9a-f]{2})(?![0-9a-f])");

    /** Formata 6 bytes como AA:BB:CC:DD:EE:FF. Retorna null para 00:00:00:00:00:00 (Samba costuma enviar zeros). */
    static String formatMac(byte[] data, int offset) {
        if (data == null || offset < 0 || offset + 6 > data.length) return null;
        StringBuilder s = new StringBuilder(17);
        boolean zero = true;
        for (int i = 0; i < 6; i++) {
            int b = data[offset + i] & 0xff;
            if (b != 0) zero = false;
            if (i > 0) s.append(':');
            s.append(String.format(Locale.ROOT, "%02X", b));
        }
        return zero ? null : s.toString();
    }

    /** Aceita "aa:bb:cc:dd:ee:ff", "AA-BB-..." ou "aabbccddeeff". Rejeita zeros e broadcast. */
    static String normalizeMac(String value) {
        if (value == null) return null;
        String hex = value.trim().replaceAll("[:\\-.]", "");
        if (!hex.matches("(?i)[0-9a-f]{12}")) return null;
        byte[] b = new byte[6];
        for (int i = 0; i < 6; i++) b[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        String mac = formatMac(b, 0);
        return "FF:FF:FF:FF:FF:FF".equals(mac) ? null : mac;
    }

    /** Procura um MAC com separadores dentro de um texto livre (ex.: serialNumber do UPnP). */
    static String findMac(String text) {
        if (text == null) return null;
        Matcher m = MAC_SEPARATED.matcher(text);
        while (m.find()) {
            String mac = normalizeMac(m.group());
            if (mac != null) return mac;
        }
        return null;
    }

    /** Bit "localmente administrado": MAC privado/aleatório, a OUI não identifica o fabricante. */
    static boolean isRandomMac(String mac) {
        String m = normalizeMac(mac);
        return m != null && (Integer.parseInt(m.substring(0, 2), 16) & 0x02) != 0;
    }

    static long ipv4ToLong(String ip) {
        String[] p = ip == null ? new String[0] : ip.split("\\.");
        if (p.length != 4) return Long.MAX_VALUE;
        long v = 0;
        try { for (String part : p) v = (v << 8) | (Integer.parseInt(part) & 255); }
        catch (NumberFormatException e) { return Long.MAX_VALUE; }
        return v;
    }

    private static final Pattern GENERIC_NAME = Pattern.compile(
            "(?i)^(upnp[ _-]?)?(igd|internet ?gateway ?device|wfa ?device|wan ?device|media ?renderer|media ?server|dmr|dms|basic ?device|device|router|gateway)( ?\\d+)?$");

    /** Nomes que não identificam o equipamento ("UPNP IGD", "WFADevice"...): melhor mostrar fabricante/modelo. */
    static boolean isGenericName(String name) {
        return name == null || name.trim().isEmpty() || GENERIC_NAME.matcher(name.trim()).matches();
    }

    // ---------- NetBIOS (NBSTAT, RFC 1002) ----------

    /** Consulta de status do nome "*": o host responde com sua tabela de nomes e o MAC (unit ID). */
    static byte[] nbstatQuery(int transactionId) {
        byte[] p = new byte[50];
        p[0] = (byte) (transactionId >> 8); p[1] = (byte) transactionId;
        p[5] = 1;                         // QDCOUNT = 1
        p[12] = 0x20;                     // nome codificado com 32 bytes
        p[13] = 'C'; p[14] = 'K';         // '*' (0x2A) em codificação de 1º nível
        for (int i = 15; i < 45; i++) p[i] = 'A'; // demais 15 bytes nulos
        p[47] = 0x21;                     // QTYPE  = NBSTAT
        p[49] = 0x01;                     // QCLASS = IN
        return p;
    }

    /** @return {nome da estação ou null, MAC ou null}, ou null se a resposta for inválida. */
    static String[] parseNbstat(byte[] d, int len) {
        if (d == null || len < 12 || len > d.length) return null;
        int pos = 12;
        while (pos < len) {
            int l = d[pos] & 0xff;
            if (l == 0) { pos++; break; }
            if ((l & 0xC0) == 0xC0) { pos += 2; break; }
            pos += l + 1;
        }
        pos += 10; // TYPE, CLASS, TTL, RDLENGTH
        if (pos >= len) return null;
        int count = d[pos++] & 0xff;
        String name = null;
        for (int i = 0; i < count; i++) {
            if (pos + 18 > len) return null;
            int suffix = d[pos + 15] & 0xff;
            int flags = ((d[pos + 16] & 0xff) << 8) | (d[pos + 17] & 0xff);
            if (name == null && suffix == 0x00 && (flags & 0x8000) == 0) {
                String n = new String(d, pos, 15, StandardCharsets.US_ASCII).trim();
                if (!n.isEmpty()) name = n;
            }
            pos += 18;
        }
        String mac = pos + 6 <= len ? formatMac(d, pos) : null;
        return name == null && mac == null ? null : new String[]{name, mac};
    }

    // ---------- SSDP / UPnP ----------

    static String httpHeader(String message, String header) {
        if (message == null) return null;
        for (String line : message.split("\r?\n")) {
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase(header)) {
                String v = line.substring(c + 1).trim();
                return v.isEmpty() ? null : v;
            }
        }
        return null;
    }

    /** Primeira ocorrência de &lt;tag&gt;valor&lt;/tag&gt; (ignora namespace e maiúsculas). */
    static String xmlTag(String xml, String tag) {
        if (xml == null) return null;
        Matcher m = Pattern.compile("<(?:[\\w-]+:)?" + Pattern.quote(tag) + "\\s*>([^<]*)</", Pattern.CASE_INSENSITIVE).matcher(xml);
        if (!m.find()) return null;
        String v = m.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&").trim();
        return v.isEmpty() ? null : v;
    }

    /** @return {mac, fabricante, modelo, nome} lidos da descrição UPnP do dispositivo raiz. */
    static String[] upnpIdentity(String xml) {
        String mac = normalizeMac(xmlTag(xml, "macAddress"));
        if (mac == null) mac = findMac(xmlTag(xml, "serialNumber"));
        String model = xmlTag(xml, "modelName");
        String number = xmlTag(xml, "modelNumber");
        if (model == null) model = number;
        else if (number != null && !model.toLowerCase(Locale.ROOT).contains(number.toLowerCase(Locale.ROOT))) model += " " + number;
        return new String[]{mac, xmlTag(xml, "manufacturer"), model, xmlTag(xml, "friendlyName")};
    }

    // ---------- Bonjour (TXT do DNS-SD) ----------

    /** @return {mac, fabricante, modelo, nome} a partir dos registros TXT conhecidos (AirPlay, Cast, IPP...). */
    static String[] bonjourIdentity(Map<String, String> txt) {
        String mac = null;
        for (String k : new String[]{"deviceid", "macaddress", "mac", "hwaddr"}) {
            mac = normalizeMac(txtValue(txt, k));
            if (mac != null) break;
        }
        String manufacturer = firstTxt(txt, "usb_MFG", "manufacturer", "mfg");
        String model = firstTxt(txt, "md", "model", "am", "usb_MDL", "ty", "product");
        if (model != null) model = model.replaceAll("^\\((.*)\\)$", "$1").trim();
        return new String[]{mac, manufacturer, model, firstTxt(txt, "fn")};
    }

    private static String firstTxt(Map<String, String> txt, String... keys) {
        for (String k : keys) {
            String v = txtValue(txt, k);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return null;
    }

    private static String txtValue(Map<String, String> txt, String key) {
        if (txt == null) return null;
        for (Map.Entry<String, String> e : txt.entrySet())
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) return e.getValue();
        return null;
    }

    /** "interno" (faixas privadas, CGNAT, loopback, link-local) ou "externo"; null se não for IP. */
    static String scope(String ip) {
        if (ip == null) return null;
        String value = ip.trim();
        if (value.startsWith("[") && value.endsWith("]")) value = value.substring(1, value.length() - 1);
        int percent = value.indexOf('%');
        if (percent > 0) value = value.substring(0, percent);
        if (value.indexOf(':') >= 0) {
            String lower = value.toLowerCase(Locale.ROOT);
            if (lower.equals("::1") || lower.equals("::") || lower.startsWith("fe80:") || lower.startsWith("fc") || lower.startsWith("fd")) return "interno";
            return "externo";
        }
        String[] parts = value.split("\\.");
        if (parts.length != 4) return null;
        int[] octet = new int[4];
        for (int i = 0; i < 4; i++) {
            try { octet[i] = Integer.parseInt(parts[i]); } catch (NumberFormatException e) { return null; }
            if (octet[i] < 0 || octet[i] > 255) return null;
        }
        if (octet[0] == 10 || octet[0] == 127 || octet[0] == 0) return "interno";
        if (octet[0] == 172 && octet[1] >= 16 && octet[1] <= 31) return "interno";
        if (octet[0] == 192 && octet[1] == 168) return "interno";
        if (octet[0] == 169 && octet[1] == 254) return "interno";
        if (octet[0] == 100 && octet[1] >= 64 && octet[1] <= 127) return "interno";
        if (octet[0] >= 224) return "interno";
        return "externo";
    }

    /** Rótulo do serviço mais comum da porta; é só referência, não confirma o que está rodando. */
    static String serviceName(int port) {
        return switch (port) {
            case 21 -> "FTP"; case 22 -> "SSH"; case 23 -> "Telnet"; case 25 -> "SMTP";
            case 53 -> "DNS"; case 67, 68 -> "DHCP"; case 80 -> "HTTP"; case 110 -> "POP3";
            case 123 -> "NTP"; case 143 -> "IMAP"; case 161, 162 -> "SNMP"; case 179 -> "BGP";
            case 389, 636 -> "LDAP"; case 443 -> "HTTPS"; case 445 -> "SMB"; case 514 -> "Syslog";
            case 554 -> "RTSP"; case 631 -> "IPP"; case 993, 995 -> "IMAP/POP3 TLS";
            case 1194 -> "OpenVPN"; case 1723 -> "PPTP"; case 1883 -> "MQTT"; case 1900 -> "SSDP";
            case 3306 -> "MySQL"; case 3389 -> "RDP"; case 5060, 5061 -> "SIP"; case 5353 -> "mDNS";
            case 5432 -> "PostgreSQL"; case 5555 -> "ADB"; case 6379 -> "Redis"; case 8008, 8009 -> "Cast";
            case 8080 -> "HTTP alt."; case 8443 -> "HTTPS alt."; case 9000 -> "HTTP 9000";
            case 27017 -> "MongoDB"; default -> "—";
        };
    }
}
