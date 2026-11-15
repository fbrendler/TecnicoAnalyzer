package br.com.brendler.tecnicoanalyzer;

import org.junit.Test;
import static org.junit.Assert.*;

public class PingSessionTest {
    @Test public void continuousDoesNotSetPacketCountOrAndroidTtl() {
        var args=PingSession.command("1.1.1.1");
        assertFalse(args.contains("-c"));
        assertFalse(args.contains("-t"));
        assertEquals("1.1.1.1",args.get(args.size()-1));
    }
    @Test public void contaPerdaComNoAnswer() {
        var stats=new PingSession.Stats();
        stats.accept("PING 1.1.1.1 (1.1.1.1) 56(84) bytes of data.");
        stats.accept("64 bytes from 1.1.1.1: icmp_seq=1 ttl=57 time=10.0 ms");
        stats.accept("no answer yet for icmp_seq=2");
        stats.accept("64 bytes from 1.1.1.1: icmp_seq=3 ttl=57 time=20.0 ms");
        stats.accept("64 bytes from 1.1.1.1: icmp_seq=4 ttl=57 time=30.0 ms");
        assertEquals("Enviados 4 · Recebidos 3 · Perda 25% · Mín 10.0 / Méd 20.0 / Máx 30.0 ms",stats.summary());
        assertEquals("Nenhum pacote enviado.",new PingSession.Stats().summary());
        assertTrue(PingSession.command("1.1.1.1").contains("-O"));
    }
    @Test public void ipv6UsesCorrectBinary() { assertEquals("/system/bin/ping6",PingSession.command("::1").get(0)); }
    @Test(expected=IllegalArgumentException.class) public void rejectsOptionAsHost() { PingSession.command("-f"); }
    @Test public void retainsRecentLinesOnly() {
        var output=new PingSession.Output(2);
        output.append("primeira");output.append("segunda");
        assertEquals("segunda\nterceira",output.append("terceira"));
    }
    @Test public void stopBeforeStartDoesNotLaunch() throws Exception {
        var session=new PingSession();session.stop();
        session.run("invalid",line->fail("Não deveria iniciar"));
    }
}
