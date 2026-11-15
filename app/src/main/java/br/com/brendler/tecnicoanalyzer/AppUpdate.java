package br.com.brendler.tecnicoanalyzer;

/**
 * Regras da verificação de atualização (sem dependências do Android: coberto por testes).
 * A versão publicada vem da última release de fbrendler/tecnico-analyzer-download (tag "v0.42").
 */
public final class AppUpdate {
    public static final String LATEST_RELEASE_API="https://api.github.com/repos/fbrendler/tecnico-analyzer-download/releases/latest";
    public static final String DOWNLOAD_PAGE="https://fbrendler.github.io/tecnico-analyzer-download/";
    public static final String APK_ASSET="tecnico-analyzer.apk";

    private AppUpdate() { }

    /** "v0.42" → "0.42"; vazio se não for uma versão. */
    public static String versionFromTag(String tag) {
        if(tag==null) return "";
        String v=tag.trim().replaceFirst("^[vV]","");
        return v.matches("\\d+(\\.\\d+)*")?v:"";
    }

    /** true se remote for maior que local, comparando cada parte como número (0.42 > 0.41, 1.00 > 0.99, 0.100 > 0.99). */
    public static boolean isNewer(String remote,String local) {
        String r=versionFromTag(remote), l=versionFromTag(local);
        if(r.isEmpty()||l.isEmpty()) return false;
        String[] a=r.split("\\."), b=l.split("\\.");
        for(int i=0;i<Math.max(a.length,b.length);i++) {
            long x=i<a.length?Long.parseLong(a[i]):0, y=i<b.length?Long.parseLong(b[i]):0;
            if(x!=y) return x>y;
        }
        return false;
    }

    /**
     * Notas da release para o diálogo: sem marcação Markdown e com no máximo maxChars caracteres.
     * Para antes das linhas de instalação e SHA-256, que só interessam na página de download.
     */
    public static String plainNotes(String body,int maxChars) {
        if(body==null) return "";
        String s=body.replace("\r","").split("(?m)^\\s*(\\*\\*)?(Instalação|SHA-256)",2)[0]
            .replaceAll("(?m)^#+\\s*","")
            .replaceAll("(?m)^\\s*[-*]\\s+","• ")
            .replaceAll("\\*\\*|__|`","")
            .replaceAll("\\[([^\\]]+)]\\([^)]*\\)","$1")
            .replaceAll("\n{3,}","\n\n").trim();
        return s.length()<=maxChars?s:s.substring(0,maxChars).trim()+"…";
    }
}
