package br.com.brendler.tecnicoanalyzer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lê a etiqueta de um roteador/ONT a partir das linhas do OCR (texto + posição) e separa
 * nome da rede Wi-Fi, senha Wi-Fi, IP da página de configuração, usuário e senha de acesso.
 *
 * Etiquetas Claro (ZTE, Sagemcom, KAON, MitraStar) usam "Senha" tanto para o Wi-Fi quanto
 * para o acesso web; a senha é atribuída ao rótulo de identidade (SSID ou Usuário) mais
 * próximo acima dela, na mesma coluna. Sem dependências do Android: coberta por testes unitários.
 */
public final class RouterLabel {

    /** Uma linha do OCR com a caixa delimitadora em pixels. */
    public static final class Line {
        final String text; final int left, top, right, bottom;
        public Line(String text,int left,int top,int right,int bottom) {
            this.text=text; this.left=left; this.top=top; this.right=right; this.bottom=bottom;
        }
        int height() { return Math.max(1,bottom-top); }
        int centerY() { return (top+bottom)/2; }
    }

    public String ssid="", wifiPassword="", ip="", user="", adminPassword="";
    /** Rede e senha Wi-Fi vieram do QR Code da etiqueta (exatas), não do OCR. */
    public boolean wifiFromQr;

    public boolean hasWifi() { return !ssid.isEmpty(); }
    public boolean hasAdmin() { return !ip.isEmpty(); }
    public boolean isEmpty() { return ssid.isEmpty()&&wifiPassword.isEmpty()&&ip.isEmpty()&&user.isEmpty()&&adminPassword.isEmpty(); }

    private enum Kind { SSID, WIFI_PASS, USER, ADMIN_PASS, PASS, IP }

    // Ordem importa: rótulos mais específicos primeiro ("SENHA WI-FI" antes de "SENHA").
    private static final Object[][] LABELS = {
        {Kind.WIFI_PASS, "(SENHA|CHAVE|PASSWORD|KEY)\\s*(DA\\s+REDE\\s*)?(DO\\s+)?(WI\\s*-?\\s*FI|WLAN|WIRELESS)|SENHA\\s+DA\\s+REDE|WPA\\s*KEY|WI\\s*-?\\s*FI\\s*(PASSWORD|KEY)"},
        {Kind.SSID, "SSID(\\s*(WI\\s*-?\\s*FI|2[.,]4\\s*G(HZ)?|5\\s*G(HZ)?))?|(NOME\\s+DA\\s+)?REDE(\\s+WI\\s*-?\\s*FI)?|WI\\s*-?\\s*FI\\s*NAME|NETWORK\\s*NAME"},
        {Kind.ADMIN_PASS, "SENHA\\s*(DE\\s+ACESSO|ADMIN|WEB|DO\\s+ROTEADOR)"},
        // "U.UAR.O": o OCR troca letras de "Usuário" (ex.: "Ueuárlo").
        {Kind.USER, "U[A-Z]UAR[A-Z1][O0]|USUARIO|LOGIN|USER(\\s*NAME)?|USERNAME"},
        {Kind.PASS, "SENHA|PASSWORD|PASSWD"},
        {Kind.IP, "IP(\\s*(WEB\\s*UI|PADRAO(\\s+DO\\s+TERMINAL)?|DE\\s+ACESSO|DO\\s+GATEWAY|LOCAL))?|GATEWAY|ENDERECO\\s+IP|WEB\\s*UI"},
    };
    private static final List<Object[]> COMPILED=new ArrayList<>();
    static {
        for(Object[] l:LABELS) COMPILED.add(new Object[]{l[0],Pattern.compile("^\\s*("+l[1]+")\\s*(:|\\.|-|;)?\\s*")});
    }
    private static final Pattern IPV4=Pattern.compile("(?<![\\d.])((?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3})(?![\\d.])");
    // O "O" final às vezes vira 0 ou D; o "_" às vezes some, vira espaço ou "L".
    private static final Pattern CLARO=Pattern.compile("^CLAR[O0D][\\s_\\-.]*([0-9A-Z]{6})$",Pattern.CASE_INSENSITIVE);
    private static final Pattern CLARO_ANY=Pattern.compile("CLAR[O0D][_\\-][0-9A-F]{6}",Pattern.CASE_INSENSITIVE);
    private static final Pattern CLARO_VALID=Pattern.compile("^CLARO_[0-9A-F]{6}$");
    /** Início de um segundo rótulo dentro da mesma linha do OCR (ex.: "SENHA:abc SENHA WI-FI:xyz"). */
    private static final Pattern INNER_LABEL=Pattern.compile("\\s+(?=(SENHA|SSID|U[A-Z]UAR[A-Z1][O0]|USUARIO|LOGIN|REDE|IP)\\b[^:]{0,14}:)",Pattern.CASE_INSENSITIVE);

    private static final class Found {
        final Kind kind; final Line line; final String value;
        Found(Kind kind,Line line,String value) { this.kind=kind; this.line=line; this.value=value; }
    }

    public static RouterLabel parse(List<Line> ocrLines) {
        RouterLabel r=new RouterLabel();
        List<Line> lines=splitMerged(ocrLines);
        List<Found> found=new ArrayList<>();
        List<Line> used=new ArrayList<>();
        for(Line line:lines) {
            String norm=normalize(line.text);
            for(Object[] c:COMPILED) {
                Matcher m=((Pattern)c[1]).matcher(norm);
                if(!m.find()) continue;
                Kind kind=(Kind)c[0];
                // "IP" só conta como rótulo se seguido de ":" ou de um endereço; evita palavras como "IPTV".
                String rest=line.text.length()>=m.end()?line.text.substring(m.end()):"";
                if(kind==Kind.IP&&m.group(m.groupCount())==null&&!IPV4.matcher(norm).find()&&!rest.isBlank()) break;
                if((kind==Kind.SSID||kind==Kind.USER||kind==Kind.PASS||kind==Kind.WIFI_PASS||kind==Kind.ADMIN_PASS)
                        &&m.group(m.groupCount())==null&&!rest.isBlank()&&!looksLikeValue(rest)) break;
                String value=rest.trim();
                if(value.isEmpty()) {
                    Line v=valueBeside(line,lines);
                    if(v!=null) { value=v.text.trim(); used.add(v); }
                }
                found.add(new Found(kind,line,value));
                used.add(line);
                break;
            }
        }
        // Senhas genéricas: ligadas ao rótulo de identidade mais próximo acima, na mesma coluna.
        // Primeiro as que têm dono; depois as sem dono (ex.: "Usuário" ilegível), para não roubarem o campo de outra.
        List<Found> orphans=new ArrayList<>();
        for(Found f:found) {
            if(f.kind!=Kind.PASS) continue;
            Found owner=null;
            for(Found o:found) {
                if(o.kind!=Kind.SSID&&o.kind!=Kind.USER) continue;
                if(o.line.centerY()>=f.line.centerY()) continue;
                if(!sameColumn(o.line,f.line)) continue;
                if(owner==null||o.line.centerY()>owner.line.centerY()) owner=o;
            }
            if(owner==null) orphans.add(f);
            else assign(r,owner.kind==Kind.SSID?Kind.WIFI_PASS:Kind.ADMIN_PASS,f.value);
        }
        for(Found f:orphans) {
            // Há um SSID abaixo, na mesma coluna? Então esta senha vem antes dele: é a de acesso (ZTE/MitraStar).
            boolean ssidBelow=false;
            for(Found o:found) if(o.kind==Kind.SSID&&o.line.centerY()>f.line.centerY()&&sameColumn(o.line,f.line)) ssidBelow=true;
            Kind resolved=ssidBelow||has(found,Kind.USER)||!r.wifiPassword.isEmpty()?Kind.ADMIN_PASS:Kind.WIFI_PASS;
            if(resolved==Kind.ADMIN_PASS&&!r.adminPassword.isEmpty()) resolved=Kind.WIFI_PASS;
            assign(r,resolved,f.value);
        }
        for(Found f:found) if(f.kind!=Kind.PASS) assign(r,f.kind,f.value);

        // Reservas: endereço IP privado ou SSID padrão Claro em qualquer linha.
        if(r.ip.isEmpty()) for(Line line:lines) {
            Matcher m=IPV4.matcher(fixDigits(line.text));
            while(m.find()) if(isPrivate(m.group(1))) { r.ip=m.group(1); break; }
            if(!r.ip.isEmpty()) break;
        }
        if(r.ssid.isEmpty()) for(Line line:lines) {
            if(used.contains(line)) continue;
            Matcher m=CLARO_ANY.matcher(line.text);
            if(m.find()) { r.ssid=cleanName(m.group()); break; }
        }
        // Nas etiquetas Claro o usuário de acesso é igual ao SSID: se um saiu legível e o outro não, usa o legível.
        boolean ssidOk=CLARO_VALID.matcher(r.ssid).matches(), userOk=CLARO_VALID.matcher(r.user).matches();
        if(ssidOk&&!userOk&&normalize(r.user).startsWith("CLAR")) r.user=r.ssid;
        if(userOk&&!ssidOk&&(r.ssid.isEmpty()||normalize(r.ssid).startsWith("CLAR"))) r.ssid=r.user;
        return r;
    }

    /** Separa linhas em que o OCR juntou dois rótulos; a posição de cada pedaço é estimada pelo nº de caracteres. */
    static List<Line> splitMerged(List<Line> lines) {
        List<Line> out=new ArrayList<>();
        for(Line line:lines) {
            Matcher m=INNER_LABEL.matcher(line.text);
            List<Integer> cuts=new ArrayList<>();
            // Só corta se o pedaço anterior já tem "rótulo: valor" (não separa "SENHA DA REDE:").
            while(m.find()) if(m.start()>0&&line.text.substring(cuts.isEmpty()?0:cuts.get(cuts.size()-1),m.start()).contains(":")) cuts.add(m.end());
            if(cuts.isEmpty()) { out.add(line); continue; }
            int len=Math.max(1,line.text.length()), width=line.right-line.left, start=0;
            cuts.add(line.text.length());
            for(int cut:cuts) {
                String part=line.text.substring(start,cut).trim();
                if(!part.isEmpty()) out.add(new Line(part,line.left+width*start/len,line.top,line.left+width*cut/len,line.bottom));
                start=cut;
            }
        }
        return out;
    }

    private static boolean sameColumn(Line a,Line b) { return Math.abs(a.left-b.left)<=3*b.height(); }
    private static boolean has(List<Found> found,Kind kind) { for(Found f:found) if(f.kind==kind) return true; return false; }

    private static void assign(RouterLabel r,Kind kind,String raw) {
        if(raw==null||raw.isBlank()) return;
        switch(kind) {
            case SSID -> { if(r.ssid.isEmpty()) r.ssid=cleanName(raw); }
            case WIFI_PASS -> { if(r.wifiPassword.isEmpty()) r.wifiPassword=cleanSecret(raw); }
            case USER -> { if(r.user.isEmpty()) r.user=cleanName(raw); }
            case ADMIN_PASS -> { if(r.adminPassword.isEmpty()) r.adminPassword=cleanSecret(raw); }
            case IP -> { if(r.ip.isEmpty()) r.ip=cleanIp(raw); }
            default -> { }
        }
    }

    /** Valor ao lado (mesma altura, à direita) ou logo abaixo do rótulo, quando o OCR separa os dois. */
    private static Line valueBeside(Line label,List<Line> lines) {
        Line best=null; int bestGap=Integer.MAX_VALUE;
        for(Line l:lines) {
            if(l==label||l.text.isBlank()) continue;
            boolean sameRow=Math.abs(l.centerY()-label.centerY())<label.height()*0.6;
            int gap=l.left-label.right;
            if(sameRow&&gap>=-label.height()&&gap<label.height()*12&&gap<bestGap&&!isLabel(l.text)) { best=l; bestGap=gap; }
        }
        if(best!=null) return best;
        for(Line l:lines) {
            if(l==label||l.text.isBlank()||isLabel(l.text)) continue;
            int gap=l.top-label.bottom;
            boolean overlaps=l.left<label.right+label.height()*4&&l.right>label.left;
            if(gap>=-label.height()/3&&gap<label.height()*1.2&&overlaps&&gap<bestGap) { best=l; bestGap=gap; }
        }
        return best;
    }

    private static boolean isLabel(String text) {
        String norm=normalize(text);
        for(Object[] c:COMPILED) {
            Matcher m=((Pattern)c[1]).matcher(norm);
            if(m.find()&&(m.group(m.groupCount())!=null||norm.substring(m.end()).isBlank())) return true;
        }
        return false;
    }

    /** Depois de um rótulo sem ":" só aceitamos algo com cara de valor (evita "Rede" em frases). */
    private static boolean looksLikeValue(String rest) {
        String t=rest.trim();
        return t.length()>=4&&!t.contains(" ")||IPV4.matcher(fixDigits(t)).find();
    }

    static String normalize(String s) {
        String n=Normalizer.normalize(s,Normalizer.Form.NFD).replaceAll("\\p{M}","");
        return n.toUpperCase(Locale.ROOT);
    }

    /** SSID e usuário: sem espaços extras; corrige o padrão Claro (CLARO_ + 6 hexadecimais). */
    static String cleanName(String raw) {
        String v=raw.trim().replaceAll("^[:;.\\-\\s]+","");
        Matcher m=CLARO.matcher(v.replaceAll("\\s+"," "));
        if(m.matches()) {
            String hex=m.group(1).toUpperCase(Locale.ROOT).replace('O','0').replace('I','1').replace('L','1').replace('S','5').replace('G','6').replace('Z','2');
            return "CLARO_"+hex;
        }
        return v;
    }

    /** Senhas não têm espaços nas etiquetas; o OCR às vezes insere. */
    static String cleanSecret(String raw) {
        return raw.trim().replaceAll("^[:;.\\-\\s]+","").replaceAll("\\s+","");
    }

    static String cleanIp(String raw) {
        Matcher m=IPV4.matcher(fixDigits(raw));
        return m.find()?m.group(1):"";
    }

    private static String fixDigits(String s) {
        // Só dentro de algo com cara de IP: O→0, l/I→1, vírgula→ponto, espaços entre grupos.
        StringBuilder b=new StringBuilder();
        for(char ch:s.toCharArray()) {
            switch(ch) {
                case 'O','o' -> b.append('0');
                case 'l','I','|' -> b.append('1');
                case ',' -> b.append('.');
                default -> b.append(ch);
            }
        }
        return b.toString().replaceAll("(\\d)\\s*\\.\\s*(\\d)","$1.$2");
    }

    static boolean isPrivate(String ip) {
        String[] p=ip.split("\\.");
        int a=Integer.parseInt(p[0]), b=Integer.parseInt(p[1]);
        return a==10||(a==192&&b==168)||(a==172&&b>=16&&b<=31);
    }
}
