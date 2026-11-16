package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Testes da tabela cidade -> servidor Claro (sem rede). */
public class SpeedtestClaroTableTest {

    @Test public void temAsTrintaCidadesDoDocumento() {
        assertEquals(32, SpeedtestClaroTable.all().size());
    }

    @Test public void encontraCidadeComEAcento() {
        SpeedtestClaroTable.Server s = SpeedtestClaroTable.byCity("Florianópolis");
        assertNotNull(s);
        assertEquals(16338, s.id);
        assertEquals("velocimetro-fln.virtua.com.br.prod.hosts.ooklaserver.net", s.host);

        SpeedtestClaroTable.Server sp = SpeedtestClaroTable.byCity("São Paulo");
        assertNotNull(sp);
        assertEquals(16322, sp.id);
    }

    @Test public void encontraCidadeSemAcentoEMinuscula() {
        SpeedtestClaroTable.Server s = SpeedtestClaroTable.byCity("sao paulo");
        assertNotNull(s);
        assertEquals(16322, s.id);

        assertEquals(21939, SpeedtestClaroTable.byCity("curitiba").id);
        assertEquals(14143, SpeedtestClaroTable.byCity("PORTO ALEGRE").id);
    }

    @Test public void aceitaComecoDoNome() {
        assertEquals(22406, SpeedtestClaroTable.byCity("belo").id);
    }

    @Test public void florianopolisTemTresServidores() {
        assertEquals(16338, SpeedtestClaroTable.byCity("Florianópolis").id);
        assertEquals("Claro Móvel - FLN2", SpeedtestClaroTable.byId(21732).sponsor);
        assertEquals("spd13.claro.com.br", SpeedtestClaroTable.byId(21732).host);
        assertEquals("PoP-SC/RNP", SpeedtestClaroTable.byId(1201).sponsor);
        assertEquals("speedtest.pop-sc.rnp.br.prod.hosts.ooklaserver.net", SpeedtestClaroTable.byId(1201).host);
    }

    @Test public void cidadeDesconhecidaDevolveNulo() {
        assertNull(SpeedtestClaroTable.byCity("Xanadu"));
        assertNull(SpeedtestClaroTable.byCity(""));
        assertNull(SpeedtestClaroTable.byCity(null));
    }

    @Test public void buscaPorId() {
        SpeedtestClaroTable.Server s = SpeedtestClaroTable.byId(69009);
        assertNotNull(s);
        assertEquals("Americana", s.city);
        assertNull(SpeedtestClaroTable.byId(1));
    }

    @Test public void servidorMaisProximoUsaCoordenada() {
        // centro de Florianópolis
        assertEquals(16338, SpeedtestClaroTable.nearest(-27.59, -48.55).id);
        // centro de Curitiba
        assertEquals(21939, SpeedtestClaroTable.nearest(-25.43, -49.27).id);
        // Manaus
        assertEquals(22139, SpeedtestClaroTable.nearest(-3.10, -60.02).id);
    }

    @Test public void distanciaBateComCidadesConhecidas() {
        double d = SpeedtestClaroTable.distanciaKm(-27.59, -48.55, -25.43, -49.27);
        assertTrue("distância FLN-CTB ~ 250 km, veio " + d, d > 200 && d < 300);
    }

    @Test public void todosOsServidoresTemHostEPorta() {
        for (SpeedtestClaroTable.Server s : SpeedtestClaroTable.all()) {
            assertNotNull(s.sponsor);
            assertNotNull(s.host);
            assertTrue(s.host.contains("."));
            assertEquals(8080, s.port);
            assertTrue(s.baseUrl().startsWith("http://"));
        }
    }
}
