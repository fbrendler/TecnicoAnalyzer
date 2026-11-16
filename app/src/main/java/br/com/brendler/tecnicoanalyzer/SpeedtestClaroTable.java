package br.com.brendler.tecnicoanalyzer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Servidores Claro (Ookla) usados pelo medidor embarcado, com a cidade de cada um.
 *
 * <p>Os IDs, hosts e coordenadas foram conferidos em 2026-11-15 contra a API publica
 * https://www.speedtest.net/api/js/servers. Servidores da Ookla podem mudar de ID/host com o
 * tempo: se um teste falhar, use {@link #nearest(double, double)} para escolher por proximidade.
 */
public final class SpeedtestClaroTable {

    /** Um servidor Claro com a cidade que ele atende. */
    public static final class Server {
        public final int id;
        public final String city;
        public final String uf;
        public final String sponsor;
        public final String host;
        public final int port;
        public final double lat;
        public final double lon;

        Server(int id, String city, String uf, String sponsor, String host, int port, double lat, double lon) {
            this.id = id;
            this.city = city;
            this.uf = uf;
            this.sponsor = sponsor;
            this.host = host;
            this.port = port;
            this.lat = lat;
            this.lon = lon;
        }

        public String baseUrl() {
            return "http://" + host + ":" + port;
        }

        @Override public String toString() {
            return sponsor + " (" + city + "/" + uf + ", id " + id + ")";
        }
    }

    private static final List<Server> SERVERS;

    static {
        List<Server> list = new ArrayList<Server>();
        list.add(new Server(21853, "Belém", "PA", "Claro Fibra - BLM", "velocimetro-blm.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -1.4558d, -48.5039d));
        list.add(new Server(22248, "São Luís", "MA", "Claro Fibra - SLS", "velocimetro-sls.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -2.5283d, -44.3044d));
        list.add(new Server(22139, "Manaus", "AM", "Claro Fibra - MNS", "velocimetro-mns.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -3.1d, -60.0167d));
        list.add(new Server(17728, "Fortaleza", "CE", "Claro Fibra - FLA", "velocimetro-fla.virtua.com.br", 8080, -3.7183d, -38.5428d));
        list.add(new Server(22062, "Teresina", "PI", "Claro Fibra - TSA", "velocimetro-tsa.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -5.0949d, -42.8042d));
        list.add(new Server(21938, "Recife", "PE", "Claro Fibra - RCE", "velocimetro-rce.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -8.05d, -34.9d));
        list.add(new Server(21861, "Rio Branco", "AC", "Claro Fibra - RBO", "velocimetro-rbo.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -9.9754d, -67.8249d));
        list.add(new Server(21836, "Salvador", "BA", "Claro Fibra - SDR", "velocimetro-sdr.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -12.9747d, -38.4767d));
        list.add(new Server(22060, "Cuiabá", "MT", "Claro Fibra - CBA", "velocimetro-cba.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -15.6014d, -56.0979d));
        list.add(new Server(15014, "Brasília", "DF", "Claro Fibra - BSB", "velocimetro-bsb.virtua.com.br", 8080, -15.781d, -47.9196d));
        list.add(new Server(22061, "Goiânia", "GO", "Claro Fibra - GOI", "velocimetro-goi.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -16.6869d, -49.2648d));
        list.add(new Server(22406, "Belo Horizonte", "MG", "Claro Fibra - BHZ", "velocimetro-bhz.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -19.9167d, -43.9333d));
        list.add(new Server(22472, "Vitória", "ES", "Claro Fibra - VTA", "velocimetro-vta.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -20.3189d, -40.3378d));
        list.add(new Server(22251, "Campo Grande", "MS", "Claro Fibra - CPE", "velocimetro-cpe.virtua.com.br", 8080, -20.4622d, -54.6111d));
        list.add(new Server(21577, "Ribeirão Preto", "SP", "Claro Fibra - RIB", "velocimetro-rib.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -21.1783d, -47.8067d));
        list.add(new Server(69009, "Americana", "SP", "Claro Fibra - AMR", "velocimetro-amr.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -22.7386d, -47.3311d));
        list.add(new Server(22359, "Niterói", "RJ", "Claro Fibra - NRI", "velocimetro-nri.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -22.8859d, -43.1152d));
        list.add(new Server(17484, "Campinas", "SP", "Claro Fibra - CPS", "velocimetro-cps.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -22.9009d, -47.0573d));
        list.add(new Server(14612, "Rio de Janeiro", "RJ", "Claro Fibra - RJO", "velocimetro-rjo.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -22.9068d, -43.1729d));
        list.add(new Server(21837, "São José dos Campos", "SP", "Claro Fibra - SJC", "velocimetro-sjc.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.1864d, -45.8786d));
        list.add(new Server(22392, "Londrina", "PR", "Claro Fibra - LDA", "velocimetro-lda.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.31d, -51.1628d));
        list.add(new Server(22249, "Guarulhos", "SP", "Claro Fibra - GRS", "velocimetro-grs.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.4543d, -46.5337d));
        list.add(new Server(22269, "Sorocaba", "SP", "Claro Fibra - SOC", "velocimetro-soc.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.4557d, -47.4883d));
        list.add(new Server(21935, "Osasco", "SP", "Claro Fibra - OCO", "velocimetro-oco.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.5286d, -46.7767d));
        list.add(new Server(16322, "São Paulo", "SP", "Claro Fibra - SPO", "velocimetro-spo.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.5475d, -46.6333d));
        list.add(new Server(22080, "Santo André", "SP", "Claro Fibra - SNE", "velocimetro-sne.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.6742d, -46.5436d));
        list.add(new Server(21852, "Santos", "SP", "Claro Fibra - STS", "velocimetro-sts.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -23.9561d, -46.3264d));
        list.add(new Server(21939, "Curitiba", "PR", "Claro Fibra - CTB", "velocimetro-ctb.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -25.4167d, -49.25d));
        list.add(new Server(16338, "Florianópolis", "SC", "Claro Fibra - FLN", "velocimetro-fln.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -27.5929d, -48.5524d));
        // Também em Florianópolis: móvel da Claro e o PoP-SC/RNP.
        list.add(new Server(21732, "Florianópolis", "SC", "Claro Móvel - FLN2", "spd13.claro.com.br", 8080, -27.5929d, -48.5524d));
        list.add(new Server(1201, "Florianópolis", "SC", "PoP-SC/RNP", "speedtest.pop-sc.rnp.br.prod.hosts.ooklaserver.net", 8080, -27.5929d, -48.5524d));
        list.add(new Server(14143, "Porto Alegre", "RS", "Claro Fibra - POA", "velocimetro-poa.virtua.com.br.prod.hosts.ooklaserver.net", 8080, -30.0331d, -51.23d));
        SERVERS = Collections.unmodifiableList(list);
    }

    private SpeedtestClaroTable() { }

    public static List<Server> all() {
        return SERVERS;
    }

    /** Procura por cidade (com ou sem acento, nome completo ou comeco do nome). */
    public static Server byCity(String name) {
        if (name == null) return null;
        String target = fold(name);
        if (target.isEmpty()) return null;
        for (Server s : SERVERS) {
            if (fold(s.city).equals(target)) return s;
        }
        for (Server s : SERVERS) {
            if (fold(s.city).startsWith(target)) return s;
        }
        for (Server s : SERVERS) {
            if (fold(s.sponsor).contains(target)) return s;
        }
        return null;
    }

    public static Server byId(int id) {
        for (Server s : SERVERS) {
            if (s.id == id) return s;
        }
        return null;
    }

    /** Servidor Claro mais proximo de uma coordenada (ex.: ultima localizacao conhecida). */
    public static Server nearest(double lat, double lon) {
        Server best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Server s : SERVERS) {
            double d = distanciaKm(lat, lon, s.lat, s.lon);
            if (d < bestDistance) {
                bestDistance = d;
                best = s;
            }
        }
        return best;
    }

    /** Distancia em km (Haversine). */
    public static double distanciaKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** Minusculas e sem acentos, para comparar "Florianopolis" com "Florianópolis". */
    static String fold(String s) {
        String d = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(d.length());
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString().trim();
    }
}
