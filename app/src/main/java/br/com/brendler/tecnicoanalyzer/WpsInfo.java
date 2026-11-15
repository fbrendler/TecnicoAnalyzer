package br.com.brendler.tecnicoanalyzer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lê o fabricante e o modelo que o roteador anuncia no elemento WPS do beacon/probe response
 * (Vendor Specific, OUI 00:50:F2 tipo 04). Não usa internet. Sem dependências do Android: coberto por testes.
 *
 * Cada firmware preenche campos diferentes e muitos usam valores genéricos (ex.: ZTE "Modem/Router" + "Fxxxx",
 * chip "Ralink"/"RT2860", operadora "Claro-BR"); só o que identifica o equipamento é aproveitado.
 */
public final class WpsInfo {
    public String manufacturer="", modelName="", modelNumber="", deviceName="";

    private static final int MANUFACTURER=0x1021, MODEL_NAME=0x1023, MODEL_NUMBER=0x1024, DEVICE_NAME=0x1011;

    /**
     * @param vendorElements corpos dos elementos ID 221 (sem ID e tamanho). O WPS pode vir dividido em vários;
     *                       os pedaços com OUI 00:50:F2 tipo 04 são concatenados antes de ler os atributos.
     * @return null se não houver WPS.
     */
    public static WpsInfo parse(List<byte[]> vendorElements) {
        ByteArrayOutputStream wps=new ByteArrayOutputStream();
        for(byte[] e:vendorElements) {
            if(e==null||e.length<4) continue;
            if((e[0]&0xff)==0x00&&(e[1]&0xff)==0x50&&(e[2]&0xff)==0xF2&&(e[3]&0xff)==0x04) wps.write(e,4,e.length-4);
        }
        byte[] data=wps.toByteArray();
        if(data.length==0) return null;
        WpsInfo info=new WpsInfo();
        int i=0;
        while(i+4<=data.length) {
            int type=((data[i]&0xff)<<8)|(data[i+1]&0xff), len=((data[i+2]&0xff)<<8)|(data[i+3]&0xff);
            i+=4;
            if(i+len>data.length) break; // atributo cortado: para sem inventar dados
            String value=clean(new String(data,i,len,StandardCharsets.UTF_8));
            switch(type) {
                case MANUFACTURER -> info.manufacturer=value;
                case MODEL_NAME -> info.modelName=value;
                case MODEL_NUMBER -> info.modelNumber=value;
                case DEVICE_NAME -> info.deviceName=value;
                default -> { }
            }
            i+=len;
        }
        return info;
    }

    /** Fabricante do equipamento ("ZTE", "MitraStar"); vazio se o WPS trouxer o chip ou a operadora. */
    public String maker() {
        if(!useful(manufacturer)) return "";
        String low=manufacturer.toLowerCase(Locale.ROOT);
        if(low.matches(".*(ralink|broadcom|mediatek|realtek|qualcomm|atheros|econet|marvell|intel|wps).*")) return "";
        if(low.matches("(claro|claro-br|net|vivo|oi|tim|telefonica|telecom).*")) return "";
        return shortMaker(manufacturer);
    }

    /** Modelo ("ZXHN F6645P", "AR2180T", "FAST3896"); vazio se só houver valores genéricos. */
    public String model() {
        String maker=maker();
        String m=pick(modelName,maker);
        String n=pick(modelNumber,maker);
        if(!m.isEmpty()&&!n.isEmpty()&&!m.toLowerCase(Locale.ROOT).contains(n.toLowerCase(Locale.ROOT))) return m+" "+n;
        if(!m.isEmpty()) return m;
        if(!n.isEmpty()) return n;
        return pick(deviceName,maker);
    }

    /** Texto para a tela, ex.: "ZTE · ZXHN F6645P"; vazio se nada identifica o equipamento. */
    public String label() {
        String maker=maker(), model=model();
        if(maker.isEmpty()) return model;
        return model.isEmpty()?maker:maker+" · "+model;
    }

    private static final Pattern NAME_WITH_SUFFIX=Pattern.compile("^([A-Za-z]{2,}[-_ ]?\\d{3,}[A-Za-z]*)[-_ ][0-9A-Fa-f-]{2,}$");

    /** Valor de modelo aproveitável, sem o fabricante repetido no início. */
    static String pick(String raw,String maker) {
        if(!useful(raw)) return "";
        String v=raw.trim();
        Matcher m=NAME_WITH_SUFFIX.matcher(v); // "FAST3896-15-9292" → "FAST3896"
        if(m.matches()) v=m.group(1);
        if(!maker.isEmpty()&&v.toLowerCase(Locale.ROOT).startsWith(maker.toLowerCase(Locale.ROOT)))
            v=v.substring(maker.length()).replaceAll("^[\\s·:_-]+","").trim();
        return useful(v)?v:"";
    }

    /** "ZTE Corporation" → "ZTE"; "Sagemcom Broadband SAS" → "Sagemcom"; "KAON GROUP Co., Ltd." → "KAON". */
    static String shortMaker(String raw) {
        if(raw==null||raw.isBlank()) return "";
        String m=raw.replaceAll("(?i)[,.]?\\s*\\b(corporation|corp|co|ltd|inc|limited|technologies|technology|broadband|sas|s\\.a|gmbh|communications|electronics|group|holdings)\\b\\.?","").trim();
        m=m.replaceAll("[,.\\s]+$","");
        if(m.isEmpty()) m=raw.trim();
        if(!m.equals(m.toLowerCase(Locale.ROOT))) return m;
        // Tudo minúsculo (ex.: "zte corporation"): siglas curtas em maiúsculas (ZTE, TP), demais com inicial maiúscula.
        return m.length()<=4&&!m.contains(" ")?m.toUpperCase(Locale.ROOT):Character.toUpperCase(m.charAt(0))+m.substring(1);
    }

    /** Vazios e genéricos não identificam nada: placeholders, chips, versões, nomes de função. */
    static boolean useful(String v) {
        if(v==null) return false;
        String t=v.trim();
        if(t.length()<2) return false;
        String low=t.toLowerCase(Locale.ROOT);
        if(low.contains("xxx")) return false;                               // "Fxxxx"
        if(low.matches("[\\d.\\-_ ]+")) return false;                       // "123", "4.0-1.0"
        // chips: RT2860, BCM4360, MT7615, AR9344 (Atheros); "AR2180T" é modelo KAON e continua valendo
        if(low.matches("(rt|bcm|mt|rtl|qca|en)\\d{3,}[a-z]?|ar9\\d{3}")) return false;
        if(low.matches(".*(wireless access point|wireless ap|access point|modem/router|modem|router|gateway).*")
            &&!low.matches(".*\\d{3,}.*")) return false;                    // função sem número de modelo
        if(low.matches("(wps|ap|cpe|wlan|wifi|default|none|n/?a|wireless|ralinkaps_\\d+|.*\\.ap)")) return false;
        return true;
    }

    private static String clean(String s) {
        return s.replaceAll("[\\p{Cntrl}\\x{FFFD}]","").trim();
    }
}
