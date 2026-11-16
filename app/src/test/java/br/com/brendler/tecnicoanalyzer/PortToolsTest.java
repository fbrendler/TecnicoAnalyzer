package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Testes das ferramentas de porta (sem rede). */
public class PortToolsTest {

    @Test public void escopoDeIp() {
        assertEquals("interno", NetUtils.scope("192.168.0.1"));
        assertEquals("interno", NetUtils.scope("10.1.2.3"));
        assertEquals("interno", NetUtils.scope("172.16.5.4"));
        assertEquals("interno", NetUtils.scope("172.31.255.1"));
        assertEquals("externo", NetUtils.scope("172.32.0.1"));
        assertEquals("interno", NetUtils.scope("100.64.10.20"));
        assertEquals("interno", NetUtils.scope("127.0.0.1"));
        assertEquals("interno", NetUtils.scope("169.254.1.1"));
        assertEquals("externo", NetUtils.scope("8.8.8.8"));
        assertEquals("externo", NetUtils.scope("2804:14d:ba5d::1"));
        assertEquals("interno", NetUtils.scope("fe80::1%wlan0"));
        assertEquals("interno", NetUtils.scope("fd00::1"));
        assertEquals("interno", NetUtils.scope("::1"));
        assertNull(NetUtils.scope("nao-e-ip"));
        assertNull(NetUtils.scope(null));
    }

    @Test public void nomesDeServico() {
        assertEquals("SSH", NetUtils.serviceName(22));
        assertEquals("HTTPS", NetUtils.serviceName(443));
        assertEquals("DNS", NetUtils.serviceName(53));
        assertEquals("SSDP", NetUtils.serviceName(1900));
        assertEquals("—", NetUtils.serviceName(12345));
    }

    @Test public void sondasUdpTemTamanhoEsperado() {
        assertEquals(29, PortScan.udpProbe(53).length);
        assertEquals(29, PortScan.udpProbe(5353).length);
        assertEquals(48, PortScan.udpProbe(123).length);
        assertEquals(0x1b, PortScan.udpProbe(123)[0] & 0xff);
        String ssdp = new String(PortScan.udpProbe(1900), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(ssdp.startsWith("M-SEARCH"));
        assertEquals(24, PortScan.udpProbe(9999).length);
    }

    @Test public void taxaEDuracao() {
        assertEquals(8.0, TrafficGen.mbps(1_000_000, 1000), 0.001);
        assertEquals(0, TrafficGen.mbps(1_000_000, 0), 0.001);
        assertEquals("1.0 MB", TrafficGen.human(1024L * 1024L));
        assertEquals("512 B", TrafficGen.human(512));
        assertEquals("1.0 KB", TrafficGen.human(1024));
    }
}
