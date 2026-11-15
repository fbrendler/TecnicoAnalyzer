package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class NetUtilsTest {

    @Test public void channel_24GHz() {
        assertEquals(1, NetUtils.channel(2412));
        assertEquals(6, NetUtils.channel(2437));
        assertEquals(13, NetUtils.channel(2472));
        assertEquals(14, NetUtils.channel(2484));
    }

    @Test public void channel_5GHz() {
        assertEquals(36, NetUtils.channel(5180));
        assertEquals(149, NetUtils.channel(5745));
        assertEquals(165, NetUtils.channel(5825));
    }

    @Test public void channel_6GHz() {
        assertEquals(1, NetUtils.channel(5955));
        assertEquals(2, NetUtils.channel(5935));
        assertEquals(33, NetUtils.channel(6115));
        assertEquals(233, NetUtils.channel(7115));
    }

    @Test public void channel_unknown() {
        assertEquals(-1, NetUtils.channel(0));
        assertEquals(-1, NetUtils.channel(4000));
    }

    @Test public void width_mapsScanResultConstants() {
        assertEquals("20", NetUtils.width(0));
        assertEquals("160", NetUtils.width(3));
        assertEquals("80+80", NetUtils.width(4));
        assertEquals("320", NetUtils.width(5));
        assertEquals("?", NetUtils.width(-1));
    }

    @Test public void validHost_accepts() {
        assertTrue(NetUtils.isValidHost("1.1.1.1"));
        assertTrue(NetUtils.isValidHost("example.com"));
        assertTrue(NetUtils.isValidHost("::1"));
        assertTrue(NetUtils.isValidHost("2606:4700:4700::1111"));
        assertTrue(NetUtils.isValidHost("fe80::1%wlan0"));
    }

    @Test public void validHost_rejects() {
        assertFalse(NetUtils.isValidHost(""));
        assertFalse(NetUtils.isValidHost(null));
        assertFalse(NetUtils.isValidHost("-c"));
        assertFalse(NetUtils.isValidHost("http://example.com"));
        assertFalse(NetUtils.isValidHost("a..b"));
        assertFalse(NetUtils.isValidHost("a b"));
        assertFalse(NetUtils.isValidHost("host;reboot"));
    }

    @Test public void ipv6Literal() {
        assertTrue(NetUtils.isIpv6Literal("::1"));
        assertFalse(NetUtils.isIpv6Literal("1.1.1.1"));
        assertFalse(NetUtils.isIpv6Literal("example.com"));
    }

    @Test public void parsePorts_ignoresEmptyItemsAndDuplicates() {
        assertEquals(Arrays.asList(22, 80, 443), NetUtils.parsePorts(" 22, 80,,443,80, "));
    }

    @Test public void parsePorts_expandsRanges() {
        assertEquals(Arrays.asList(8000, 8001, 8002, 8003), NetUtils.parsePorts("8000-8003"));
        assertEquals(Arrays.asList(22, 8080, 8081), NetUtils.parsePorts("22, 8080 - 8081"));
    }

    @Test public void parsePorts_limit() {
        List<Integer> ports = NetUtils.parsePorts("1-64");
        assertEquals(64, ports.size());
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts("1-65"));
    }

    @Test public void parsePorts_invalid() {
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts(""));
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts(",,"));
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts("0"));
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts("65536"));
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts("abc"));
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts("-5"));
        assertThrows(IllegalArgumentException.class, () -> NetUtils.parsePorts("10-5"));
    }

    @Test public void segurancaResumida() {
        assertEquals("WPA2 (AES)", NetUtils.securityLabel("[WPA2-PSK-CCMP-128][RSN-PSK-CCMP-128][ESS][WPS]"));
        assertEquals("WPA2/WPA3 (AES)", NetUtils.securityLabel("[RSN-PSK+SAE-CCMP][ESS][MFPC]"));
        assertEquals("WPA3 (AES)", NetUtils.securityLabel("[RSN-SAE-CCMP][ESS][MFPR]"));
        assertEquals("WPA2-Enterprise (AES)", NetUtils.securityLabel("[RSN-EAP/SHA1-CCMP][ESS]"));
        assertEquals("WPA (TKIP)", NetUtils.securityLabel("[WPA-PSK-TKIP][ESS]"));
        assertEquals("WEP", NetUtils.securityLabel("[WEP][ESS]"));
        assertEquals("Aberta", NetUtils.securityLabel("[ESS]"));
    }
}
