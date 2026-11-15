package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class DeviceIdentificationTest {

    // ---------- MAC ----------

    @Test public void normalizeMac_formats() {
        assertEquals("AA:BB:CC:DD:EE:FF", NetUtils.normalizeMac("aa:bb:cc:dd:ee:ff"));
        assertEquals("AA:BB:CC:DD:EE:FF", NetUtils.normalizeMac("AA-BB-CC-DD-EE-FF"));
        assertEquals("00:11:22:33:44:55", NetUtils.normalizeMac("001122334455"));
        assertNull(NetUtils.normalizeMac("00:00:00:00:00:00"));
        assertNull(NetUtils.normalizeMac("ff:ff:ff:ff:ff:ff"));
        assertNull(NetUtils.normalizeMac("not a mac"));
        assertNull(NetUtils.normalizeMac(null));
    }

    @Test public void findMac_requiresSeparators() {
        assertEquals("00:11:22:33:44:55", NetUtils.findMac("SN-00:11:22:33:44:55"));
        assertNull(NetUtils.findMac("001122334455")); // serial sem separador não é tratado como MAC
        assertNull(NetUtils.findMac("00:11-22:33:44:55")); // separadores misturados
    }

    @Test public void randomMac_locallyAdministeredBit() {
        assertTrue(NetUtils.isRandomMac("DA:A1:19:00:00:01"));
        assertTrue(NetUtils.isRandomMac("02:00:00:00:00:01"));
        assertFalse(NetUtils.isRandomMac("00:1A:2B:3C:4D:5E"));
        assertFalse(NetUtils.isRandomMac(null));
    }

    @Test public void ipv4ToLong_sortsNumerically() {
        assertTrue(NetUtils.ipv4ToLong("192.168.1.9") < NetUtils.ipv4ToLong("192.168.1.10"));
        assertEquals(Long.MAX_VALUE, NetUtils.ipv4ToLong("x"));
    }

    // ---------- NetBIOS ----------

    @Test public void nbstatQuery_layout() {
        byte[] q = NetUtils.nbstatQuery(0x1234);
        assertEquals(50, q.length);
        assertEquals(0x12, q[0]); assertEquals(0x34, q[1]);
        assertEquals(1, q[5]);
        assertEquals(0x20, q[12]);
        assertEquals('C', q[13]); assertEquals('K', q[14]); assertEquals('A', q[44]);
        assertEquals(0, q[45]);
        assertEquals(0x21, q[47]); assertEquals(0x01, q[49]);
    }

    @Test public void parseNbstat_readsNameAndMac() throws Exception {
        byte[] response = nbstatResponse(new String[]{"WORKGROUP", "NOTEBOOK-TEC"}, new int[]{0x00, 0x00},
                new int[]{0x8400, 0x0400}, new byte[]{0x00, 0x1A, 0x2B, 0x3C, 0x4D, 0x5E});
        String[] r = NetUtils.parseNbstat(response, response.length);
        assertArrayEquals(new String[]{"NOTEBOOK-TEC", "00:1A:2B:3C:4D:5E"}, r);
    }

    @Test public void parseNbstat_sambaZeroMac() throws Exception {
        byte[] response = nbstatResponse(new String[]{"NAS"}, new int[]{0x00}, new int[]{0x0400}, new byte[6]);
        assertArrayEquals(new String[]{"NAS", null}, NetUtils.parseNbstat(response, response.length));
    }

    @Test public void parseNbstat_truncated() {
        assertNull(NetUtils.parseNbstat(new byte[10], 10));
        byte[] q = NetUtils.nbstatQuery(1);
        assertNull(NetUtils.parseNbstat(q, q.length));
    }

    /** Monta uma resposta NBSTAT como a de um host Windows (nome não comprimido). */
    private static byte[] nbstatResponse(String[] names, int[] suffixes, int[] flags, byte[] mac) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(new byte[]{0x43, 0x54, (byte) 0x84, 0x00, 0, 0, 0, 1, 0, 0, 0, 0});
        byte[] q = NetUtils.nbstatQuery(0);
        o.write(q, 12, 34);                       // nome
        o.write(new byte[]{0, 0x21, 0, 1, 0, 0, 0, 0}); // tipo, classe, TTL
        int rdLength = 1 + names.length * 18 + 6;
        o.write(rdLength >> 8); o.write(rdLength);
        o.write(names.length);
        for (int i = 0; i < names.length; i++) {
            byte[] padded = new byte[15];
            java.util.Arrays.fill(padded, (byte) ' ');
            byte[] n = names[i].getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(n, 0, padded, 0, n.length);
            o.write(padded); o.write(suffixes[i]); o.write(flags[i] >> 8); o.write(flags[i]);
        }
        o.write(mac);
        o.write(new byte[40]); // estatísticas
        return o.toByteArray();
    }

    // ---------- SSDP / UPnP ----------

    @Test public void httpHeader_caseInsensitive() {
        String r = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLocation: http://192.168.1.1:5000/rootDesc.xml\r\nST: upnp:rootdevice\r\n\r\n";
        assertEquals("http://192.168.1.1:5000/rootDesc.xml", NetUtils.httpHeader(r, "LOCATION"));
        assertNull(NetUtils.httpHeader(r, "SERVER"));
    }

    @Test public void upnpIdentity_rootDevice() {
        String xml = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>"
                + "<friendlyName>Sala TV</friendlyName><manufacturer>Samsung Electronics</manufacturer>"
                + "<modelName>QN55Q60T</modelName><modelNumber>AllShare1.0</modelNumber>"
                + "<serialNumber>20:6E:9C:11:22:33</serialNumber>"
                + "<deviceList><device><friendlyName>Inner</friendlyName></device></deviceList></device></root>";
        assertArrayEquals(new String[]{"20:6E:9C:11:22:33", "Samsung Electronics", "QN55Q60T AllShare1.0", "Sala TV"},
                NetUtils.upnpIdentity(xml));
    }

    @Test public void upnpIdentity_macTagAndEntities() {
        String xml = "<root><device><friendlyName>AT&amp;T Router</friendlyName><manufacturer>ZTE</manufacturer>"
                + "<modelName>F670L</modelName><modelNumber>F670L</modelNumber><dlna:macAddress>a4:5e:60:01:02:03</dlna:macAddress>"
                + "</device></root>";
        assertArrayEquals(new String[]{"A4:5E:60:01:02:03", "ZTE", "F670L", "AT&T Router"}, NetUtils.upnpIdentity(xml));
    }

    // ---------- Bonjour ----------

    @Test public void bonjourIdentity_airplay() {
        Map<String, String> txt = new HashMap<>();
        txt.put("deviceid", "58:55:CA:12:34:56");
        txt.put("model", "AppleTV6,2");
        assertArrayEquals(new String[]{"58:55:CA:12:34:56", null, "AppleTV6,2", null}, NetUtils.bonjourIdentity(txt));
    }

    @Test public void bonjourIdentity_castAndPrinter() {
        Map<String, String> cast = new HashMap<>();
        cast.put("md", "Chromecast"); cast.put("fn", "TV do Quarto"); cast.put("id", "abc123");
        assertArrayEquals(new String[]{null, null, "Chromecast", "TV do Quarto"}, NetUtils.bonjourIdentity(cast));

        Map<String, String> printer = new HashMap<>();
        printer.put("usb_MFG", "HP"); printer.put("ty", "HP LaserJet Pro M404"); printer.put("product", "(HP LaserJet)");
        assertArrayEquals(new String[]{null, "HP", "HP LaserJet Pro M404", null}, NetUtils.bonjourIdentity(printer));
    }

    // ---------- DeviceInfo ----------

    @Test public void deviceInfo_firstValueWinsAndSourcesTracked() {
        DeviceInfo info = new DeviceInfo();
        info.add("NetBIOS", "00:1a:2b:3c:4d:5e", "NOTEBOOK", null, null);
        info.add("UPnP", "11:22:33:44:55:66", "Outro nome", "Dell", "Latitude 7070");
        info.add("Bonjour", null, null, null, null);
        assertEquals("00:1A:2B:3C:4D:5E", info.mac());
        assertEquals("NOTEBOOK", info.name());
        assertEquals("Dell Latitude 7070", info.product());
        assertEquals("NetBIOS, UPnP", info.sources());
        assertFalse(info.isEmpty());
    }

    @Test public void genericNames_areIgnored() {
        assertTrue(NetUtils.isGenericName("UPNP IGD"));
        assertTrue(NetUtils.isGenericName("InternetGatewayDevice"));
        assertTrue(NetUtils.isGenericName("WFADevice"));
        assertFalse(NetUtils.isGenericName("TV Quarto principal"));
        assertFalse(NetUtils.isGenericName("Roteador da Sala"));

        DeviceInfo router = new DeviceInfo();
        router.add("UPnP", null, "UPNP IGD", "ZTE", "F6645P V1.0");
        assertNull(router.name());
        assertEquals("ZTE F6645P V1.0", router.product());
    }

    @Test public void deviceInfo_productDoesNotRepeatManufacturer() {
        DeviceInfo info = new DeviceInfo();
        info.add("UPnP", null, null, "HP", "HP LaserJet Pro");
        assertEquals("HP LaserJet Pro", info.product());
        assertTrue(new DeviceInfo().isEmpty());
    }
}
