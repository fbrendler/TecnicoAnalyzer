package br.com.brendler.tecnicoanalyzer;

import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Identifica equipamentos da LAN pelo que eles mesmos anunciam, já que o Android 10+ bloqueia
 * a tabela ARP para apps: NetBIOS (MAC real e nome), UPnP/SSDP (fabricante, modelo, às vezes MAC)
 * e Bonjour TXT (MAC no AirPlay, modelo em Cast/impressoras). Bloqueante: chamar fora da UI.
 */
final class DeviceIdentifier {
    private static final String[] BONJOUR_TYPES = {
        "_airplay._tcp.", "_raop._tcp.", "_googlecast._tcp.", "_ipp._tcp.", "_printer._tcp.",
        "_pdl-datastream._tcp.", "_smb._tcp.", "_device-info._tcp.", "_http._tcp."
    };
    private final Network network;
    private final NsdManager nsd;
    private final ExecutorService pool;

    DeviceIdentifier(Network network, NsdManager nsd, ExecutorService pool) {
        this.network = network; this.nsd = nsd; this.pool = pool;
    }

    /**
     * @param addresses IPv4 já encontrados pela varredura (consultados por NetBIOS).
     * @return mapa IP → identificação. Pode incluir IPs novos que só responderam a UPnP/Bonjour.
     */
    Map<String, DeviceInfo> identify(Collection<String> addresses) throws InterruptedException {
        Map<String, DeviceInfo> out = new ConcurrentHashMap<>();
        List<Future<?>> tasks = new ArrayList<>();
        tasks.add(pool.submit(() -> netbios(addresses, out)));
        tasks.add(pool.submit(() -> ssdp(out)));
        tasks.add(pool.submit(() -> bonjour(out)));
        for (Future<?> task : tasks) {
            try { task.get(15, TimeUnit.SECONDS); }
            catch (InterruptedException e) { for (Future<?> t : tasks) t.cancel(true); throw e; }
            catch (Exception e) { task.cancel(true); }
        }
        out.values().removeIf(DeviceInfo::isEmpty);
        return out;
    }

    private static DeviceInfo info(Map<String, DeviceInfo> out, String ip) {
        return out.computeIfAbsent(ip, k -> new DeviceInfo());
    }

    // ---------- NetBIOS: uma consulta UDP 137 para cada IP, respostas lidas no mesmo socket ----------

    private void netbios(Collection<String> addresses, Map<String, DeviceInfo> out) {
        try (DatagramSocket socket = new DatagramSocket()) {
            network.bindSocket(socket);
            socket.setSoTimeout(250);
            byte[] query = NetUtils.nbstatQuery(0x4354);
            Set<String> pending = new HashSet<>(addresses);
            for (int round = 0; round < 2 && !pending.isEmpty(); round++) {
                for (String ip : pending) {
                    try { socket.send(new DatagramPacket(query, query.length, InetAddress.getByName(ip), 137)); }
                    catch (IOException ignored) { }
                }
                long end = System.currentTimeMillis() + 900;
                byte[] buffer = new byte[1500];
                while (System.currentTimeMillis() < end && !Thread.currentThread().isInterrupted()) {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    try { socket.receive(packet); } catch (SocketTimeoutException e) { continue; }
                    String ip = packet.getAddress().getHostAddress();
                    if (!pending.remove(ip)) continue;
                    String[] r = NetUtils.parseNbstat(packet.getData(), packet.getLength());
                    if (r != null) info(out, ip).add("NetBIOS", r[1], r[0], null, null);
                }
            }
        } catch (IOException ignored) { }
    }

    // ---------- SSDP: M-SEARCH multicast, depois lê o XML de descrição de cada equipamento ----------

    private void ssdp(Map<String, DeviceInfo> out) {
        Map<String, String> locations = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            network.bindSocket(socket);
            socket.setSoTimeout(250);
            byte[] search = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n"
                    + "MX: 2\r\nST: upnp:rootdevice\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            for (int i = 0; i < 2; i++) socket.send(new DatagramPacket(search, search.length, group, 1900));
            long end = System.currentTimeMillis() + 3000;
            byte[] buffer = new byte[2048];
            while (System.currentTimeMillis() < end && !Thread.currentThread().isInterrupted()) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try { socket.receive(packet); } catch (SocketTimeoutException e) { continue; }
                if (!(packet.getAddress() instanceof Inet4Address)) continue;
                String response = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                String location = NetUtils.httpHeader(response, "LOCATION");
                if (location != null) locations.putIfAbsent(packet.getAddress().getHostAddress(), location);
            }
        } catch (IOException ignored) { return; }
        for (Map.Entry<String, String> e : locations.entrySet()) {
            if (Thread.currentThread().isInterrupted()) return;
            String xml = fetchDescription(e.getKey(), e.getValue());
            if (xml == null) continue;
            String[] id = NetUtils.upnpIdentity(xml);
            info(out, e.getKey()).add("UPnP", id[0], id[3], id[1], id[2]);
        }
    }

    /**
     * GET HTTP/1.0 por socket TCP da rede ativa. Socket direto (e não HttpURLConnection) porque o app
     * mantém tráfego HTTP em claro desativado para a internet; aqui só é aceito o próprio IP que respondeu.
     */
    private String fetchDescription(String ip, String location) {
        try {
            URL url = new URL(location);
            if (!"http".equalsIgnoreCase(url.getProtocol()) || !ip.equals(url.getHost())) return null;
            String path = url.getFile().isEmpty() ? "/" : url.getFile();
            if (path.matches(".*[\\s\\r\\n].*")) return null;
            int port = url.getPort() == -1 ? 80 : url.getPort();
            try (Socket socket = network.getSocketFactory().createSocket()) {
                socket.connect(new InetSocketAddress(ip, port), 1200);
                socket.setSoTimeout(1500);
                OutputStream request = socket.getOutputStream();
                request.write(("GET " + path + " HTTP/1.0\r\nHost: " + ip + ":" + port
                        + "\r\nUser-Agent: TecnicoAnalyzer\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                request.flush();
                try (InputStream in = socket.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                    byte[] b = new byte[4096]; int n;
                    while ((n = in.read(b)) != -1 && body.size() < 65536) body.write(b, 0, n);
                    return body.toString(StandardCharsets.UTF_8.name());
                }
            }
        } catch (Exception e) { return null; }
    }

    // ---------- Bonjour: descoberta paralela dos tipos comuns e resolução em série dos serviços ----------

    @SuppressWarnings("deprecation")
    private void bonjour(Map<String, DeviceInfo> out) {
        if (nsd == null) return;
        BlockingQueue<NsdServiceInfo> found = new LinkedBlockingQueue<>();
        List<NsdManager.DiscoveryListener> listeners = new ArrayList<>();
        for (String type : BONJOUR_TYPES) {
            NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
                @Override public void onServiceFound(NsdServiceInfo service) { found.add(service); }
                @Override public void onDiscoveryStarted(String t) { }
                @Override public void onDiscoveryStopped(String t) { }
                @Override public void onServiceLost(NsdServiceInfo service) { }
                @Override public void onStartDiscoveryFailed(String t, int code) { }
                @Override public void onStopDiscoveryFailed(String t, int code) { }
            };
            try { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener); listeners.add(listener); }
            catch (RuntimeException ignored) { }
        }
        Set<String> seen = new HashSet<>();
        long end = System.currentTimeMillis() + 6000;
        try {
            while (System.currentTimeMillis() < end) {
                NsdServiceInfo service = found.poll(Math.max(1, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (service == null) break;
                if (!seen.add(service.getServiceType() + "|" + service.getServiceName())) continue;
                NsdServiceInfo resolved = resolve(service);
                if (resolved == null || !(resolved.getHost() instanceof Inet4Address)) continue;
                Map<String, String> txt = new HashMap<>();
                Map<String, byte[]> attributes = resolved.getAttributes();
                if (attributes != null) for (Map.Entry<String, byte[]> a : attributes.entrySet())
                    txt.put(a.getKey(), a.getValue() == null ? null : new String(a.getValue(), StandardCharsets.UTF_8));
                String[] id = NetUtils.bonjourIdentity(txt);
                String name = id[3] != null ? id[3] : resolved.getServiceName();
                info(out, resolved.getHost().getHostAddress()).add("Bonjour", id[0], name, id[1], id[2]);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            for (NsdManager.DiscoveryListener l : listeners) {
                try { nsd.stopServiceDiscovery(l); } catch (RuntimeException ignored) { }
            }
        }
    }

    /** Antes do Android 14 o NsdManager aceita uma resolução por vez; por isso a espera em série. */
    @SuppressWarnings("deprecation")
    private NsdServiceInfo resolve(NsdServiceInfo service) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        NsdServiceInfo[] result = new NsdServiceInfo[1];
        try {
            nsd.resolveService(service, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int code) { done.countDown(); }
                @Override public void onServiceResolved(NsdServiceInfo info) { result[0] = info; done.countDown(); }
            });
        } catch (RuntimeException e) { return null; }
        done.await(1500, TimeUnit.MILLISECONDS);
        return result[0];
    }
}
