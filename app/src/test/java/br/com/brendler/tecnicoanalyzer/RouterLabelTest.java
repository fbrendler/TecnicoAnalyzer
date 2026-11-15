package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** Etiquetas reais de equipamentos Claro (posições aproximadas das linhas como o OCR devolve). */
public class RouterLabelTest {

    private static final int H=30;
    private final List<RouterLabel.Line> lines=new ArrayList<>();
    private void L(String text,int left,int top) { lines.add(new RouterLabel.Line(text,left,top,left+text.length()*15,top+H)); }

    private static void check(RouterLabel r,String ssid,String wifi,String ip,String user,String admin) {
        assertEquals("SSID",ssid,r.ssid);
        assertEquals("senha Wi-Fi",wifi,r.wifiPassword);
        assertEquals("IP",ip,r.ip);
        assertEquals("usuário",user,r.user);
        assertEquals("senha de acesso",admin,r.adminPassword);
    }

    @Test public void zteF6645P() {
        L("ZTE",30,20); L("Fabricado no Brasil",350,15); L("IP: 192.168.0.1",640,30);
        L("Data: JUN/2025",350,40); L("Usuário: CLARO_ABD44E",640,60);
        L("Produto: GPON ONT",30,90); L("Senha: XHUYKk7x4z4Klcy",640,90);
        L("Modelo: ZXHN F6645P",30,115); L("MTA MAC: F4E84FABD44F",350,110); L("SSID: CLARO_ABD44E",640,120);
        L("Versão SW: V2.0.12P1N8",30,140); L("SENHA: HzZxKTRYCz",640,150);
        L("PON ID: ZTEGD91B73B4",350,180); L("S/N: 219600457931",30,225);
        check(RouterLabel.parse(lines),"CLARO_ABD44E","HzZxKTRYCz","192.168.0.1","CLARO_ABD44E","XHUYKk7x4z4Klcy");
    }

    @Test public void sagemcom3896Docsis() {
        L("MODEL:F@ST3896 Claro DOCSIS 3.1",40,20); L("P/N:253951842",640,20);
        L("IP: 192.168.0.1",480,90); L("S/N: 929240771578",40,140); L("Usuário:CLARO_59D1AE",480,120);
        L("Senha: 4x1AUJJ8ZCU92Xv",480,150); L("Sagemcom",560,190); L("CM MAC:8C9A8F59D1AE",40,230);
        L("EMTA MAC:8C9A8F59D1B1",40,320); L("REDE Wi-Fi : CLARO_59D1AE",50,510); L("SENHA Wi-Fi : ykT4Cx1gJ8",50,540);
        check(RouterLabel.parse(lines),"CLARO_59D1AE","ykT4Cx1gJ8","192.168.0.1","CLARO_59D1AE","4x1AUJJ8ZCU92Xv");
    }

    @Test public void sagemcom5676Gpon_ipCortadoNaFoto() {
        L("MODEL:F@ST 5676 Claro GPON",20,10); L("PN:254009113",220,10);
        L("IP Padrão do terminal:192.168.",220,40); L("Usuário:CLARO_F30BC0",220,55); L("Senha:qCUat97pc4XAxp9",220,70);
        L("S/N:N723290BK000033",20,45); L("MAC:087B12F30BC0",20,105);
        L("REDE WiFi:CLARO_F30BC0",220,155); L("SENHA WiFi:u4aU9u77pG",220,170);
        L("EMTA MAC:087B12F30BC3",20,155); L("PON ID:SMBS00665C7A",20,180);
        RouterLabel r=RouterLabel.parse(lines);
        // IP incompleto na etiqueta: fica vazio e a tela usa o gateway da rede conectada.
        check(r,"CLARO_F30BC0","u4aU9u77pG","","CLARO_F30BC0","qCUat97pc4XAxp9");
    }

    @Test public void zteH3621P_duasSenhasMaiusculas() {
        L("ZTE",20,10); L("S/N: 3A98O4X00188",270,40); L("Home Gateway",20,40); L("ZXHN H3621P",20,55);
        L("Data: ABR 2024",20,70); L("WAN MAC:301F485372F8",20,110); L("D-SN: ZTE3A98Q4P04884",20,150);
        L("IP: 192.168.1.1",20,180); L("USUÁRIO: CLARO_5372F8",20,195); L("SENHA: K4CzZTuRKfykCfh",20,210);
        L("SSID: CLARO_5372F8",20,225); L("SENHA: ZA7tLAkL2h",20,240);
        check(RouterLabel.parse(lines),"CLARO_5372F8","ZA7tLAkL2h","192.168.1.1","CLARO_5372F8","K4CzZTuRKfykCfh");
    }

    @Test public void mitrastarMT5006_ssidAntesDoIp() {
        L("MitraStar",10,10); L("MODEL: MT5006",230,10); L("HW version: 1.0",320,10);
        L("S/N: D4A69C8807",150,70); L("WAN MAC: 840BBB93FC18",150,100);
        L("SSID: CLARO 93FC18",70,140); L("SENHA: vKJG1HRHKT",70,155); L("IP: 192.168.1.1",70,170);
        L("Usuário: CLARO 93FC18",70,185); L("Senha: JVkI8447T4JXvrT",70,200);
        check(RouterLabel.parse(lines),"CLARO_93FC18","vKJG1HRHKT","192.168.1.1","CLARO_93FC18","JVkI8447T4JXvrT");
    }

    @Test public void kaonAR2180T_duasColunas() {
        L("KAON",40,20); L("AR2180T",330,40); L("INPUT: 12V DC 18W, 1.5A",40,80); L("HW: REV1.0",580,40);
        L("S/N:F34025105769",40,150); L("MAC:24E4CE57F2E0",40,230);
        L("IP Web UI:192.168.1.1",30,270); L("LOGIN:CLARO_57F2E0",30,300); L("SENHA:qWGRJNU7kUNXv4U",30,330);
        L("SSID WI-FI:CLARO_57F2E0",380,300); L("SENHA WI-FI:J4yNCTL42G",380,330);
        check(RouterLabel.parse(lines),"CLARO_57F2E0","J4yNCTL42G","192.168.1.1","CLARO_57F2E0","qWGRJNU7kUNXv4U");
    }

    @Test public void rotuloEValorEmLinhasSeparadas() {
        L("SSID:",20,100); L("CLARO_ABD44E",120,102);
        L("SENHA:",20,140); L("HzZxKTRYCz",120,141);
        L("IP de acesso",20,180); L("192.168.0.1",20,212);
        RouterLabel r=RouterLabel.parse(lines);
        assertEquals("CLARO_ABD44E",r.ssid); assertEquals("HzZxKTRYCz",r.wifiPassword); assertEquals("192.168.0.1",r.ip);
    }

    // ----- Saída real do ML Kit (fotos enviadas pelo usuário, lidas no POCO Pad) -----

    private void ocr(String text,int left,int top,int right,int bottom) { lines.add(new RouterLabel.Line(text,left,top,right,bottom)); }

    @Test public void ocrReal_kaon_duasSenhasNaMesmaLinha() {
        ocr("IP Web UI:192.168.1.1",33,262,358,306); ocr("LOGIN:CLARO_57F2E0",28,296,311,337);
        ocr("SSID WI-FI:CLARO_57F2E0",382,318,749,369);
        ocr("SENHA:qWGRJNU7kUNXV4U SENHA WI-FI: J4yNCTL42G",26,326,729,401);
        check(RouterLabel.parse(lines),"CLARO_57F2E0","J4yNCTL42G","192.168.1.1","CLARO_57F2E0","qWGRJNU7kUNXV4U");
    }

    @Test public void ocrReal_mitrastar_rotuloUsuarioDistorcido() {
        ocr("WAN MAC: 840BB893FC18",133,110,253,120); ocr("sSID: CLARO 93FC18",94,130,176,139);
        ocr("SENHA: vKJGTHRHKT",94,142,173,149); ocr("IP: 192.168.1.1",94,153,149,161);
        ocr("Ueuárlo: CLARD 93FC18",94,165,184,173); ocr("Senha: JVt8447T4JNvrT",94,174,186,184);
        // As senhas saem como o OCR leu (a tela deixa corrigir); o importante é cada uma ir para o campo certo.
        check(RouterLabel.parse(lines),"CLARO_93FC18","vKJGTHRHKT","192.168.1.1","CLARO_93FC18","JVt8447T4JNvrT");
    }

    @Test public void ocrReal_sagemcom3896_valorDaRedeEmOutraLinha() {
        ocr("REDE Wi-Fi :",54,498,217,522); ocr("SENHA Wi-Fi : ykT4Cx1gJ8",54,525,383,553);
        ocr("IP: 192.168.9.1",481,82,685,99); ocr("Usuário:CLARO_59D1AE",480,107,760,126);
        ocr("CLARO_59D1AE",250,501,411,525); ocr("Senha: 4x1AUJJ8ZCU92Xv",480,135,798,152);
        // 0 lido como 9 pela fonte da etiqueta: corrigido na tela pelo gateway da rede conectada.
        check(RouterLabel.parse(lines),"CLARO_59D1AE","ykT4Cx1gJ8","192.168.9.1","CLARO_59D1AE","4x1AUJJ8ZCU92Xv");
    }

    @Test public void ocrReal_sagemcom5676_usuarioIlegivelUsaSsid() {
        ocr("IP Padrão do terminal:192.168",220,31,380,39); ocr("Usuário:CLAROLF3esce",220,45,330,52);
        ocr("Senha:gCUat97pc4XAxp9",220,57,336,66); ocr("REDE WIFi:CLARO_F30BC0",221,151,344,159);
        RouterLabel r=RouterLabel.parse(lines);
        assertEquals("CLARO_F30BC0",r.user); assertEquals("",r.ip); assertEquals("gCUat97pc4XAxp9",r.adminPassword);
    }

    @Test public void ocrReal_zteZ1320_fotoPelaCameraDoTablet() {
        ocr("D-SN:ZTE3A8TRZR18983",1206,1325,1730,1389); ocr("IP: 192.168.1.1",1206,1394,1569,1456);
        ocr("USUÁRIO: CLARO_B39C1D",1217,1449,1722,1528); ocr("SENHA: YkXhtzNASfU9xAh",1202,1506,1738,1582);
        ocr("SSID: CLARO_ B39C1D",1206,1557,1645,1623); ocr("SENHA: xH7uy#u7fk",1208,1608,1609,1679);
        ocr("PRODUZIDO NO",2010,1522,2300,1567); ocr("ZLife",2322,1414,2463,1451);
        // "$" lido como "S" pelo OCR: o técnico corrige na caixa de confirmação.
        check(RouterLabel.parse(lines),"CLARO_B39C1D","xH7uy#u7fk","192.168.1.1","CLARO_B39C1D","YkXhtzNASfU9xAh");
    }

    @Test public void ocrReal_zteZ1320_celular_usuarioComZero() {
        // POCO X5 Pro: "USUÁRIO" lido como "USUÁRI0" e o usuário como "CLARO_8391D".
        ocr("D-SN:ZTE3A8TR7R18983",100,1225,700,1270); ocr("IP: 192.168.1.1",95,1340,520,1385);
        ocr("USUÁRI0: CLARO_8391D",100,1400,690,1445); ocr("SENHA: YkXhtzNASFU9xAh",110,1460,700,1505);
        ocr("SSID: CLARO_B39C1D",120,1520,610,1565); ocr("SENHA: xH7uy#u7 fk",130,1580,570,1625);
        check(RouterLabel.parse(lines),"CLARO_B39C1D","xH7uy#u7fk","192.168.1.1","CLARO_B39C1D","YkXhtzNASFU9xAh");
    }

    @Test public void senhaSemDonoAntesDoSsidEhDeAcesso() {
        // Rótulo "Usuário" ilegível (não reconhecido): a 1ª senha não pode virar a senha Wi-Fi.
        L("IP: 192.168.1.1",20,180); L("U%%RIO CLARO_5372F8",20,195); L("SENHA: K4CzZTuRKfykCfh",20,210);
        L("SSID: CLARO_5372F8",20,225); L("SENHA: ZA7tLAkL2h",20,240);
        RouterLabel r=RouterLabel.parse(lines);
        assertEquals("ZA7tLAkL2h",r.wifiPassword); assertEquals("K4CzZTuRKfykCfh",r.adminPassword);
    }

    @Test public void naoSeparaSenhaDaRede() {
        ocr("SENHA DA REDE: abcdefgh12",10,10,300,40);
        assertEquals("abcdefgh12",RouterLabel.parse(lines).wifiPassword);
    }

    @Test public void correcoesDoOcr() {
        assertEquals("CLARO_93FC18",RouterLabel.cleanName("CLARO 93FC18"));
        assertEquals("CLARO_ABD44E",RouterLabel.cleanName("CLAR0_ABD44E"));
        assertEquals("CLARO_F30BC0",RouterLabel.cleanName("CLARO_F3OBCO"));
        assertEquals("HzZxKTRYCz",RouterLabel.cleanSecret(" HzZx KTRYCz"));
        assertEquals("192.168.1.1",RouterLabel.cleanIp("192.168.l.1"));
        assertEquals("192.168.0.1",RouterLabel.cleanIp("192,168.O.1"));
    }

    @Test public void textoSemEtiqueta() {
        L("Fatura do mês",10,10); L("IPTV disponível",10,50);
        assertTrue(RouterLabel.parse(lines).isEmpty());
    }
}
