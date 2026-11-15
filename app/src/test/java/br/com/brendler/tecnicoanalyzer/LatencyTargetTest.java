package br.com.brendler.tecnicoanalyzer;

import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.*;

public class LatencyTargetTest {
    @Test public void selectsRequestedFamilyRegardlessOfDnsOrder() throws Exception {
        InetAddress v4=InetAddress.getByName("192.0.2.1"),v6=InetAddress.getByName("2001:db8::1");
        assertEquals(v4,LatencyTarget.select(new InetAddress[]{v6,v4},false));
        assertEquals(v6,LatencyTarget.select(new InetAddress[]{v4,v6},true));
    }
    @Test public void neverFallsBackToDifferentFamily() throws Exception {
        assertNull(LatencyTarget.select(new InetAddress[]{InetAddress.getByName("192.0.2.1")},true));
        assertNull(LatencyTarget.select(new InetAddress[]{InetAddress.getByName("2001:db8::1")},false));
        assertNull(LatencyTarget.select(new InetAddress[0],true));
    }
    @Test public void scopesLinkLocalGatewayToInterface() throws Exception {
        assertTrue(LatencyTarget.format(InetAddress.getByName("fe80::1"),"wlan0").endsWith("%wlan0"));
        assertFalse(LatencyTarget.format(InetAddress.getByName("2001:db8::1"),"wlan0").contains("%"));
        assertEquals("192.0.2.1",LatencyTarget.format(InetAddress.getByName("192.0.2.1"),"wlan0"));
    }
    @Test public void usesIpv6BinaryAndTheExactDisplayedIp() {
        var command=LatencyTarget.command("fe80::1%wlan0",true);
        assertEquals("/system/bin/ping6",command.get(0));
        assertEquals("fe80::1%wlan0",command.get(command.size()-1));
        assertEquals("1",command.get(command.indexOf("-c")+1));
    }
}
