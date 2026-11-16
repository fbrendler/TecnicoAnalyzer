package br.com.brendler.tecnicoanalyzer;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Map;

/**
 * QR code do diagnóstico do cliente. Sem dependências do Android: o Bitmap é montado na tela,
 * e esta parte pura é coberta por teste (codifica e decodifica a URL de volta).
 */
public final class QrCode {
    /** Página que o cliente abre no navegador dele (diagnóstico do aparelho, sem instalar nada). */
    public static final String CLIENT_CHECK_URL="https://tecnico-analyzer.pages.dev/";

    private QrCode() { }

    /**
     * @param sizePx lado em pixels; a matriz já inclui a margem branca (1 módulo) exigida pela leitura.
     */
    public static BitMatrix matrix(String content,int sizePx) throws Exception {
        if(content==null||content.isEmpty()) throw new IllegalArgumentException("conteúdo vazio");
        Map<EncodeHintType,Object> hints=new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.CHARACTER_SET,"UTF-8");
        hints.put(EncodeHintType.MARGIN,1);
        return new QRCodeWriter().encode(content,BarcodeFormat.QR_CODE,sizePx,sizePx,hints);
    }

    /** ARGB: {@code dark} nos módulos escuros e {@code light} no fundo. */
    public static int[] pixels(BitMatrix matrix,int dark,int light) {
        int width=matrix.getWidth(), height=matrix.getHeight();
        int[] out=new int[width*height];
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) out[y*width+x]=matrix.get(x,y)?dark:light;
        return out;
    }
}
