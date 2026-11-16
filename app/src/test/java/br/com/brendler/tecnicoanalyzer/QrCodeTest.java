package br.com.brendler.tecnicoanalyzer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import org.junit.Test;

/** O QR mostrado ao cliente tem de decodificar exatamente a URL publicada. */
public class QrCodeTest {

    private String decode(BitMatrix matrix) throws Exception {
        int size=matrix.getWidth();
        int[] pixels=QrCode.pixels(matrix,0xFF000000,0xFFFFFFFF);
        BinaryBitmap bitmap=new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(size,size,pixels)));
        Result result=new QRCodeReader().decode(bitmap);
        return result.getText();
    }

    @Test public void clientUrlRoundTrip() throws Exception {
        String url="https://tecnico-analyzer.pages.dev/";
        assertEquals(url,QrCode.CLIENT_CHECK_URL);
        assertEquals(url,decode(QrCode.matrix(QrCode.CLIENT_CHECK_URL,240)));
    }

    @Test public void keepsRequestedSizeAndQuietZone() throws Exception {
        BitMatrix matrix=QrCode.matrix(QrCode.CLIENT_CHECK_URL,240);
        assertEquals(240,matrix.getWidth());
        assertEquals(240,matrix.getHeight());
        // Margem de 1 módulo: a borda superior esquerda tem de estar clara.
        assertTrue("borda superior deveria estar clara",!matrix.get(0,0));
        assertNotNull(QrCode.pixels(matrix,0xFF000000,0xFFFFFFFF));
    }

    @Test(expected=IllegalArgumentException.class) public void rejectsEmptyContent() throws Exception {
        QrCode.matrix("",120);
    }
}
