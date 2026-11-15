package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Valores reais anunciados no WPS por roteadores vistos na varredura (POCO Pad, 15/11/2026). */
public class WpsInfoTest {

    private static byte[] tlv(int type,String value) {
        byte[] v=value.getBytes(StandardCharsets.UTF_8);
        byte[] out=new byte[4+v.length];
        out[0]=(byte)(type>>8); out[1]=(byte)type; out[2]=(byte)(v.length>>8); out[3]=(byte)v.length;
        System.arraycopy(v,0,out,4,v.length);
        return out;
    }
    private static byte[] wps(byte[]... tlvs) {
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        b.write(0x00); b.write(0x50); b.write(0xF2); b.write(0x04);
        for(byte[] t:tlvs) b.write(t,0,t.length);
        return b.toByteArray();
    }
    private static WpsInfo real(String fab,String nome,String num,String disp) {
        return WpsInfo.parse(List.of(wps(tlv(0x1021,fab),tlv(0x1023,nome),tlv(0x1024,num),tlv(0x1011,disp))));
    }

    @Test public void zteClaroSoAnunciaOFabricante() {
        WpsInfo w=real("ZTE","Modem/Router","Fxxxx","CPE");
        assertEquals("ZTE",w.maker()); assertEquals("",w.model()); assertEquals("ZTE",w.label());
    }

    @Test public void sagemcomModeloNoNomeDoAparelho() {
        WpsInfo w=real("","","4.0-1.0","FAST3896-15-9292");
        assertEquals("",w.maker()); assertEquals("FAST3896",w.model());
    }

    @Test public void kaonComOperadoraNoLugarDoFabricante() {
        WpsInfo w=real("Claro-BR","AR2180T","123","kaon.ap");
        assertEquals("",w.maker()); assertEquals("AR2180T",w.model());
    }

    @Test public void chipRalinkNaoIdentificaNada() {
        WpsInfo w=real("Ralink Technology, Corp.","Ralink Wireless Access Point","RT2860","RalinkAPS_0");
        assertEquals("",w.label());
    }

    @Test public void mitrastarModeloNoNomeDoAparelho() {
        assertEquals("MitraStar · GPT-2741GNAC",real("MitraStar","MitraStar Wireless AP","RT5392","GPT-2741GNAC").label());
    }

    @Test public void xiaomi() {
        assertEquals("Xiaomi · RD03",real("xiaomi","RD03","RT2860","XiaoMiRouter").label());
    }

    @Test public void modeloCompletoComFabricanteRepetido() {
        assertEquals("ZTE · ZXHN F6645P",real("ZTE Corporation","ZTE ZXHN F6645P","F6645P","CPE").label());
        assertEquals("Sagemcom · F@ST3896",real("Sagemcom Broadband SAS","Sagemcom F@ST3896","","").label());
    }

    @Test public void fabricantePelaConsultaDoMac() {
        assertEquals("KAON",WpsInfo.shortMaker("KAON GROUP Co., Ltd."));
        assertEquals("ZTE",WpsInfo.shortMaker("zte corporation"));
        assertEquals("Xiaomi",WpsInfo.shortMaker("xiaomi"));
        assertEquals("Sagemcom",WpsInfo.shortMaker("Sagemcom Broadband SAS"));
    }

    @Test public void wpsDivididoEmDoisElementos() {
        byte[] full=wps(tlv(0x1021,"ZTE Corporation"),tlv(0x1023,"Z1320"));
        byte[] a=Arrays.copyOfRange(full,0,12), b=new byte[4+full.length-12];
        b[0]=0x00; b[1]=0x50; b[2]=(byte)0xF2; b[3]=0x04; System.arraycopy(full,12,b,4,full.length-12);
        assertEquals("ZTE · Z1320",WpsInfo.parse(List.of(a,b)).label());
    }

    @Test public void semWpsOuCortado() {
        assertNull(WpsInfo.parse(List.of(new byte[]{0x00,0x10,0x18,0x02,0x01})));      // outro elemento (Broadcom)
        assertEquals("",WpsInfo.parse(List.of(wps(new byte[]{0x10,0x21,0x00,0x40,'Z'}))).label()); // tamanho maior que o dado
    }
}
