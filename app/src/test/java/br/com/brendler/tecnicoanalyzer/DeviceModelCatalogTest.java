package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;

import java.io.StringReader;
import java.util.List;
import org.junit.Test;

public class DeviceModelCatalogTest {
    @Test public void embeddedIgnoraLetraDaRegiaoESufixo() {
        assertEquals("Samsung Galaxy S25 Ultra", DeviceModelCatalog.lookupEmbedded("SM-S938B"));
        assertEquals("Samsung Galaxy S25 Ultra", DeviceModelCatalog.lookupEmbedded("sm-s938u"));
        assertEquals("Samsung Galaxy A15", DeviceModelCatalog.lookupEmbedded("SM-A155M/DS"));
        assertEquals("", DeviceModelCatalog.lookupEmbedded("XYZ-1"));
        assertEquals("", DeviceModelCatalog.lookupEmbedded(null));
    }

    @Test public void csvComAspas() {
        List<String> f = DeviceModelCatalog.parseCsvLine("Acme,\"Phone, Pro \"\"X\"\"\",acme_x,AC-1");
        assertEquals(4, f.size());
        assertEquals("Phone, Pro \"X\"", f.get(1));
    }

    @Test public void achaPorModeloOuPorCodinome() throws Exception {
        String csv = "Retail Branding,Marketing Name,Device,Model\n"
            + "samsung,Galaxy S99 Ultra,s99q,SM-S999B\n"
            + "Xiaomi,POCO X5 Pro 5G,redwood,22101320G\n";
        assertEquals("Samsung Galaxy S99 Ultra", DeviceModelCatalog.findInCsv(new StringReader(csv), "SM-S999B", "x"));
        assertEquals("POCO X5 Pro 5G", DeviceModelCatalog.findInCsv(new StringReader(csv), "nada", "redwood"));
        assertEquals("", DeviceModelCatalog.findInCsv(new StringReader(csv), "nada", "nada"));
    }
}
