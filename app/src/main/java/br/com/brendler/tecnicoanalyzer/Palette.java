package br.com.brendler.tecnicoanalyzer;

/**
 * Cores do app por função (não por tela). Vermelho como destaque, verde-azulado para links e
 * dados identificados, amarelo para avisos. Duas variantes: clara e escura.
 */
final class Palette {
    final boolean dark;
    final int bg, surface, surfaceAlt, border, divider;
    final int text, textSecondary, textMuted;
    final int accent, accentSoft, onAccent, link;
    final int good, warn, bad, ripple;

    private Palette(boolean dark, int bg, int surface, int surfaceAlt, int border, int divider,
                    int text, int textSecondary, int textMuted, int accentSoft, int link,
                    int good, int warn, int bad, int ripple) {
        this.dark = dark;
        this.bg = bg; this.surface = surface; this.surfaceAlt = surfaceAlt; this.border = border; this.divider = divider;
        this.text = text; this.textSecondary = textSecondary; this.textMuted = textMuted;
        this.accent = 0xFFE3262E; this.accentSoft = accentSoft; this.onAccent = 0xFFFFFFFF; this.link = link;
        this.good = good; this.warn = warn; this.bad = bad; this.ripple = ripple;
    }

    static Palette light() {
        return new Palette(false,
                0xFFF4F5F7, 0xFFFFFFFF, 0xFFF0F1F4, 0xFFE3E5EA, 0xFFECEEF1,
                0xFF1F2A37, 0xFF5B6472, 0xFF8A919C,
                0xFFFDECEC, 0xFF149C7E,
                0xFF1E9E5A, 0xFFC98A00, 0xFFD93036, 0x22000000);
    }

    static Palette dark() {
        return new Palette(true,
                0xFF141416, 0xFF1E1F23, 0xFF26272C, 0xFF2F3137, 0xFF2A2C31,
                0xFFF1F2F4, 0xFFAAAFB8, 0xFF7D828C,
                0xFF3A1A1C, 0xFF2BC4A0,
                0xFF3DCB7A, 0xFFE8B04A, 0xFFEF5A5F, 0x33FFFFFF);
    }
}
