package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AppUpdateTest {

    @Test public void comparaVersoes() {
        assertTrue(AppUpdate.isNewer("v0.42","0.41"));
        assertTrue(AppUpdate.isNewer("v1.00","0.99"));
        assertTrue(AppUpdate.isNewer("0.100","0.99"));
        assertFalse(AppUpdate.isNewer("v0.41","0.41"));
        assertFalse(AppUpdate.isNewer("v0.40","0.41"));
        assertFalse(AppUpdate.isNewer("v0.41","0.41.0"));
    }

    @Test public void tagInvalidaNuncaPedeAtualizacao() {
        assertFalse(AppUpdate.isNewer("latest","0.41"));
        assertFalse(AppUpdate.isNewer("","0.41"));
        assertFalse(AppUpdate.isNewer(null,"0.41"));
        assertFalse(AppUpdate.isNewer("v0.42","0.41-debug"));
        assertEquals("0.42",AppUpdate.versionFromTag("v0.42"));
    }

    @Test public void notasSemMarkdown() {
        assertEquals("Novidades\n• Wi-Fi com cores\n• Ver página",
            AppUpdate.plainNotes("## Novidades\r\n- **Wi-Fi** com cores\n* Ver [página](https://x)",500));
        assertEquals("abc…",AppUpdate.plainNotes("abcdef",3));
        assertEquals("Novidades\n• A",AppUpdate.plainNotes("**Novidades**\n- A\n\n**Instalação:** baixe\n\nSHA-256: `abc`",500));
    }
}
