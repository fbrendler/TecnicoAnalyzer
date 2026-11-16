package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** Parada antecipada do medidor: só encerra com a média estável depois do tempo mínimo. */
public class SpeedtestClaroTest {

    private static List<Double> series(double... values) {
        List<Double> list = new ArrayList<Double>();
        for (double v : values) list.add(Double.valueOf(v));
        return list;
    }

    @Test
    public void paraQuandoMediaEstabiliza() {
        SpeedtestClaro.Config cfg = new SpeedtestClaro.Config();
        List<Double> avg = series(500, 620, 700, 740, 750, 752, 751, 753, 752, 754, 753, 752, 753, 752);
        assertTrue(SpeedtestClaro.isStable(avg, 3_500, cfg, 250));
    }

    @Test
    public void naoParaAntesDoTempoMinimo() {
        SpeedtestClaro.Config cfg = new SpeedtestClaro.Config();
        List<Double> avg = series(752, 752, 752, 752, 752, 752, 752, 752, 752);
        assertFalse(SpeedtestClaro.isStable(avg, 2_000, cfg, 250));
    }

    @Test
    public void naoParaComMediaSubindo() {
        SpeedtestClaro.Config cfg = new SpeedtestClaro.Config();
        List<Double> avg = series(300, 340, 380, 420, 460, 500, 540, 580, 620, 660, 700, 740, 780);
        assertFalse(SpeedtestClaro.isStable(avg, 3_500, cfg, 250));
    }

    @Test
    public void tempoInteiroQuandoDesligado() {
        SpeedtestClaro.Config cfg = new SpeedtestClaro.Config();
        cfg.minMeasureMs = 0;
        List<Double> avg = series(752, 752, 752, 752, 752, 752, 752, 752, 752, 752, 752, 752, 752);
        assertFalse(SpeedtestClaro.isStable(avg, 9_000, cfg, 250));
    }
}
