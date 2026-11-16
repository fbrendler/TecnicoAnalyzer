package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** Regras do band steering (sem rede). */
public class BandSteeringTest {

    private static BandSteering.Reading r(int band, int level) {
        int frequency = band == 1 ? 2412 : band == 2 ? 5180 : 6115;
        return new BandSteering.Reading(band, frequency, level, "8C:5A:BF:59:01:B3", 3);
    }

    private static List<BandSteering.Reading> list(BandSteering.Reading... items) {
        List<BandSteering.Reading> out = new ArrayList<BandSteering.Reading>();
        for (BandSteering.Reading item : items) out.add(item);
        return out;
    }

    @Test public void conectadoNo5FracoCom24MelhorAvisaQueNaoMove() {
        BandSteering.Comparison cmp = BandSteering.compare(
                list(r(1, -46), r(2, -70)), r(2, -70));
        assertEquals(BandSteering.Severity.WARN, cmp.severity);
        assertTrue(cmp.verdict.contains("não está te movendo"));
    }

    @Test public void bandasProximasSaoEquilibradas() {
        BandSteering.Comparison cmp = BandSteering.compare(
                list(r(1, -28), r(2, -35)), r(2, -35));
        assertEquals(BandSteering.Severity.GOOD, cmp.severity);
        assertTrue(cmp.verdict.contains("equilibradas"));
    }

    @Test public void conectadoNo5Com5MelhorConfirmaBandaCerta() {
        BandSteering.Comparison cmp = BandSteering.compare(
                list(r(1, -57), r(2, -39)), r(2, -39));
        assertEquals(BandSteering.Severity.GOOD, cmp.severity);
        assertTrue(cmp.verdict.contains("melhor que o 2,4"));
    }

    @Test public void conectadoNo24Com5MelhorInforma() {
        BandSteering.Comparison cmp = BandSteering.compare(
                list(r(1, -70), r(2, -40)), r(1, -70));
        assertEquals(BandSteering.Severity.INFO, cmp.severity);
        assertTrue(cmp.verdict.contains("5 GHz está"));
    }

    @Test public void soUmaBandaNaoCompara() {
        BandSteering.Comparison cmp = BandSteering.compare(list(r(2, -50)), r(2, -50));
        assertEquals(BandSteering.Severity.INFO, cmp.severity);
        assertTrue(cmp.verdict.contains("Só uma banda"));
    }

    @Test public void resumoCompacto() {
        BandSteering.Comparison cmp = BandSteering.compare(
                list(r(1, -28), r(2, -35)), r(2, -35));
        assertEquals("2,4 -28 dBm · 5 -35 dBm · 5 GHz", cmp.summary);
    }

    @Test public void rotulos() {
        assertEquals("160 MHz", BandSteering.widthLabel(3));
        assertEquals("…:01:B3", BandSteering.shortBssid("8C:5A:BF:59:01:B3"));
        assertEquals("1:05", BandSteering.clock(65));
        assertEquals(1, BandSteering.bandOf(2412));
        assertEquals(2, BandSteering.bandOf(5180));
        assertEquals(3, BandSteering.bandOf(6115));
        assertEquals(0, BandSteering.bandOf(0));
    }
}
