package br.com.brendler.tecnicoanalyzer;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.*;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.*;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Native experimental field toolkit. No generated or simulated network readings. */
public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    // Executores separados: a varredura da LAN (dezenas de segundos) não pode atrasar IP público, ping ou testes.
    private final ExecutorService scanWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService images = Executors.newSingleThreadExecutor();
    private final ExecutorService probes = Executors.newFixedThreadPool(16);
    private final ExecutorService vendorWorker = Executors.newSingleThreadExecutor();
    private final Map<String,String> vendorCache = new ConcurrentHashMap<>();
    private final Set<String> vendorPending = ConcurrentHashMap.newKeySet();
    private final Map<String,Long> vendorFailedAt = new ConcurrentHashMap<>();
    private long lastVendorRequestAt = 0;
    private final Set<java.lang.Process> processes = ConcurrentHashMap.newKeySet();
    private final StringBuilder report = new StringBuilder();
    private ConnectivityManager cm;
    private WifiManager wm;
    private LinearLayout page, body, deviceList;
    // Band steering: resumo na aba Wi-Fi; o diagnóstico completo é a tela em Testes.
    private TextView bandSteeringSummary;
    private Runnable bandSummaryTicker;
    private TextView result, publicIpv4Value, publicIpv6Value, deviceCount;
    private androidx.swiperefreshlayout.widget.SwipeRefreshLayout pullRefresh;
    private boolean deviceScanRunning=false;
    private boolean deviceDetail=false;
    private DeviceEntry selectedDevice;
    // Identificação (NetBIOS/UPnP/Bonjour) da última varredura, por IP.
    private final Map<String,DeviceInfo> deviceInfo = new ConcurrentHashMap<>();
    private String lastScanOutput;
    private boolean identifyingDevices=false;
    private TextView deviceVendorValue;
    private TextView deviceBonjourResults, devicePortResults;
    private NsdManager nsdManager;
    private NsdManager.DiscoveryListener activeBonjourListener;
    private int bonjourToken=0;
    private final Set<String> bonjourFound=ConcurrentHashMap.newKeySet();
    private int publicAddressRequest = 0;
    private int selectedWifiBand = 0;
    private boolean wifiDetail = false;
    private boolean wifiStandardsExpanded = true;
    // Busca Wi-Fi: nova varredura ao entrar na aba e a cada 35 s enquanto ela estiver visível
    // (o Android permite 4 buscas a cada 2 min por app em primeiro plano).
    private static final long WIFI_RESCAN_MS = 35_000;
    private long lastWifiScanRequestMs = 0; // SystemClock.elapsedRealtime() do último startScan
    private boolean quietWifiScan = false;  // busca automática: sem avisos na tela
    private boolean activityResumed = false;
    private Runnable wifiRescanTicker;
    private ScrollView pageScroll;
    /** Textos com o RSSI do AP conectado, atualizados ao vivo pelo WifiInfo (a lista da varredura envelhece). */
    private final List<TextView> liveRssiViews = new ArrayList<>();
    private String liveRssiBssid;
    private int latencyRequest = 0;
    private List<ScanResult> wifiNetworks = new ArrayList<>();
    private Uri photo;
    private String photoPath;
    /** Modo da foto em andamento: texto livre, QR Code Wi-Fi ou etiqueta do roteador. */
    private int photoMode;
    private static final int MODE_TEXT=0, MODE_QR=1, MODE_LABEL=2;
    private BroadcastReceiver scanReceiver;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable scanTimeout;
    private int tab = 0;
    private boolean busy = false;
    // Tema: claro/escuro escolhido pelo usuário (padrão: segue o sistema).
    private Palette c = Palette.dark();
    private SharedPreferences prefs;
    private LinearLayout infoGroup;
    private static final String REPORT_FILE = "report.txt";
    private static final int PICK_TEXT = 11, PICK_QR = 12, PHOTO = 13, SAVE_WIFI = 14, PICK_LABEL = 15;
    interface Job { String run() throws Exception; }
    private static final class DeviceEntry {
        final String address, evidence;
        DeviceEntry(String address,String evidence) { this.address=address; this.evidence=evidence; }
    }

    @Override public void onCreate(Bundle state) {
        prefs = getSharedPreferences("ui", MODE_PRIVATE);
        c = resolvePalette();
        setTheme(c.dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(state);
        cm = getSystemService(ConnectivityManager.class);
        wm = (WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
        int startTab=10;
        if (state != null) {
            photo = state.getParcelable("photo"); photoPath = state.getString("photoPath"); photoMode = state.getInt("mode", MODE_TEXT);
            startTab = state.getInt("tab", 0);
            report.append(loadReport());
        } else {
            // Nova sessão: relatório e capturas da sessão anterior são descartados.
            deleteFile(REPORT_FILE); clearCaptures();
        }
        // Mesmo comportamento edge-to-edge em Android 11–14 e 15+; os insets são aplicados em show().
        getWindow().setDecorFitsSystemWindows(false);
        if(state==null) {
            purgeOldLabelPhotos();
            deleteRecursive(new File(getCacheDir(),"updates")); // APK de atualização já instalado ou abandonado
            // App "Teste" (build debug, pacote .teste) não se atualiza pela release: o APK publicado é outro pacote.
            if(!getPackageName().endsWith(".teste")) handler.postDelayed(()->checkForUpdate(false),2500);
        }
        show(startTab);
        // Só depois de setContentView (em show) a janela tem DecorView; antes disso getInsetsController() lança NPE.
        applySystemBars();
    }

    // ---------- Tema e componentes visuais ----------

    private Palette resolvePalette() {
        String mode=prefs.getString("theme","system");
        boolean systemDark=(getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;
        return mode.equals("dark")||(mode.equals("system")&&systemDark)?Palette.dark():Palette.light();
    }
    private void toggleTheme() {
        if(busy) { Toast.makeText(this,"Aguarde o teste atual terminar.",Toast.LENGTH_SHORT).show(); return; }
        c=c.dark?Palette.light():Palette.dark();
        prefs.edit().putString("theme",c.dark?"dark":"light").apply();
        setTheme(c.dark?android.R.style.Theme_Material_NoActionBar:android.R.style.Theme_Material_Light_NoActionBar);
        show(tab);
        applySystemBars();
    }
    private void applySystemBars() {
        getWindow().setStatusBarColor(c.bg);
        getWindow().setNavigationBarColor(c.bg);
        WindowInsetsController bars=getWindow().getInsetsController();
        int lightBars=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if(bars!=null) bars.setSystemBarsAppearance(c.dark?0:lightBars,lightBars);
    }
    /** Fundo arredondado com efeito de toque (ripple). fill/stroke TRANSPARENT = só o ripple. */
    private android.graphics.drawable.Drawable pressable(int fill,int stroke,int radius) {
        return pressable(fill,stroke,radius,dp(1));
    }
    private android.graphics.drawable.Drawable pressable(int fill,int stroke,int radius,int strokeWidth) {
        android.graphics.drawable.GradientDrawable mask=new android.graphics.drawable.GradientDrawable();
        mask.setColor(Color.WHITE); mask.setCornerRadius(radius);
        android.graphics.drawable.Drawable content=fill==Color.TRANSPARENT&&stroke==Color.TRANSPARENT?null:roundRect(fill,radius,stroke,strokeWidth);
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(c.ripple),content,mask);
    }
    private void styleButton(Button b,boolean primary) {
        b.setAllCaps(false); b.setStateListAnimator(null); b.setElevation(0);
        // Celular: fonte e respiro menores para três botões caberem na mesma linha.
        boolean compact=getResources().getConfiguration().screenWidthDp<600;
        b.setTextSize(compact?13:15); b.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));
        b.setTextColor(c.text);
        b.setBackground(pressable(c.surface,c.border,dp(12)));
        b.setMinHeight(dp(compact?44:50)); b.setMinimumHeight(dp(compact?44:50));
        b.setPadding(dp(compact?8:16),dp(6),dp(compact?8:16),dp(6));
    }
    /** Destaca a ação principal da tela (contorno vermelho, sem preenchimento). */
    private Button primary(Button b) { styleButton(b,true); return b; }
    private void addHeader(int index) {
        LinearLayout header=new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL); header.setPadding(0,dp(2),0,dp(6));
        android.widget.ImageView logo=new android.widget.ImageView(this); logo.setImageResource(R.drawable.app_logo);
        logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        logo.setContentDescription("Sobre o Técnico Analyzer"); logo.setOnClickListener(v->show(5));
        header.addView(logo,new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout brand=new LinearLayout(this); brand.setOrientation(LinearLayout.VERTICAL); brand.setPadding(dp(10),0,dp(8),0);
        brand.setOnClickListener(v->show(10));
        TextView appName=text("Técnico Analyzer",19); appName.setTypeface(null,android.graphics.Typeface.BOLD); appName.setPadding(0,0,0,0);
        String appVersion="";
        try { appVersion=getPackageManager().getPackageInfo(getPackageName(),0).versionName; }
        catch(PackageManager.NameNotFoundException ignored) { }
        TextView tagline=text("Ferramentas de campo • v"+appVersion,12); tagline.setTextColor(c.textMuted); tagline.setPadding(0,0,0,0);
        brand.addView(appName); brand.addView(tagline);
        header.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        if(index!=10) {
            Button menuButton=compactButton("☰ Menu",()->show(10));
            menuButton.setContentDescription("Abrir menu de ferramentas");
            header.addView(menuButton);
        }
        TextView themeToggle=text(c.dark?"☾  Escuro":"☀  Claro",12);
        themeToggle.setTypeface(null,android.graphics.Typeface.BOLD); themeToggle.setTextColor(c.textSecondary);
        themeToggle.setPadding(dp(12),dp(7),dp(12),dp(7)); themeToggle.setBackground(pressable(c.surfaceAlt,c.border,dp(18)));
        themeToggle.setContentDescription("Alternar tema claro ou escuro");
        themeToggle.setOnClickListener(v->toggleTheme());
        header.addView(themeToggle);
        page.addView(header);
        String[] titles={"Informações","Wi-Fi","Testes de rede","Varredura","Câmera","Sobre","Calculadora HFC","Configuração do roteador","Teste de velocidade","Sinal por cômodo","Menu de ferramentas","VoIP","Calculadora G-PON","Calculadoras"};
        String[] subtitles={"Aparelho, conexão ativa e relatório","Espectro, canais e fatores de velocidade","Latência, ping, traceroute, portas TCP/UDP e tráfego","Dispositivos na rede local","Etiqueta do roteador, QR Code Wi-Fi e texto","Versão, novidades e privacidade","RG6 / RG11 · Divisores · DCs","Página de acesso com login da etiqueta","Brasil Banda Larga · medidor oficial (EAQ/Anatel)","Medições de Wi-Fi em cada ponto do imóvel","Escolha uma área para continuar","Consulta de número · ABR Telecom","Da NAP/DIO à ONT no cliente · 1490 nm","Escolha a tecnologia"};
        TextView title=text(titles[index],26); title.setTypeface(null,android.graphics.Typeface.BOLD); title.setPadding(0,dp(8),0,0);
        TextView subtitle=text(subtitles[index],13); subtitle.setTextColor(c.textSecondary); subtitle.setPadding(0,0,0,dp(8));
        if(index==0||index==1) {
            // Atalho compacto alinhado ao título (Início e Wi-Fi), sem empurrar o subtítulo.
            LinearLayout titleRow=new LinearLayout(this); titleRow.setGravity(Gravity.CENTER_VERTICAL);
            titleRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            titleRow.addView(compactButton("Ajustes de Wi-Fi",()->startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS))));
            page.addView(titleRow);
        } else {
            page.addView(title);
        }
        page.addView(subtitle);
    }
    /** A navegação principal fica na tela de menus; nas telas internas há um atalho no cabeçalho. */
    private void addBottomNav(int index) { }

    /** Tela inicial de navegação: cada cartão abre uma área completa do aplicativo. */
    private void addMenuHome() {
        TextView intro=text("O que você precisa fazer?",20);
        intro.setTypeface(null,android.graphics.Typeface.BOLD);
        intro.setPadding(dp(2),dp(8),0,dp(4));
        body.addView(intro);
        TextView hint=text("Selecione uma ferramenta para ver as informações e opções.",14);
        hint.setTextColor(c.textSecondary);
        hint.setPadding(dp(2),0,0,dp(16));
        body.addView(hint);

        addNavCards(new String[][]{
            {"⌂","Informações","Aparelho, conexão e relatório", "0"},
            {"◉","Wi-Fi","Sinal, canais e espectro", "1"},
            {"↗","Testes","Ping, rota, portas e velocidade", "2"},
            {"⌕","Varredura","Dispositivos da rede local", "3"},
            {"▣","Câmera","Etiqueta, QR Code e texto", "4"},
            {"＋","Calculadoras","HFC e G-PON", "13"},
            {"\u260F\uFE0E","VoIP","Consulta de número · ABR Telecom", "11"}
        });
    }
    /** Tela Calculadoras: o técnico escolhe a tecnologia (HFC ou G-PON). */
    private void addCalculatorsHome() {
        TextView hint=text("Selecione a calculadora. As duas funcionam sem internet.",14);
        hint.setTextColor(c.textSecondary);
        hint.setPadding(dp(2),dp(4),0,dp(16));
        body.addView(hint);
        addNavCards(new String[][]{
            {"≋","Calculadora HFC","RG6 / RG11 · Divisores · DCs", "6"},
            {"◎","Calculadora G-PON","NAP/DIO → ONT · Passivos ópticos", "12"}
        });
    }
    /** Grade de cartões de navegação (menu principal e Calculadoras). */
    private void addNavCards(String[][] items) {
        int widthDp=getResources().getConfiguration().screenWidthDp;
        int columns=widthDp>=900?3:widthDp>=600?2:1;
        android.widget.GridLayout grid=new android.widget.GridLayout(this);
        grid.setColumnCount(columns);
        grid.setUseDefaultMargins(false);
        for(int i=0;i<items.length;i++) {
            final int targetTab=Integer.parseInt(items[i][3]);
            LinearLayout card=new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            // Sem altura fixa: título 17sp + subtítulo 13sp + padding do texto passavam de 92dp
            // e o LinearLayout espremia o subtítulo, cortando as letras na base.
            card.setPadding(dp(14),dp(12),dp(12),dp(12));
            card.setMinimumHeight(dp(84));
            card.setBackground(pressable(c.surface,c.border,dp(18)));
            card.setClickable(true);
            card.setFocusable(true);
            TextView icon=text(items[i][0],24);
            icon.setTextColor(c.accent);
            icon.setGravity(Gravity.CENTER);
            card.addView(icon,new LinearLayout.LayoutParams(dp(44),dp(44)));
            LinearLayout labels=new LinearLayout(this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(12),0,0,0);
            TextView title=text(items[i][1],16);
            title.setTypeface(null,android.graphics.Typeface.BOLD);
            title.setMaxLines(1);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView detail=text(items[i][2],12);
            detail.setTextColor(c.textSecondary);
            detail.setMaxLines(2);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            labels.addView(title,new LinearLayout.LayoutParams(-1,-2));
            labels.addView(detail,new LinearLayout.LayoutParams(-1,-2));
            card.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
            TextView arrow=text("›",24);
            arrow.setTextColor(c.textMuted);
            card.addView(arrow,new LinearLayout.LayoutParams(-2,-2));
            card.setOnClickListener(v->show(targetTab));
            android.widget.GridLayout.LayoutParams lp=new android.widget.GridLayout.LayoutParams();
            lp.width=0;
            lp.height=android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.columnSpec=android.widget.GridLayout.spec(i%columns,1f);
            lp.setMargins(dp(4),dp(4),dp(4),dp(6));
            grid.addView(card,lp);
        }
        body.addView(grid,new LinearLayout.LayoutParams(-1,-2));
    }

    // ---------- Speedtest (app oficial da Ookla) ----------

    private static final String SPEEDTEST_PACKAGE="org.zwanoo.android.speedtest";
    /** Portas testadas na varredura TCP/UDP; o gerador de tráfego usa a 8080. */
    private static final String PORTAS_PADRAO="22,53,80,443,445,554,8080,8443";
    /** Abre o app Speedtest se instalado (visível via <queries> no manifesto); senão oferece instalar ou usar o site. */
    private void openSpeedtest() {
        Intent launch=getPackageManager().getLaunchIntentForPackage(SPEEDTEST_PACKAGE);
        if(launch!=null) { startActivity(launch); return; }
        new AlertDialog.Builder(this)
            .setTitle("App Speedtest não encontrado")
            .setMessage("Instale o Speedtest by Ookla para escolher um servidor Claro (Fibra ou Móvel), ou faça o teste no navegador.")
            .setPositiveButton("Instalar",(d,w)->openExternal("market://details?id="+SPEEDTEST_PACKAGE,"https://play.google.com/store/apps/details?id="+SPEEDTEST_PACKAGE))
            .setNegativeButton("Abrir no navegador",(d,w)->openExternal("https://www.speedtest.net/",null))
            .setNeutralButton("Cancelar",null)
            .show();
    }
    private void openExternal(String uri,String fallback) {
        try { startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(uri))); }
        catch(ActivityNotFoundException e) {
            if(fallback!=null) openExternal(fallback,null);
            else Toast.makeText(this,"Nenhum app disponível para abrir o link.",Toast.LENGTH_LONG).show();
        }
    }

    // ---------- Atualização (release pública no GitHub) ----------

    private static final long UPDATE_SNOOZE_MS=24L*60*60*1000;
    private boolean updateCheckRunning=false;
    /** APK baixado esperando o técnico liberar "instalar apps desta fonte" nas configurações. */
    private File pendingUpdateApk;

    private String installedVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(),0).versionName; }
        catch(PackageManager.NameNotFoundException e) { return ""; }
    }
    private static void deleteRecursive(File f) {
        File[] children=f.listFiles();
        if(children!=null) for(File child:children) deleteRecursive(child);
        f.delete();
    }

    /** @param manual true = botão em Sobre: avisa também quando já está atualizado ou sem internet. */
    private void checkForUpdate(boolean manual) {
        if(updateCheckRunning||isDestroyed()) return;
        updateCheckRunning=true;
        if(manual) Toast.makeText(this,"Verificando atualização…",Toast.LENGTH_SHORT).show();
        new Thread(()-> {
            String tag="", notes="", apkUrl=""; long apkSize=0; boolean failed=false;
            try {
                JSONObject release=new JSONObject(fetch(AppUpdate.LATEST_RELEASE_API));
                tag=release.optString("tag_name"); notes=release.optString("body");
                org.json.JSONArray assets=release.optJSONArray("assets");
                for(int i=0;assets!=null&&i<assets.length();i++) {
                    JSONObject asset=assets.getJSONObject(i);
                    if(AppUpdate.APK_ASSET.equals(asset.optString("name"))) { apkUrl=asset.optString("browser_download_url"); apkSize=asset.optLong("size"); }
                }
            } catch(Exception e) { failed=true; }
            final String t=tag, n=notes, url=apkUrl; final long size=apkSize; final boolean error=failed;
            runOnUiThread(()-> {
                updateCheckRunning=false;
                if(isDestroyed()) return;
                String local=installedVersion(), remote=AppUpdate.versionFromTag(t);
                if(error||remote.isEmpty()) {
                    if(manual) Toast.makeText(this,"Não foi possível verificar. Confira a conexão com a internet.",Toast.LENGTH_LONG).show();
                    return;
                }
                if(!AppUpdate.isNewer(remote,local)) {
                    if(manual) Toast.makeText(this,"Você já está na versão mais recente ("+local+").",Toast.LENGTH_LONG).show();
                    return;
                }
                boolean snoozed=t.equals(prefs.getString("updateLaterTag",""))
                    &&System.currentTimeMillis()-prefs.getLong("updateLaterAt",0)<UPDATE_SNOOZE_MS;
                if(!manual&&snoozed) return;
                showUpdateDialog(t,remote,local,n,url,size);
            });
        }).start();
    }
    private void showUpdateDialog(String tag,String remote,String local,String notes,String apkUrl,long apkSize) {
        String text="Versão "+remote+" disponível (instalada: "+local+").";
        String plain=AppUpdate.plainNotes(notes,700);
        if(!plain.isEmpty()) text+="\n\n"+plain;
        if(apkSize>0) text+=String.format(Locale.ROOT,"\n\nDownload: %.0f MB",apkSize/1048576.0);
        Runnable later=()->prefs.edit().putString("updateLaterTag",tag).putLong("updateLaterAt",System.currentTimeMillis()).apply();
        new AlertDialog.Builder(this).setTitle("Atualização disponível").setMessage(text)
            .setPositiveButton("Atualizar",(d,w)-> {
                if(apkUrl.isEmpty()) openExternal(AppUpdate.DOWNLOAD_PAGE,null); else downloadUpdate(apkUrl,apkSize,remote);
            })
            .setNegativeButton("Depois",(d,w)->later.run())
            .setOnCancelListener(d->later.run())
            .show();
    }
    private void downloadUpdate(String url,long expectedSize,String version) {
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(24),dp(12),dp(24),0);
        TextView status=text("Baixando versão "+version+"…",14);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100); bar.setIndeterminate(expectedSize<=0);
        box.addView(status); box.addView(bar,new LinearLayout.LayoutParams(-1,-2));
        final boolean[] cancelled={false};
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Atualizando").setView(box).setCancelable(false)
            .setNegativeButton("Cancelar",(d,w)->cancelled[0]=true).show();
        new Thread(()-> {
            File dir=new File(getCacheDir(),"updates"); dir.mkdirs();
            File part=new File(dir,"download.part"), apk=new File(dir,AppUpdate.APK_ASSET);
            String error=null;
            try {
                HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(20000); c.setInstanceFollowRedirects(true); // GitHub redireciona para o servidor de arquivos
                try {
                    if(c.getResponseCode()!=200) throw new IOException("HTTP "+c.getResponseCode());
                    long total=expectedSize>0?expectedSize:c.getContentLengthLong();
                    try(InputStream in=c.getInputStream(); OutputStream out=new FileOutputStream(part)) {
                        byte[] buf=new byte[65536]; long done=0; int len, lastPct=-1;
                        while((len=in.read(buf))!=-1) {
                            if(cancelled[0]) throw new InterruptedIOException();
                            out.write(buf,0,len); done+=len;
                            int pct=total>0?(int)(done*100/total):-1;
                            if(pct!=lastPct) {
                                lastPct=pct; final long d=done;
                                runOnUiThread(()-> { bar.setProgress(pct); status.setText(String.format(Locale.ROOT,"Baixando versão %s… %.1f de %.1f MB",version,d/1048576.0,total/1048576.0)); });
                            }
                        }
                        if(expectedSize>0&&done!=expectedSize) throw new IOException("download incompleto");
                    }
                } finally { c.disconnect(); }
                apk.delete();
                if(!part.renameTo(apk)) throw new IOException("não foi possível salvar o arquivo");
                error=updateApkProblem(apk);
            } catch(InterruptedIOException e) { error=""; }
            catch(Exception e) { error="Falha no download ("+e.getMessage()+"). Confira a internet e tente de novo."; }
            part.delete();
            if(error!=null) apk.delete();
            final String problem=error;
            runOnUiThread(()-> {
                dialog.dismiss();
                if(isDestroyed()||"".equals(problem)) return;
                if(problem==null) { installUpdate(apk); return; }
                new AlertDialog.Builder(this).setTitle("Não foi possível atualizar").setMessage(problem)
                    .setPositiveButton("Página de download",(d,w)->openExternal(AppUpdate.DOWNLOAD_PAGE,null))
                    .setNegativeButton("Fechar",null).show();
            });
        }).start();
    }
    /** Confere o APK antes de chamar o instalador: mesmo app, versão maior e mesma assinatura. null = pode instalar. */
    private String updateApkProblem(File apk) {
        PackageManager pm=getPackageManager();
        android.content.pm.PackageInfo next=pm.getPackageArchiveInfo(apk.getPath(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(next==null) return "O arquivo baixado não é um APK válido.";
        if(!getPackageName().equals(next.packageName)) return "O arquivo baixado é de outro app.";
        try {
            android.content.pm.PackageInfo current=pm.getPackageInfo(getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
            if(next.getLongVersionCode()<=current.getLongVersionCode()) return "O arquivo baixado não é mais novo que a versão instalada.";
            if(current.signingInfo!=null&&next.signingInfo!=null&&!signers(current).equals(signers(next)))
                return "A versão instalada é de teste (assinatura diferente da publicada), então o Android não deixa atualizar por cima. "
                    +"Desinstale o app e instale pela página de download.";
        } catch(PackageManager.NameNotFoundException ignored) { }
        return null;
    }
    private static Set<String> signers(android.content.pm.PackageInfo info) {
        Set<String> out=new HashSet<>();
        for(android.content.pm.Signature s:info.signingInfo.getApkContentsSigners()) out.add(s.toCharsString());
        return out;
    }
    private void installUpdate(File apk) {
        if(!getPackageManager().canRequestPackageInstalls()) {
            pendingUpdateApk=apk;
            new AlertDialog.Builder(this).setTitle("Permitir instalação")
                .setMessage("Só na primeira vez: o Android pede autorização para o Técnico Analyzer instalar a atualização.\n\nAtive \"Permitir desta fonte\" e volte para o app.")
                .setPositiveButton("Abrir configuração",(d,w)-> {
                    try { startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName()))); }
                    catch(ActivityNotFoundException e) { pendingUpdateApk=null; openExternal(AppUpdate.DOWNLOAD_PAGE,null); }
                })
                .setNegativeButton("Cancelar",(d,w)->pendingUpdateApk=null).show();
            return;
        }
        pendingUpdateApk=null;
        Uri uri=FileProvider.getUriForFile(this,getPackageName()+".files",apk);
        Intent install=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(install); }
        catch(ActivityNotFoundException e) { openExternal(AppUpdate.DOWNLOAD_PAGE,null); }
    }

    // ---------- Sobre ----------

    /** Histórico mostrado na tela Sobre. A cada alteração: nova entrada no topo e versão +0.01 no build.gradle. */
    private static final String[][] CHANGELOG = {
        {"0.60",
            "RSSI na câmera (AR) com ARCore: etiquetas de sinal (ícone Wi-Fi, dBm em destaque e latência até o gateway em ms), nas cores verde/amarelo/vermelho, "
            +"ficam ancoradas no local real da medição e encolhem com a distância, como objetos de verdade. Com o modo Auto, o app solta uma etiqueta a cada 2 m "
            +"percorrido; o botão Fixar ponto marca um lugar manualmente. A leitura atual aparece grande no canto da tela. "
            +"Se o aparelho não tem ARCore, abre o modo anterior por giroscópio."},
        {"0.59",
            "Informações: o nome comercial do aparelho agora é localizado também para modelos recentes (ex.: SM-S938B vira Samsung Galaxy S25 Ultra). "
            +"Quando o sistema não informa o nome, o app usa uma tabela embutida e, se o modelo ainda for desconhecido, consulta a lista de aparelhos do Google Play "
            +"(uma vez, com Wi-Fi, guardando o resultado)."},
        {"0.58",
            "Calculadora HFC atualizada para a versão 0.34: o alerta de \"possível sinal desalinhado\" agora usa a faixa de TX do TAP de 36 a 43 dBmV "
            +"(antes 37 a 44), tanto no TX calculado quanto no TX medido."},
        {"0.57",
            "Wi-Fi: o sinal (RSSI) das redes próximas não fica mais parado. Antes, só a primeira entrada na aba buscava redes; "
            +"ao voltar para ela a lista mostrava o cache antigo do Android até fechar e abrir o app.\n"
            +"A aba Wi-Fi busca de novo ao entrar e a cada 35 s enquanto estiver aberta (limite do Android: 4 buscas a cada 2 min), sem perder a rolagem.\n"
            +"O rádio em que o celular está conectado mostra o sinal ao vivo, atualizado a cada 2 s.\n"
            +"Rádios com leitura antiga mostram há quanto tempo foi a medição."},
        {"0.56",
            "O botão \"Calculadora HFC\" do menu passa a se chamar \"Calculadoras\": dentro dele o técnico escolhe HFC ou G-PON.\n"
            +"Nova Calculadora G-PON (da NAP/DIO à ONT, 1490 nm): potência na origem, distância da fibra, divisor 1:2, cordões, conectores e PTO, "
            +"com a faixa estimada de RX na ONT e a comparação com as faixas de referência. Funciona sem internet, no layout de celular, igual à HFC.\n"
            +"Voltar de uma calculadora retorna à tela Calculadoras."},
        {"0.55",
            "VoIP na parte de baixo do menu: atalho para a consulta pública de numeração da ABR Telecom "
            +"(consultanumero.abrtelecom.com.br), que mostra a operadora atual do número e se ele foi portado. "
            +"O site abre no navegador e recebe o número digitado lá — o app não envia dados."},
        {"0.54",
            "Informações: cartão \"Verifique o celular do cliente\" com QR code que abre tecnico-analyzer.pages.dev — o cliente aponta a câmera e vê a ficha do aparelho dele no navegador, sem instalar nada. O QR é gerado no próprio celular (funciona sem internet) e o link também pode ser compartilhado."},
        {"0.53",
            "Menu de ferramentas: os cartões deixam de ter altura fixa. O texto de apoio aparecia cortado na base em telas com densidade alta (como o POCO X5 Pro); agora o cartão cresce conforme o conteúdo."},
        {"0.52",
            "Navegação renovada: a barra inferior compacta saiu. O app inicia em um menu de ferramentas com cartões maiores; cada área abre seu conteúdo e oferece retorno ao menu. A grade se organiza em uma coluna no celular e em mais colunas em telas largas."},
        {"0.51",
            "Correção: a aba Testes não fecha mais ao montar a tela; o botão Visual Trace era adicionado duas vezes à hierarquia."},
        {"0.50",
            "Testes: Visual Trace com traceroute visual IPv4/IPv6, até 30 saltos, cancelamento e exportação. Mapa aproximado opcional de até 10 saltos públicos; a lista continua disponível quando roteadores não respondem.\n"
            + "O mapa só consulta ipwho.is quando ativado; usa Leaflet e OpenStreetMap. A localização é aproximada e não representa o caminho físico."},
        {"0.49",
            "RSSI na câmera (AR) funciona em retrato: a projeção considera o giro da câmera e a legenda se posiciona acima dos botões; os botões viraram duas linhas de dois para caber no celular.\n"
            + "A tela acompanha a rotação do aparelho sem perder os pontos fixados."},
        {"0.48",
            "Band steering saiu da aba Wi-Fi: agora é uma tela em Testes, com 2,4/5 GHz lado a lado (canal, largura e BSSID), veredito colorido, teste guiado de caminhada com hora e níveis da troca, e atalho para os ajustes de Wi-Fi.\n"
            + "Na aba Wi-Fi ficou só uma linha compacta (2,4 e 5 GHz do SSID conectado) que abre a tela ao toque.\n"
            + "Atalho Ajustes de Wi-Fi no cabeçalho das abas Início e Wi-Fi; filtros de banda em uma linha só, com rolagem lateral quando não couberem."},
        {"0.47",
            "Speedtest CLI Android: Florianópolis passa a ter três servidores na lista — Claro Fibra - FLN (16338), Claro Móvel - FLN2 (21732) e PoP-SC/RNP (1201)."},
        {"0.46",
            "Wi-Fi: painel Band steering compara 2,4 GHz e 5 GHz do mesmo SSID, mostra em qual banda você está, o delta em dB e um veredito (ex.: \"a rede não está te movendo\").\n"
            + "Histórico das trocas de banda da sessão, com horário e sinal, para anexar ao relatório do atendimento."},
        {"0.45",
            "Testes: botão \"Speedtest CLI Android\" mede latência, download e upload contra o servidor Claro da cidade, sem abrir o app da Ookla.\n"
            + "Escolha a cidade na lista (30 servidores Claro) ou use a localização do aparelho; resultado no formato JSON do Speedtest CLI, com botão para copiar.\n"
            + "Testes: varredura TCP/UDP em paralelo (aberta/fechada/sem resposta, serviço e banner) e gerador de tráfego por porta; saiu o texto inicial do resultado.\n"
            + "Medidor em Java usando os mesmos servidores do Speedtest (o binário do CLI não roda em processo de app: o Android bloqueia por seccomp). Cada etapa termina assim que a velocidade estabiliza (3 a 10 s), gastando menos dados, e o ping reaproveita a conexão."},
        {"0.44",
            "Testes: teste de velocidade Brasil Banda Larga (medidor oficial EAQ/Anatel) dentro do app, ao lado do Speedtest (Ookla).\n"
            + "Varredura · Sinal por cômodo: leitura ao vivo do Wi-Fi conectado (sinal, PHY ↓/↑, banda, canal e ponto de acesso); adicione cada cômodo para registrar sinal (média de 3 s), velocidade PHY e latência ao gateway, com gráfico do percurso e lista; tudo vai para o relatório."},
        {"0.43",
            "Testes · Latência de Rede: seletor IPv4 | IPv6 (mede só pela versão escolhida, sem cair para a outra) e o IP medido de cada destino; gateway IPv6 (fe80::) medido pela interface.\n"
            + "Testes · PING -t: ping contínuo ao lado do Ping de 4 pacotes, 1 pacote por segundo até tocar em Parar, com enviados, recebidos, perda e tempos mín/méd/máx; para sozinho ao sair da aba ou do app e o resumo vai para o relatório.\n"
            + "Versão de teste instala como app separado (\"Técnico Analyzer Teste\"), sem substituir o app oficial."},
        {"0.42",
            "Wi-Fi: rádios de cada equipamento lado a lado (2,4 GHz | 5 GHz), com banda e sinal em destaque, canal e largura e BSSID; fontes maiores.\n"
            + "Fabricante pelo MAC: se a consulta falhar (internet instável ou limite do serviço), o app tenta de novo em vez de mostrar \"não identificado\" até ser fechado.\n"
            + "Aba \"Calculadora HFC\" com o nome completo."},
        {"0.41",
            "Suporte a padrões Wi-Fi: a linha do Wi-Fi 7 volta a mostrar as faixas do padrão (2,4/5/6 GHz).\n"
            + "Início mais compacto: nome comercial do aparelho com link para a ficha técnica e dados em duas colunas; rede ativa no título; IPv4 e IPv6 agrupados em duas colunas; nome da rede sem aspas.\n"
            + "Wi-Fi: cada rede tem uma cor fixa, igual no espectro e na faixa do cartão; dentro da rede, os equipamentos (ex.: modem e mesh) aparecem separados, com fabricante e modelo anunciados pelo roteador (WPS) ou o fabricante pelo MAC.\n"
            + "Detalhes da rede conectada em 4 linhas: rádio (banda, canal, frequência), enlace (segurança resumida como WPA2 (AES), largura, sinal), padrão com BSSID e PHY ↓/↑.\n"
            + "Atualização: ao abrir, o app avisa quando há versão nova publicada e, em Atualizar, baixa e abre a instalação (também em Sobre › Verificar atualização)."},
        {"0.40",
            "Girar o aparelho (ou usar tela dividida) não recria mais a tela: a página do roteador, a calculadora HFC preenchida e a última etiqueta lida continuam abertas.\n"
            + "Suporte a padrões Wi-Fi: o padrão da conexão atual aparece como \"em uso agora\" (comprovado; conectado em 6 GHz confirma o 6E) e há um link para conferir a ficha técnica do aparelho."},
        {"0.39",
            "Etiqueta do roteador: depois de \"Conectar ao Wi-Fi\", o app espera a conexão e pergunta se quer acessar as configurações, sem fotografar de novo.\n"
            + "A última etiqueta lida fica na aba Câmera (Acessar configurações / Ver dados) até fechar o app ou descartar.\n"
            + "Fotos de etiqueta tiradas pelo app ficam na galeria (álbum Técnico Analyzer) e são apagadas automaticamente após 10 dias.\n"
            + "Aba Câmera reorganizada: etiqueta em destaque; QR Code Wi-Fi e texto como opções compactas (Câmera / Galeria)."},
        {"0.38",
            "Câmera: novo \"Fotografar etiqueta do roteador\". Reconhece rede Wi-Fi, senha Wi-Fi, IP de acesso, usuário e senha (ZTE, Sagemcom, KAON, MitraStar).\n"
            + "Depois da foto: conectar ao Wi-Fi ou acessar a página de configuração com usuário e senha já preenchidos.\n"
            + "Os campos podem ser corrigidos antes de usar; senhas não vão para o relatório."},
        {"0.37",
            "Nova aba HFC com a Calculadora HFC (RG6/RG11, divisores e DCs), funcionando sem internet.\n"
            + "Botão Limpar na calculadora zera sinais, metragem e passivos.\n"
            + "Suporte a Wi-Fi 6E: o 6 GHz agora é confirmado pelos canais liberados no aparelho; quando o firmware não permite confirmar, aparece \"?\" em vez de um ✓ indevido."},
        {"0.36",
            "Teste de velocidade passa a ser o primeiro item da aba Testes (saiu da aba Início)."},
        {"0.35",
            "Teste de velocidade abre direto o app Speedtest by Ookla quando instalado; se não estiver, oferece instalar ou usar o site.\n"
            + "Dica na tela para escolher um servidor Claro Fibra ou Claro Móvel no Speedtest."},
        {"0.34",
            "Removidos da aba Início os botões \"Compartilhar relatório de campo\" e \"Apagar relatório desta sessão\", sem uso no momento.\n"
            + "Latência de Rede (aba Testes): o Gateway passa a ser o primeiro da lista."},
        {"0.33",
            "Nome antigo removido de todo o projeto; novo identificador do app: br.com.brendler.tecnicoanalyzer.\n"
            + "Por ser um novo identificador, o Android instala esta versão como um app separado da anterior."},
        {"0.32",
            "Novo nome: Técnico Analyzer, com ícone e logo novos.\n"
            + "Visual reorganizado com tema claro e escuro (botão no topo da tela).\n"
            + "Tela Sobre com versão, novidades, privacidade e permissões.\n"
            + "Varredura identifica equipamentos por NetBIOS, UPnP e Bonjour: nome, fabricante, modelo e MAC quando anunciados.\n"
            + "Gateway correto em redes com IPv6; a latência do gateway voltou a ser medida.\n"
            + "Ping para endereços IPv6; teste de portas aceita faixas como 8000-8010.\n"
            + "A busca Wi-Fi não bloqueia mais a troca de abas e avisa quando a localização está desligada.\n"
            + "Leitura de fotos sem travar a tela; fotos temporárias são apagadas após a leitura.\n"
            + "O relatório não se perde ao girar a tela."},
        {"0.31",
            "Detalhes do dispositivo na varredura: IP, ping médio, perda de pacotes, serviços Bonjour e portas TCP comuns."}
    };
    private void bulletCard(String lines) {
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14),dp(8),dp(14),dp(8)); card.setBackground(roundRect(c.surface,dp(14),c.border));
        for(String line:lines.split("\n")) {
            LinearLayout row=new LinearLayout(this);
            TextView dot=text("•",14); dot.setTextColor(c.accent); dot.setPadding(0,dp(5),dp(8),dp(5));
            TextView value=text(line,14); value.setPadding(0,dp(5),0,dp(5)); value.setLineSpacing(dp(2),1f);
            row.addView(dot); row.addView(value,new LinearLayout.LayoutParams(0,-2,1));
            card.addView(row);
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(4); body.addView(card,lp);
    }
    private void addAboutUi() {
        String versionName=""; long versionCode=0;
        try {
            android.content.pm.PackageInfo info=getPackageManager().getPackageInfo(getPackageName(),0);
            versionName=info.versionName; versionCode=info.getLongVersionCode();
        } catch(PackageManager.NameNotFoundException ignored) { }
        LinearLayout hero=new LinearLayout(this); hero.setOrientation(LinearLayout.VERTICAL); hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(dp(20),dp(20),dp(20),dp(16)); hero.setBackground(roundRect(c.surface,dp(16),c.border));
        android.widget.ImageView logo=new android.widget.ImageView(this); logo.setImageResource(R.drawable.app_logo);
        logo.setContentDescription("Logo do Técnico Analyzer");
        hero.addView(logo,new LinearLayout.LayoutParams(dp(132),dp(132)));
        TextView name=text("Técnico Analyzer",22); name.setTypeface(null,android.graphics.Typeface.BOLD); name.setGravity(Gravity.CENTER); hero.addView(name);
        TextView version=text("Versão "+versionName+" • build "+versionCode,13); version.setTextColor(c.accent);
        version.setTypeface(null,android.graphics.Typeface.BOLD); version.setGravity(Gravity.CENTER); version.setPadding(0,0,0,dp(4)); hero.addView(version);
        TextView description=text("Ferramentas de campo para técnicos de telecomunicações: diagnóstico de Wi-Fi, testes de rede, "
            +"varredura da rede local e leitura de QR Code e etiquetas. Nenhuma medição é simulada.",14);
        description.setTextColor(c.textSecondary); description.setGravity(Gravity.CENTER); hero.addView(description);
        body.addView(hero,new LinearLayout.LayoutParams(-1,-2));

        section("Novidades da versão "+CHANGELOG[0][0]);
        bulletCard(CHANGELOG[0][1]);
        section("Privacidade");
        bulletCard("Sem conta, sem anúncios e sem telemetria própria.\n"
            +"IP público consultado em api4.ipify.org e api6.ipify.org ao abrir a aba Início.\n"
            +"Fabricante pela OUI: apenas os 3 primeiros bytes do MAC ou BSSID são enviados ao macvendors.com.\n"
            +"O teste de velocidade abre o app ou o site da Ookla, que têm política própria.\n"
            +"Visual Trace: se o mapa opcional for ativado, os IPs públicos dos saltos são consultados em ipwho.is; Leaflet e OpenStreetMap recebem requisições de mapa. A localização é aproximada.\n"
            +"Atualização: ao abrir, o app consulta no GitHub qual é a última versão publicada; nenhum dado do aparelho é enviado.\n"
            +"Fotos são lidas no aparelho (ML Kit) e as tiradas pelo app são apagadas após a leitura.\n"
            +"Os resultados dos testes ficam só no aparelho e são descartados ao abrir o app de novo.");
        section("Permissões");
        bulletCard("Localização e Dispositivos Wi-Fi próximos: exigidas pelo Android para mostrar SSID, BSSID e buscar redes.\n"
            +"Internet e estado da rede: testes, varredura e consultas descritas acima.\n"
            +"Câmera: não é pedida; a foto é tirada pelo app de câmera do próprio aparelho.\n"
            +"Instalar apps: usada só para instalar uma atualização quando você toca em Atualizar.");
        if(CHANGELOG.length>1) {
            section("Versões anteriores");
            for(int i=1;i<CHANGELOG.length;i++) {
                TextView label=text("Versão "+CHANGELOG[i][0],14); label.setTypeface(null,android.graphics.Typeface.BOLD); label.setPadding(dp(4),dp(4),0,dp(4));
                body.addView(label);
                bulletCard(CHANGELOG[i][1]);
            }
        }
        section("Informações");
        infoRow("Desenvolvimento","Brendler");
        infoRow("Pacote",getPackageName());
        infoRow("Android do aparelho",Build.VERSION.RELEASE+" (API "+Build.VERSION.SDK_INT+")");
        button("Verificar atualização",()->checkForUpdate(true));
        button("‹  Voltar ao menu",()->show(10));
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putParcelable("photo", photo); out.putString("photoPath", photoPath); out.putInt("mode",photoMode);
        out.putInt("tab", tab);
        // O relatório (até 100 mil caracteres) vai para arquivo privado: no Bundle causaria TransactionTooLargeException.
        saveReport();
    }
    private void saveReport() {
        try(FileOutputStream out=openFileOutput(REPORT_FILE,MODE_PRIVATE)) { out.write(report.toString().getBytes(StandardCharsets.UTF_8)); }
        catch(IOException ignored) { }
    }
    private String loadReport() {
        try(FileInputStream in=openFileInput(REPORT_FILE); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] b=new byte[8192]; int n; while((n=in.read(b))!=-1) out.write(b,0,n);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch(IOException e) { return ""; }
    }
    private void clearCaptures() {
        File[] files=new File(getCacheDir(),"captures").listFiles();
        if(files!=null) for(File f:files) deleteQuietly(f.getAbsolutePath());
    }
    private static void deleteQuietly(String path) {
        if(path!=null) { File f=new File(path); if(f.exists()&&!f.delete()) f.deleteOnExit(); }
    }
    private void deletePhoto() { deleteQuietly(photoPath); photoPath=null; photo=null; }
    private int dp(int n) { return (int)(getResources().getDisplayMetrics().density*n); }
    private TextView text(String s, int size) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(c.text); t.setPadding(0,dp(7),0,dp(7)); return t;
    }
    /** Texto de apoio (avisos, limitações): menor e em cinza para não competir com os dados. */
    private void note(String s) { TextView t=text(s,13); t.setTextColor(c.textSecondary); t.setLineSpacing(dp(2),1f); body.addView(t); }
    private void section(String title) {
        TextView heading=text(title,12); heading.setTypeface(null,android.graphics.Typeface.BOLD);
        // "IPv4"/"IPv6" mantêm a grafia (em maiúsculas viraria "IPV4").
        // Título com " · " traz o nome da rede: mantém maiúsculas/minúsculas do SSID.
        heading.setAllCaps(!title.matches("IPv[46]")&&!title.contains(" · ")); heading.setLetterSpacing(0.08f); heading.setTextColor(c.textMuted);
        heading.setPadding(dp(4),dp(12),dp(4),dp(4));
        body.addView(heading,new LinearLayout.LayoutParams(-1,-2));
    }
    /** Linhas consecutivas ficam no mesmo cartão; qualquer outro elemento entre elas inicia um cartão novo. */
    private TextView infoRow(String label,String value) {
        if(infoGroup==null||body.getChildCount()==0||body.getChildAt(body.getChildCount()-1)!=infoGroup) {
            infoGroup=new LinearLayout(this); infoGroup.setOrientation(LinearLayout.VERTICAL);
            infoGroup.setBackground(roundRect(c.surface,dp(14),c.border));
            LinearLayout.LayoutParams glp=new LinearLayout.LayoutParams(-1,-2); glp.bottomMargin=dp(4);
            body.addView(infoGroup,glp);
        } else {
            View line=new View(this); line.setBackgroundColor(c.divider);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(1)); lp.leftMargin=dp(14); lp.rightMargin=dp(14);
            infoGroup.addView(line,lp);
        }
        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(14),dp(8),dp(14),dp(8));
        TextView name=text(label,14); name.setTextColor(c.textSecondary); name.setPadding(0,0,dp(10),0); row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        TextView data=text(value,15); data.setGravity(Gravity.END|Gravity.CENTER_VERTICAL); data.setMaxWidth(dp(230));
        data.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)); data.setTextIsSelectable(true);
        row.addView(data,new LinearLayout.LayoutParams(-2,-2)); infoGroup.addView(row,new LinearLayout.LayoutParams(-1,-2));
        return data;
    }
    /**
     * Cartão compacto: duas informações por linha (rótulo pequeno em cima, valor embaixo).
     * Item {rótulo, valor} ou {rótulo, valor, "full"}; valores longos (ex.: IPv6) ocupam a linha inteira.
     * @return os TextViews dos valores, na ordem dos itens (para atualizar depois, ex.: IP externo).
     */
    private List<TextView> infoGrid(List<String[]> items) {
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14),dp(4),dp(14),dp(10)); card.setBackground(roundRect(c.surface,dp(14),c.border));
        List<TextView> values=new ArrayList<>();
        LinearLayout row=null;
        for(String[] item:items) {
            boolean full=(item.length>2&&"full".equals(item[2]))||item[1].length()>18;
            if(row!=null&&(full||row.getChildCount()==2)) { padRow(row); row=null; }
            if(row==null) { row=new LinearLayout(this); card.addView(row,new LinearLayout.LayoutParams(-1,-2)); }
            LinearLayout cell=new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL); cell.setPadding(0,dp(6),dp(8),0);
            TextView label=text(item[0],12); label.setTextColor(c.textSecondary); label.setPadding(0,0,0,0);
            TextView value=text(item[1],15); value.setPadding(0,0,0,0); value.setTextIsSelectable(true);
            value.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));
            cell.addView(label); cell.addView(value); values.add(value);
            row.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
            if(full) row=null;
        }
        if(row!=null) padRow(row);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(4); body.addView(card,lp);
        infoGroup=null;
        return values;
    }
    /** Linha com uma só célula: espaço vazio no lugar da segunda, para manter as colunas alinhadas. */
    private void padRow(LinearLayout row) {
        if(row.getChildCount()==1) row.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
    }
    private void wifiCard(String title,String[][] metrics) {
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(14),dp(12),dp(14),dp(12));
        android.graphics.drawable.GradientDrawable background=new android.graphics.drawable.GradientDrawable();
        background.setColor(c.surface); background.setCornerRadius(dp(14)); background.setStroke(dp(1),c.border); card.setBackground(background);
        TextView heading=text(title,18); heading.setTypeface(null,android.graphics.Typeface.BOLD); card.addView(heading);
        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        for(String[] metric:metrics) {
            LinearLayout item=new LinearLayout(this); item.setOrientation(LinearLayout.VERTICAL);
            TextView label=text(metric[0],13); label.setTextColor(c.textSecondary);
            TextView value=text(metric[1],15); value.setTextColor(title.equals("Saúde do Canal")?c.warn:c.text);
            item.addView(label); item.addView(value); row.addView(item,new LinearLayout.LayoutParams(0,-2,1));
        }
        card.addView(row); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(10); body.addView(card,lp);
    }
    private String wifiBand(int frequency) {
        if(frequency>=5925&&frequency<=7125) return "6 GHz";
        if(frequency>=4900&&frequency<5925) return "5 GHz";
        if(frequency>=2400&&frequency<=2500) return "2,4 GHz";
        return "Indisponível";
    }
    private String wifiStandard(WifiInfo info) {
        return switch(info.getWifiStandard()) {
            case ScanResult.WIFI_STANDARD_LEGACY -> "Wi-Fi 1, 2, 3";
            case ScanResult.WIFI_STANDARD_11N -> "Wi-Fi 4";
            case ScanResult.WIFI_STANDARD_11AC -> "Wi-Fi 5";
            case ScanResult.WIFI_STANDARD_11AX -> bandOf(info.getFrequency())==3?"Wi-Fi 6E":"Wi-Fi 6";
            case ScanResult.WIFI_STANDARD_11AD -> "Wi-Fi 60 GHz (802.11ad)";
            case ScanResult.WIFI_STANDARD_11BE -> "Wi-Fi 7";
            default -> "Não informado";
        };
    }
    @SuppressWarnings("deprecation") private String connectedChannelWidth(WifiInfo info) {
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED||info.getBSSID()==null) return "Não informado";
        try {
            for(ScanResult scan:wm.getScanResults()) if(info.getBSSID().equalsIgnoreCase(scan.BSSID)) {
                String channelWidth=width(scan.channelWidth);
                return channelWidth.equals("?")?"Não informado":channelWidth+" MHz";
            }
        } catch(SecurityException ignored) { }
        return "Não informado";
    }
    private int bandOf(int frequency) {
        if(frequency>=5925&&frequency<=7125) return 3;
        if(frequency>=4900&&frequency<5925) return 2;
        if(frequency>=2400&&frequency<=2500) return 1;
        return 0;
    }
    private String bandName(int band) { return band==1?"2,4 GHz":band==2?"5 GHz":band==3?"6 GHz":"Todas"; }
    private String cleanSsid(String value) {
        if(value==null) return "";
        return value.length()>=2&&value.charAt(0)=='"'&&value.charAt(value.length()-1)=='"'?value.substring(1,value.length()-1):value;
    }
    @SuppressWarnings("deprecation") private void loadWifiScanCache() {
        try { if(wm!=null&&checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) wifiNetworks=new ArrayList<>(wm.getScanResults()); }
        catch(SecurityException ignored) { wifiNetworks=new ArrayList<>(); }
    }
    private long maxCpuClockKHz() {
        long max=0;
        File cpuRoot=new File("/sys/devices/system/cpu");
        File[] cpuDirs=cpuRoot.listFiles();
        if(cpuDirs!=null) for(File cpuDir:cpuDirs) {
            if(cpuDir.getName().matches("cpu[0-9]+"))
                max=Math.max(max,readCpuClockFile(new File(cpuDir,"cpufreq/cpuinfo_max_freq")));
        }
        File policyRoot=new File(cpuRoot,"cpufreq");
        File[] policies=policyRoot.listFiles();
        if(policies!=null) for(File policy:policies) {
            if(policy.getName().matches("policy[0-9]+"))
                max=Math.max(max,readCpuClockFile(new File(policy,"cpuinfo_max_freq")));
        }
        return max;
    }
    private long readCpuClockFile(File file) {
        try(BufferedReader reader=new BufferedReader(new FileReader(file))) {
            return Long.parseLong(reader.readLine().trim());
        } catch(Exception ignored) { return 0; }
    }
    private String cpuClockText() {
        long khz=maxCpuClockKHz();
        return khz>0?String.format(Locale.getDefault(),"até %.1f GHz",khz/1_000_000.0):"Não informado pelo sistema";
    }
    private void addDeviceInfo() {
        // Um só cartão: nome comercial em destaque, link da ficha técnica e dados técnicos em grade de 2 colunas.
        String name=deviceMarketName();
        TextView label=text("Aparelho",12); label.setTextColor(c.textSecondary); label.setPadding(0,0,0,0);
        TextView heading=text(name,19); heading.setTypeface(null,android.graphics.Typeface.BOLD); heading.setPadding(0,0,0,0);
        // Sites de ficha técnica bloqueiam leitura automática: o link abre uma busca do Google (TudoCelular, GSMArena etc.).
        // Nome comercial + código do modelo evita confundir versões parecidas.
        String model=Build.MODEL==null?"":Build.MODEL.trim();
        TextView spec=text("Conferir na ficha técnica ›",13); spec.setTextColor(c.link); spec.setPadding(0,dp(2),0,dp(4));
        spec.setOnClickListener(v->{ // lê o nome na hora do toque: a consulta online pode ter atualizado o título
            String shown=heading.getText().toString();
            String query=(shown.toLowerCase(Locale.ROOT).contains(model.toLowerCase(Locale.ROOT))?shown:shown+" "+model)+" ficha técnica";
            openExternal("https://www.google.com/search?q="+Uri.encode(query),null);
        });
        lookupModelOnline(heading);
        label.setPadding(0,dp(6),0,0);
        ActivityManager.MemoryInfo memory=new ActivityManager.MemoryInfo();
        ((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(memory);
        String cpu=Build.VERSION.SDK_INT>=31&&!Build.SOC_MODEL.isBlank()?Build.SOC_MODEL:Build.HARDWARE;
        String brand=Build.MANUFACTURER==null?"":Build.MANUFACTURER.trim();
        if(!brand.isEmpty()) brand=brand.substring(0,1).toUpperCase(Locale.ROOT)+brand.substring(1);
        infoGrid(List.of(
            new String[]{"Marca",brand},
            new String[]{"Modelo",model},
            new String[]{"Android",Build.VERSION.RELEASE+" (API "+Build.VERSION.SDK_INT+")"},
            new String[]{"RAM",android.text.format.Formatter.formatShortFileSize(this,memory.totalMem)},
            new String[]{"Processador",cpu},
            new String[]{"Núcleos",Runtime.getRuntime().availableProcessors()+" · "+cpuClockText()}
        ));
        LinearLayout card=(LinearLayout)body.getChildAt(body.getChildCount()-1); // cartão criado pelo infoGrid
        card.addView(label,0); card.addView(heading,1); card.addView(spec,2);
    }
    /**
     * QR para o cliente abrir o diagnóstico do próprio aparelho no navegador dele.
     * O QR é gerado no aparelho (QrCode) e fica sobre fundo branco para ler bem no tema escuro.
     */
    private void addClientCheckCard() {
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16),dp(14),dp(16),dp(14));
        card.setBackground(roundRect(c.surface,dp(14),c.border));
        TextView title=text("Verifique o celular do cliente",16);
        title.setTypeface(null,android.graphics.Typeface.BOLD); title.setPadding(0,0,0,0);
        TextView hint=text("Peça para o cliente apontar a câmera para o QR code: abre o diagnóstico do aparelho dele no navegador, sem instalar nada.",13);
        hint.setTextColor(c.textSecondary); hint.setLineSpacing(dp(2),1f); hint.setPadding(0,dp(4),0,dp(8));
        card.addView(title); card.addView(hint);

        int size=dp(190);
        LinearLayout qrBox=new LinearLayout(this); qrBox.setGravity(Gravity.CENTER);
        qrBox.setBackground(roundRect(Color.WHITE,dp(12),Color.WHITE));
        qrBox.setPadding(dp(10),dp(10),dp(10),dp(10));
        ImageView qr=new ImageView(this);
        qr.setContentDescription("QR code do diagnóstico do cliente");
        try {
            int[] pixels=QrCode.pixels(QrCode.matrix(QrCode.CLIENT_CHECK_URL,size),Color.BLACK,Color.WHITE);
            qr.setImageBitmap(android.graphics.Bitmap.createBitmap(pixels,size,size,android.graphics.Bitmap.Config.ARGB_8888));
        } catch(Exception e) {
            qr.setImageResource(android.R.drawable.stat_notify_error);
        }
        qrBox.addView(qr,new LinearLayout.LayoutParams(size,size));
        LinearLayout.LayoutParams boxLp=new LinearLayout.LayoutParams(-2,-2);
        boxLp.gravity=Gravity.CENTER_HORIZONTAL; boxLp.topMargin=dp(4); boxLp.bottomMargin=dp(8);
        card.addView(qrBox,boxLp);

        TextView url=text(QrCode.CLIENT_CHECK_URL.replace("https://","").replaceAll("/$",""),13);
        url.setTextColor(c.link); url.setGravity(Gravity.CENTER_HORIZONTAL); url.setPadding(0,dp(2),0,dp(2));
        url.setOnClickListener(v->openExternal(QrCode.CLIENT_CHECK_URL,null));
        card.addView(url);
        TextView share=text("Compartilhar link ›",13); share.setTextColor(c.link);
        share.setGravity(Gravity.CENTER_HORIZONTAL); share.setPadding(0,dp(6),0,0);
        share.setOnClickListener(v->{
            Intent send=new Intent(Intent.ACTION_SEND); send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT,"Diagnóstico do seu celular: "+QrCode.CLIENT_CHECK_URL);
            try { startActivity(Intent.createChooser(send,"Compartilhar link")); } catch(Exception ignored) { }
        });
        card.addView(share);

        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(10);
        body.addView(card,lp);
    }
    // ---------- VoIP: atalho para a consulta de número da ABR Telecom ----------

    private static final String NUMBER_LOOKUP_URL="https://consultanumero.abrtelecom.com.br/";

    /** Tela VoIP: só a ponte para a consulta pública de numeração/portabilidade da ABR Telecom. */
    private void addVoipScreen() {
        section("CONSULTA DE NÚMERO");
        note("Abre a consulta pública da ABR Telecom no navegador: mostra a operadora atual do número e se ele foi portado. "
            +"O site é externo e pede o número digitado lá — o app não envia nada sozinho.");
        button("Abrir consulta de número · ABR Telecom",()->openExternal(NUMBER_LOOKUP_URL,null));
        note(NUMBER_LOOKUP_URL);
    }

    private void addWifiStandards() {
        LinearLayout card=new LinearLayout(this); card.setOrientation(1);
        card.setPadding(dp(12),dp(6),dp(12),dp(6));
        card.setBackground(roundRect(c.surface,dp(14),c.border));
        LinearLayout header=new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text("Suporte a padrões Wi-Fi",18); title.setTextColor(c.text); title.setTypeface(null,android.graphics.Typeface.BOLD);
        TextView arrow=text(wifiStandardsExpanded?"⌃":"⌄",20); arrow.setGravity(Gravity.END);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1)); header.addView(arrow);
        header.setOnClickListener(v->{wifiStandardsExpanded=!wifiStandardsExpanded;show(tab);});
        card.addView(header);
        if(wifiStandardsExpanded) {
            boolean band24=false,band5=false,band6=false;
            boolean legacy=false,n=false,ac=false,ax=false,be=false;
            try {
                if(wm!=null) {
                    band24=Build.VERSION.SDK_INT<31||wm.is24GHzBandSupported();
                    band5=wm.is5GHzBandSupported();
                    band6=wm.is6GHzBandSupported();
                    legacy=wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_LEGACY);
                    n=wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11N);
                    ac=wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AC);
                    ax=wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AX);
                    be=wm.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11BE);
                }
            } catch(RuntimeException ignored) { }
            // is6GHzBandSupported() só reflete o driver/chip; muitos fabricantes deixam true
            // mesmo com o 6 GHz desativado no produto. Confirma com canais permitidos e redes vistas.
            int sixGhz=band6?sixGhzStatus():SIX_GHZ_NO;
            band6=sixGhz!=SIX_GHZ_NO;
            String[] generations={"Wi-Fi 1, 2, 3","Wi-Fi 4","Wi-Fi 5","Wi-Fi 6","Wi-Fi 6E","Wi-Fi 7"};
            String[] standards={"802.11a,b,g","802.11n","802.11ac","802.11ax","802.11ax","802.11be"};
            String[] bands={
                legacyBandText(band24,band5),
                bandText(band24,band5,false),
                bandText(false,band5,false),
                bandText(band24,band5,false),
                "6 GHz (estendido)",
                "2,4/5/6 GHz" // faixas do padrão Wi-Fi 7 (802.11be)
            };
            boolean[] supported={
                legacy&&(band24||band5),
                n&&(band24||band5),
                ac&&band5,
                ax&&(band24||band5),
                ax&&band6,
                be&&(band24||band5||band6)
            };
            // Prova mais forte que ficha técnica ou driver: o padrão da conexão Wi-Fi atual.
            int inUse=-1;
            try {
                WifiInfo info=wm==null?null:wm.getConnectionInfo();
                if(info!=null&&info.getFrequency()>0) { // frequência > 0 = conectado a uma rede Wi-Fi
                    int standard=info.getWifiStandard(), freq=info.getFrequency();
                    inUse=switch(standard) {
                        case ScanResult.WIFI_STANDARD_11N -> 1;
                        case ScanResult.WIFI_STANDARD_11AC -> 2;
                        case ScanResult.WIFI_STANDARD_11AX -> freq>=5925?4:3;
                        case ScanResult.WIFI_STANDARD_11BE -> 5;
                        default -> -1;
                    };
                }
            } catch(RuntimeException ignored) { }
            if(inUse>=0) {
                supported[inUse]=true;
                if(inUse==4) { supported[3]=true; sixGhz=SIX_GHZ_CONFIRMED; } // conectado em 6 GHz: 6E comprovado
            }
            for(int i=0;i<generations.length;i++) {
                LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0,dp(3),0,dp(3));
                TextView generation=text(generations[i],13); generation.setTextColor(c.text);
                TextView standard=text(standards[i],13); standard.setTextColor(c.text);
                TextView band=text(i==inUse?"em uso agora • "+bands[i]:bands[i],12); band.setGravity(Gravity.END);
                band.setTextColor(i==inUse?c.good:c.textSecondary);
                boolean unverified=supported[i]&&i==4&&sixGhz==SIX_GHZ_UNVERIFIED;
                TextView mark=text(unverified?"?":supported[i]?"✓":"×",16); mark.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                mark.setTextColor(unverified?c.warn:supported[i]?c.good:c.bad);
                row.addView(generation,new LinearLayout.LayoutParams(dp(92),-2));
                row.addView(standard,new LinearLayout.LayoutParams(0,-2,1));
                row.addView(band,new LinearLayout.LayoutParams(dp(103),-2));
                row.addView(mark,new LinearLayout.LayoutParams(dp(22),-2));
                card.addView(row);
            }
            TextView note=text("Dados fornecidos pelo Android e pelo firmware Wi-Fi. \"Em uso agora\" é o padrão da conexão atual (comprovado). O 6 GHz é confirmado pelos canais liberados no aparelho, por redes 6 GHz detectadas ou por conexão em 6 GHz."
                    +(sixGhz==SIX_GHZ_UNVERIFIED?" \"?\" = o driver declara 6 GHz, mas não foi possível confirmar: "+sixGhzReason+".":""),12);
            note.setTextColor(c.textMuted); note.setPadding(0,dp(4),0,dp(4)); card.addView(note);
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(8); body.addView(card,lp);
    }
    private static String marketName;
    /** Nome comercial do aparelho (ex.: "POCO X5 Pro 5G"); sem ele, fabricante + modelo (ex.: "Motorola moto g62 5G"). */
    private String deviceMarketName() {
        if(marketName!=null) return marketName;
        String name="";
        for(String prop:new String[]{"ro.product.marketname","ro.product.vendor.marketname","ro.config.marketing_name"}) {
            try {
                java.lang.Process p=new ProcessBuilder("getprop",prop).redirectErrorStream(true).start();
                try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream()))) { String line=r.readLine(); if(line!=null) name=line.trim(); }
                p.waitFor(1,TimeUnit.SECONDS);
            } catch(Exception ignored) { }
            if(!name.isEmpty()) break;
        }
        // Sem nome do sistema: tabela embutida e, depois, o resultado da consulta online guardado em cache.
        if(name.isEmpty()) name=DeviceModelCatalog.lookupEmbedded(Build.MODEL);
        if(name.isEmpty()&&Build.MODEL!=null&&Build.MODEL.trim().equals(prefs.getString("modelOnlineKey",""))) name=prefs.getString("modelOnlineName","");
        if(name.isEmpty()) {
            String brand=Build.MANUFACTURER==null?"":Build.MANUFACTURER.trim(), model=Build.MODEL==null?"":Build.MODEL.trim();
            if(!brand.isEmpty()) brand=brand.substring(0,1).toUpperCase(Locale.ROOT)+brand.substring(1);
            name=model.toLowerCase(Locale.ROOT).startsWith(brand.toLowerCase(Locale.ROOT))?model:(brand+" "+model).trim();
            marketNameIsFallback=true;
        }
        marketName=name;
        return name;
    }
    private static boolean marketNameIsFallback;
    private static final long MODEL_LOOKUP_RETRY_MS=7L*24*3600*1000;
    /** Se o nome ainda é só marca + código, busca o nome comercial na lista do Google Play (no máx. 1 vez a cada 7 dias, fora de dados móveis). */
    private void lookupModelOnline(TextView heading) {
        if(!marketNameIsFallback) return;
        long now=System.currentTimeMillis();
        if(now-prefs.getLong("modelOnlineTry",0)<MODEL_LOOKUP_RETRY_MS) return;
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        if(cm==null||cm.getActiveNetwork()==null||cm.isActiveNetworkMetered()) return; // o arquivo tem alguns MB
        final String model=Build.MODEL==null?"":Build.MODEL.trim(), device=Build.DEVICE;
        vendorWorker.execute(()-> {
            try {
                String found=DeviceModelCatalog.fetchOnline(model,device);
                SharedPreferences.Editor e=prefs.edit().putLong("modelOnlineTry",System.currentTimeMillis());
                if(!found.isEmpty()) e.putString("modelOnlineKey",model).putString("modelOnlineName",found);
                e.apply();
                if(found.isEmpty()) return;
                runOnUiThread(()-> { marketName=found; marketNameIsFallback=false; heading.setText(found); });
            } catch(Exception ignored) { } // sem internet: tenta de novo na próxima abertura
        });
    }
    private static final int SIX_GHZ_NO=0, SIX_GHZ_UNVERIFIED=1, SIX_GHZ_CONFIRMED=2;
    private static final int WIFI_BAND_6_GHZ=8; // WifiScanner.WIFI_BAND_6_GHZ
    /** Verifica se o 6 GHz está realmente utilizável, além do que o driver declara. */
    /** Motivo de não conseguir confirmar o 6 GHz, exibido na nota do cartão. */
    private String sixGhzReason="";
    private int sixGhzStatus() {
        sixGhzReason="";
        for(ScanResult s:wifiNetworks) if(s.frequency>=5925&&s.frequency<=7125) return SIX_GHZ_CONFIRMED;
        if(wm==null||!wm.isWifiEnabled()) { sixGhzReason="ative o Wi-Fi para confirmar"; return SIX_GHZ_UNVERIFIED; }
        try {
            List<android.net.wifi.WifiAvailableChannel> channels=Build.VERSION.SDK_INT>=34
                    ?wm.getAllowedChannels(WIFI_BAND_6_GHZ,android.net.wifi.WifiAvailableChannel.OP_MODE_STA)
                    :Build.VERSION.SDK_INT>=31
                    ?wm.getUsableChannels(WIFI_BAND_6_GHZ,android.net.wifi.WifiAvailableChannel.OP_MODE_STA)
                    :null;
            if(channels!=null) return channels.isEmpty()?SIX_GHZ_NO:SIX_GHZ_CONFIRMED;
            sixGhzReason="este Android não informa os canais liberados";
        } catch(SecurityException e) {
            sixGhzReason="conceda a permissão de localização/dispositivos próximos";
        } catch(UnsupportedOperationException e) {
            sixGhzReason="o firmware deste aparelho não informa os canais liberados; uma rede 6 GHz detectada na aba Wi-Fi confirma o suporte";
        } catch(RuntimeException e) {
            sixGhzReason="não foi possível consultar os canais liberados";
        }
        return SIX_GHZ_UNVERIFIED;
    }
    private String legacyBandText(boolean band24,boolean band5) {
        if(band5&&band24) return "5/2,4 GHz";
        if(band5) return "5 GHz";
        if(band24) return "2,4 GHz";
        return "5/2,4 GHz";
    }
    private String bandText(boolean band24,boolean band5,boolean band6) {
        ArrayList<String> bands=new ArrayList<>();
        if(band24) bands.add("2,4");
        if(band5) bands.add("5");
        if(band6) bands.add("6");
        return bands.isEmpty()?"—":String.join("/",bands)+" GHz";
    }
    private void addWifiBandFilters() {
        LinearLayout filters=new LinearLayout(this); filters.setGravity(Gravity.CENTER_VERTICAL);
        String[] labels={"Todos","2,4 GHz","5 GHz","6 GHz"};
        for(int i=0;i<labels.length;i++) {
            final int band=i; int count=0;
            for(ScanResult network:wifiNetworks) if(i==0||bandOf(network.frequency)==i) count++;
            TextView chip=text(labels[i]+" ("+count+")",14); chip.setGravity(Gravity.CENTER); chip.setSingleLine(true);
            chip.setPadding(dp(10),dp(4),dp(10),dp(4));
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
            boolean chipSelected=i==selectedWifiBand;
            bg.setColor(chipSelected?c.surfaceAlt:c.surface); bg.setCornerRadius(dp(16));
            bg.setStroke(dp(1),c.border);
            chip.setBackground(bg); chip.setTextColor(chipSelected?c.accent:c.textSecondary);
            chip.setTypeface(null,chipSelected?android.graphics.Typeface.BOLD:android.graphics.Typeface.NORMAL);
            chip.setPadding(dp(12),dp(6),dp(12),dp(6));
            chip.setOnClickListener(v->{selectedWifiBand=band;show(1);});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2); lp.setMargins(0,dp(4),dp(8),dp(8)); filters.addView(chip,lp);
        }
        HorizontalScrollView scroller=new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.addView(filters);
        body.addView(scroller);
    }
    // ---------- Band steering (resumo; diagnóstico completo em Testes) ----------

    private void addBandSteeringSummary() {
        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14),dp(12),dp(14),dp(12));
        row.setBackground(roundRect(c.surface,dp(14),c.border));
        TextView label=text("Band steering",14); label.setTypeface(null,android.graphics.Typeface.BOLD);
        label.setTextColor(c.text); row.addView(label);
        bandSteeringSummary=text("—",13); bandSteeringSummary.setTextColor(c.textSecondary);
        LinearLayout.LayoutParams mid=new LinearLayout.LayoutParams(0,-2,1); mid.leftMargin=dp(10);
        row.addView(bandSteeringSummary,mid);
        TextView arrow=text("›",20); arrow.setTextColor(c.textMuted); row.addView(arrow);
        row.setOnClickListener(v->startActivity(new Intent(this,BandSteeringActivity.class)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(8); body.addView(row,lp);
        refreshBandSteeringSummary();
        if(bandSummaryTicker!=null) handler.removeCallbacks(bandSummaryTicker);
        bandSummaryTicker=new Runnable(){ @Override public void run() {
            if(tab!=1||isDestroyed()) return;
            refreshBandSteeringSummary();
            refreshLiveRssi();
            handler.postDelayed(this,2000);
        }};
        handler.postDelayed(bandSummaryTicker,2000);
    }

    /** Linha compacta com as duas bandas do SSID conectado; tocar abre a tela de diagnóstico. */
    @SuppressWarnings("deprecation")
    private void refreshBandSteeringSummary() {
        if(bandSteeringSummary==null||isDestroyed()) return;
        WifiInfo info=wm==null?null:wm.getConnectionInfo();
        if(info==null||info.getFrequency()<=0||info.getBSSID()==null) {
            bandSteeringSummary.setText("conecte ao Wi-Fi");
            bandSteeringSummary.setTextColor(c.textMuted);
            return;
        }
        String ssid=info.getSSID()==null?"":info.getSSID().replace("\"","");
        BandSteering.Reading connected=new BandSteering.Reading(BandSteering.bandOf(info.getFrequency()),
                info.getFrequency(),info.getRssi(),info.getBSSID(),0);
        String family=bssidFamily(info.getBSSID());
        java.util.List<BandSteering.Reading> readings=new java.util.ArrayList<>();
        java.util.List<BandSteering.Reading> fallback=new java.util.ArrayList<>();
        for(ScanResult scan:wifiNetworks) {
            if(scan.SSID==null||!scan.SSID.equals(ssid)) continue;
            BandSteering.Reading r=new BandSteering.Reading(BandSteering.bandOf(scan.frequency),
                    scan.frequency,scan.level,scan.BSSID,scan.channelWidth);
            String scanFamily=bssidFamily(scan.BSSID);
            if(family!=null&&scanFamily!=null&&family.equals(scanFamily)) readings.add(r);
            else fallback.add(r);
        }
        for(BandSteering.Reading r:fallback) {
            boolean present=false;
            for(BandSteering.Reading x:readings) if(x.band==r.band) { present=true; break; }
            if(!present) readings.add(r);
        }
        BandSteering.Comparison cmp=BandSteering.compare(readings,connected);
        bandSteeringSummary.setText(cmp.summary);
        bandSteeringSummary.setTextColor(cmp.severity==BandSteering.Severity.WARN?c.warn:
                cmp.severity==BandSteering.Severity.GOOD?c.good:c.textSecondary);
    }
    private void addSpectrumPanel(WifiInfo connected) {
        int band=selectedWifiBand==0?bandOf(connected==null?0:connected.getFrequency()):selectedWifiBand;
        if(band==0) band=2;
        String ssid=connected==null||connected.getSSID()==null?"Sem conexão":connected.getSSID().replace("\\\"","");
        ssid=cleanSsid(ssid);
        int connectedChannel=connected==null?-1:channel(connected.getFrequency());
        LinearLayout card=new LinearLayout(this); card.setOrientation(1); card.setPadding(dp(14),dp(12),dp(14),dp(12));
        card.setBackground(roundRect(c.surface,dp(14),c.border));
        LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading=text("Espectro",19); heading.setTypeface(null,android.graphics.Typeface.BOLD);
        TextView bandText=text(bandName(band),16); bandText.setGravity(Gravity.END);
        top.addView(heading,new LinearLayout.LayoutParams(0,-2,1)); top.addView(bandText); card.addView(top);
        SpectrumView chart=new SpectrumView(band); card.addView(chart,new LinearLayout.LayoutParams(-1,dp(220)));
        LinearLayout connectedRow=new LinearLayout(this); connectedRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView network=text("●  "+ssid+(connectedChannel>0?"  •  Canal "+connectedChannel:""),15);
        network.setMaxLines(2); network.setTextColor(c.link);
        TextView signal=text(connected==null?"—":connected.getRssi()+" dBm",17); signal.setGravity(Gravity.END);
        signal.setTextColor(signalColor(connected==null?-100:connected.getRssi()));
        connectedRow.addView(network,new LinearLayout.LayoutParams(0,-2,1)); connectedRow.addView(signal);
        if(connected!=null) trackLiveRssi(signal,connected.getBSSID());
        card.addView(connectedRow);
        if(connected!=null) {
            int channelWidth=20;
            for(ScanResult ap:wifiNetworks) if(connected.getBSSID()!=null&&connected.getBSSID().equalsIgnoreCase(ap.BSSID)) {
                String announced=width(ap.channelWidth);
                if(!announced.equals("?")) try { channelWidth=Integer.parseInt(announced.split("\\+")[0]); } catch(NumberFormatException ignored) { }
                break;
            }
            LinearLayout metrics=new LinearLayout(this); metrics.setPadding(0,dp(6),0,0);
            String[][] values={{"Banda",wifiBand(connected.getFrequency())+" ("+channelWidth+" MHz)"},{"Sinal",connected.getRssi()+" dBm"},{"Velocidade PHY","↓ "+connected.getRxLinkSpeedMbps()+" ↑ "+connected.getTxLinkSpeedMbps()+" Mbps"}};
            for(String[] metric:values) {
                LinearLayout item=new LinearLayout(this); item.setOrientation(1);
                TextView label=text(metric[0],12); label.setTextColor(c.textSecondary);
                TextView value=text(metric[1],14); value.setTextColor(metric[0].equals("Sinal")?signalColor(connected.getRssi()):c.text); value.setMaxLines(2);
                if(metric[0].equals("Sinal")) trackLiveRssi(value,connected.getBSSID());
                item.addView(label); item.addView(value); metrics.addView(item,new LinearLayout.LayoutParams(0,-2,1));
            }
            card.addView(metrics);
        }
        if(connected!=null) {
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v->{wifiDetail=true;show(1);});
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(10); body.addView(card,lp);
    }
    @SuppressWarnings("deprecation") private void addWifiDetails(WifiInfo connected) {
        button("‹  Voltar para o espectro",()->{wifiDetail=false;show(1);});
        if(connected==null) { note("Não há uma conexão Wi-Fi ativa."); return; }
        String ssid=connected.getSSID()==null?"<SSID indisponível>":connected.getSSID().replace("\\\"","");
        ssid=cleanSsid(ssid);
        int frequency=connected.getFrequency(), primaryChannel=channel(frequency);
        ScanResult current=null;
        for(ScanResult ap:wifiNetworks) if(connected.getBSSID()!=null&&connected.getBSSID().equalsIgnoreCase(ap.BSSID)) {current=ap;break;}
        section("REDE CONECTADA");
        TextView heading=text(ssid,23); heading.setTypeface(null,android.graphics.Typeface.BOLD); body.addView(heading);
        // Layout compacto: grandezas relacionadas na mesma linha.
        int wide=dp(420); // valores combinados são mais longos que o padrão do infoRow
        infoRow("Rádio",wifiBand(frequency)+(primaryChannel>0?" · Canal "+primaryChannel:"")+(frequency>0?" · "+frequency+" MHz":"")).setMaxWidth(wide);
        String security=current==null?"Segurança não informada":NetUtils.securityLabel(current.capabilities);
        String linkPrefix=security+(current==null?"":" · "+width(current.channelWidth)+" MHz")+" · ";
        android.text.SpannableStringBuilder link=new android.text.SpannableStringBuilder(linkPrefix+connected.getRssi()+" dBm");
        link.setSpan(new android.text.style.ForegroundColorSpan(signalColor(connected.getRssi())),linkPrefix.length(),link.length(),0);
        TextView linkRow=infoRow("Enlace",""); linkRow.setMaxWidth(wide); linkRow.setText(link);
        infoRow("Padrão",wifiStandard(connected)+" · "+(connected.getBSSID()==null?"BSSID não informado":connected.getBSSID())).setMaxWidth(wide);
        android.text.SpannableStringBuilder phy=new android.text.SpannableStringBuilder();
        phy.append("↓ ",new android.text.style.ForegroundColorSpan(0xff4cd07d),0).append(String.valueOf(connected.getRxLinkSpeedMbps())).append("   ")
           .append("↑ ",new android.text.style.ForegroundColorSpan(0xfff2c94c),0).append(String.valueOf(connected.getTxLinkSpeedMbps())).append(" Mbps");
        TextView phyRow=infoRow("PHY",""); phyRow.setMaxWidth(wide); phyRow.setText(phy);
        section("PONTOS DE ACESSO • 2,4 / 5 / 6 GHz");
        note("Rádios agrupados pelo prefixo BSSID; o SSID também é usado para encontrar bandas com nomes diferentes. O modelo exato pode não ser identificável.");
        note("Fabricante consultado pela OUI: são enviados apenas os 3 primeiros bytes do BSSID.");
        String connectedFamily=bssidFamily(connected.getBSSID());
        LinkedHashMap<String,List<ScanResult>> relatedGroups=new LinkedHashMap<>();
        for(ScanResult ap:wifiNetworks) {
            boolean sameFamily=connectedFamily!=null&&connectedFamily.equals(bssidFamily(ap.BSSID));
            boolean sameSsid=ap.SSID!=null&&ap.SSID.equals(ssid);
            if(!sameFamily&&!sameSsid) continue;
            String family=bssidFamily(ap.BSSID);
            String key=family==null?"ssid:"+cleanSsid(ap.SSID):"bssid:"+family;
            relatedGroups.computeIfAbsent(key,k->new ArrayList<>()).add(ap);
        }
        if(relatedGroups.isEmpty()) { note("Nenhum ponto relacionado apareceu na varredura do Android."); return; }
        for(List<ScanResult> group:relatedGroups.values()) {
            Collections.sort(group,(a,b)->bandOf(a.frequency)==bandOf(b.frequency)?Integer.compare(b.level,a.level):Integer.compare(bandOf(a.frequency),bandOf(b.frequency)));
            String groupSsid=group.get(0).SSID==null||group.get(0).SSID.isEmpty()?ssid:cleanSsid(group.get(0).SSID);
            addAccessPointGroup(groupSsid,group,connected);
        }
    }
    private android.graphics.drawable.GradientDrawable roundRect(int color,int radius,int stroke) {
        return roundRect(color,radius,stroke,dp(1));
    }
    /** Mesmo retangulo, com a espessura da borda explicita (destaque = 2 dp). */
    private android.graphics.drawable.GradientDrawable roundRect(int color,int radius,int stroke,int strokeWidth) {
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(color); bg.setCornerRadius(radius);
        if(strokeWidth>0) bg.setStroke(strokeWidth,stroke);
        return bg;
    }
    private int signalColor(int rssi) {
        return rssi>=-60?c.good:rssi>=-75?c.warn:c.bad;
    }
    private String bssidFamily(String bssid) {
        if(bssid==null) return null;
        String[] parts=bssid.split(":");
        if(parts.length<5) return null;
        return String.join(":",Arrays.copyOf(parts,5)).toUpperCase(Locale.ROOT);
    }
    private String ouiPrefix(String bssid) {
        if(bssid==null) return null;
        String[] parts=bssid.split(":");
        if(parts.length<3) return null;
        return String.join(":",Arrays.copyOf(parts,3)).toUpperCase(Locale.ROOT);
    }
    private String manufacturerFor(String bssid) {
        String oui=ouiPrefix(bssid);
        if(oui==null) return "Não identificado";
        String cached=vendorCache.get(oui);
        if(cached!=null) return cached;
        // Falha de rede ou limite do serviço (HTTP 429) não fica guardada: tenta de novo após 30 s.
        Long failedAt=vendorFailedAt.get(oui);
        if(failedAt!=null&&SystemClock.elapsedRealtime()-failedAt<30_000) return "Consulta indisponível";
        if(vendorPending.add(oui)) vendorWorker.execute(()-> {
            String vendor="Consulta indisponível";
            for(int attempt=0;attempt<2&&vendor.equals("Consulta indisponível");attempt++) {
                try {
                    // 1 consulta por segundo (limite do macvendors.com); na nova tentativa, espera mais.
                    long delay=(attempt==0?1000:2500)-(SystemClock.elapsedRealtime()-lastVendorRequestAt);
                    if(delay>0) Thread.sleep(delay);
                    lastVendorRequestAt=SystemClock.elapsedRealtime();
                    String response=fetch("https://api.macvendors.com/"+oui.replace(":","%3A")).trim();
                    if(!response.isEmpty()) vendor=response;
                } catch(InterruptedException stop) { Thread.currentThread().interrupt(); break; }
                catch(Exception error) {
                    if(error.getMessage()!=null&&error.getMessage().contains("HTTP 404")) vendor="Não registrado";
                }
            }
            if(vendor.equals("Consulta indisponível")) vendorFailedAt.put(oui,SystemClock.elapsedRealtime());
            else { vendorCache.put(oui,vendor); vendorFailedAt.remove(oui); }
            vendorPending.remove(oui);
            final String result=vendor;
            runOnUiThread(()->{
                if(isDestroyed()) return;
                // Atualiza só os textos que aguardavam este fabricante: redesenhar a lista a cada resposta a faria pular para o topo.
                List<TextView> waiting=pendingVendorViews.remove(oui);
                if(waiting!=null) {
                    boolean known=!result.equals("Consulta indisponível")&&!result.equals("Não registrado");
                    for(TextView view:waiting) if(view.getTag() instanceof java.util.function.Function<?,?> f)
                        view.setText(((java.util.function.Function<String,String>)f).apply(known?WpsInfo.shortMaker(result):""));
                }
                if(tab==3) refreshDeviceVendors();
            });
        });
        return vendorPending.contains(oui)?"Consultando…":"Não identificado";
    }
    private void addAccessPointGroup(String ssid,List<ScanResult> accessPoints,WifiInfo connected) {
        LinearLayout card=new LinearLayout(this); card.setOrientation(1);
        card.setPadding(dp(12),dp(6),dp(12),dp(6));
        card.setBackground(roundRect(c.surface,dp(14),c.border));
        LinearLayout headingRow=new LinearLayout(this); headingRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon=text("◉",24); icon.setTextColor(c.accent);
        TextView name=text(ssid,18); name.setMaxLines(1); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headingRow.addView(icon); headingRow.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        TextView count=text(accessPoints.size()+" "+(accessPoints.size()==1?"rádio":"rádios"),12);
        count.setTextColor(c.textMuted); headingRow.addView(count); card.addView(headingRow);
        // Modelo anunciado pelo roteador (WPS) ou, sem ele, o fabricante pelo MAC.
        TextView vendor=deviceLabelView(accessPoints,"","",13);
        vendor.setTextColor(c.link); vendor.setPadding(dp(34),0,0,dp(3)); card.addView(vendor);
        for(int index=0;index<accessPoints.size();index++) {
            ScanResult ap=accessPoints.get(index);
            boolean active=connected!=null&&connected.getBSSID()!=null&&connected.getBSSID().equalsIgnoreCase(ap.BSSID);
            LinearLayout apRow=new LinearLayout(this); apRow.setOrientation(1);
            apRow.setPadding(dp(34),dp(3),dp(4),dp(7));
            LinearLayout details=new LinearLayout(this); details.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout left=new LinearLayout(this); left.setOrientation(1);
            LinearLayout bandRow=new LinearLayout(this); bandRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView band=text(bandName(bandOf(ap.frequency)),15); bandRow.addView(band);
            if(active) {
                TextView badge=text("CONECTADO",11); badge.setTypeface(null,android.graphics.Typeface.BOLD);
                badge.setTextColor(c.good); badge.setPadding(dp(5),0,0,0); bandRow.addView(badge);
            }
            left.addView(bandRow);
            TextView mac=text(ap.BSSID==null?"MAC indisponível":ap.BSSID,13); mac.setTextColor(c.textSecondary); left.addView(mac);
            if(ap.SSID!=null&&!cleanSsid(ap.SSID).equals(ssid)) {
                TextView alternate=text("SSID: "+cleanSsid(ap.SSID),12); alternate.setTextColor(c.textMuted); left.addView(alternate);
            }
            LinearLayout right=new LinearLayout(this); right.setOrientation(1); right.setGravity(Gravity.END);
            TextView rssi=text(ap.level+" dBm",17); rssi.setGravity(Gravity.END); rssi.setTextColor(signalColor(ap.level)); right.addView(rssi);
            TextView channelInfo=text("Canal "+channel(ap.frequency)+" ("+width(ap.channelWidth)+" MHz)",13);
            channelInfo.setTextColor(c.textSecondary); right.addView(channelInfo);
            details.addView(left,new LinearLayout.LayoutParams(0,-2,1)); details.addView(right); apRow.addView(details);
            float strength=Math.max(0.06f,Math.min(1f,(ap.level+100f)/70f));
            LinearLayout meter=new LinearLayout(this); meter.setOrientation(LinearLayout.HORIZONTAL);
            meter.setBackground(roundRect(c.surfaceAlt,dp(4),c.surfaceAlt));
            View fill=new View(this); fill.setBackground(roundRect(signalColor(ap.level),dp(4),signalColor(ap.level)));
            meter.addView(fill,new LinearLayout.LayoutParams(0,dp(5),strength));
            meter.addView(new View(this),new LinearLayout.LayoutParams(0,dp(5),1f-strength));
            LinearLayout.LayoutParams meterLp=new LinearLayout.LayoutParams(-1,dp(5)); meterLp.topMargin=dp(5); apRow.addView(meter,meterLp);
            card.addView(apRow);
            if(index<accessPoints.size()-1) {
                View divider=new View(this); divider.setBackgroundColor(c.divider);
                LinearLayout.LayoutParams dividerLp=new LinearLayout.LayoutParams(-1,dp(1)); dividerLp.topMargin=dp(2); card.addView(divider,dividerLp);
            }
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(10); body.addView(card,lp);
    }
    // ---------- Identificação por rede e por equipamento ----------

    /** Paleta do espectro; cada rede (SSID) recebe sempre a mesma cor, no gráfico e na lista. */
    private static final int[] NETWORK_COLORS={0xff6eb9ff,0xfff28aba,0xff82e8d0,0xffa9a0ff,0xffffe878,0xffc4d96b,0xffffa6c5};
    /** Cor de cada rede, fixa enquanto o app estiver aberto (não troca a cada nova varredura). */
    private final Map<String,Integer> assignedNetworkColors=new HashMap<>();
    /** Redes novas recebem, por ordem de sinal, a primeira cor ainda não usada pelas redes visíveis. */
    private Map<String,Integer> networkColors() {
        Map<String,Integer> strongest=new HashMap<>();
        for(ScanResult ap:wifiNetworks) strongest.merge(networkKey(ap),ap.level,Math::max);
        List<String> order=new ArrayList<>(strongest.keySet());
        order.sort((a,b)->Integer.compare(strongest.get(b),strongest.get(a)));
        Map<Integer,Integer> inUse=new HashMap<>();
        for(String key:order) { Integer color=assignedNetworkColors.get(key); if(color!=null) inUse.merge(color,1,Integer::sum); }
        for(String key:order) {
            if(assignedNetworkColors.containsKey(key)) continue;
            int best=NETWORK_COLORS[0], fewest=Integer.MAX_VALUE;
            for(int color:NETWORK_COLORS) { int n=inUse.getOrDefault(color,0); if(n<fewest) { fewest=n; best=color; } }
            assignedNetworkColors.put(key,best); inUse.merge(best,1,Integer::sum);
        }
        return assignedNetworkColors;
    }
    private String networkKey(ScanResult ap) {
        String ssid=ap.SSID==null?"":cleanSsid(ap.SSID);
        return ssid.isEmpty()?"<oculto>:"+ap.BSSID:ssid;
    }
    /**
     * Equipamento físico: os rádios de um mesmo aparelho só mudam o último byte do BSSID. O bit "administrado
     * localmente" (MAC criado pelo roteador, ex.: 8e:… em vez de 8c:…) é zerado para juntar ao MAC de fábrica.
     */
    private String deviceKey(String bssid) {
        String family=bssidFamily(bssid);
        if(family==null) return "?"+bssid;
        try { int first=Integer.parseInt(family.substring(0,2),16)&~0x02; return String.format(Locale.ROOT,"%02X",first)+family.substring(2); }
        catch(NumberFormatException e) { return family; }
    }
    /** WPS anunciado pelo rádio (sem internet); null se o roteador não anunciar. */
    private WpsInfo wpsOf(ScanResult ap) {
        try {
            List<byte[]> vendor=new ArrayList<>();
            for(ScanResult.InformationElement e:ap.getInformationElements()) if(e.getId()==221) {
                java.nio.ByteBuffer b=e.getBytes().duplicate(); byte[] raw=new byte[b.remaining()]; b.get(raw); vendor.add(raw);
            }
            return WpsInfo.parse(vendor);
        } catch(RuntimeException e) { return null; }
    }
    /** Textos de fabricante pelo MAC que ainda aguardam a consulta: atualizados no lugar, sem redesenhar a lista. */
    private final Map<String,List<TextView>> pendingVendorViews=new HashMap<>();
    /**
     * Linha do equipamento: "ZTE · ZXHN F6645P". Modelo pelo WPS; fabricante pelo WPS ou, quando ele traz o chip
     * ou a operadora (Ralink, Claro-BR), pelo MAC de fábrica (OUI).
     */
    private TextView deviceLabelView(List<ScanResult> radios,String prefix,String suffix,int size) {
        String model="", maker="";
        for(ScanResult ap:radios) {
            WpsInfo w=wpsOf(ap); if(w==null) continue;
            if(model.isEmpty()) model=w.model();
            if(maker.isEmpty()) maker=w.maker();
        }
        final String finalModel=model;
        java.util.function.Function<String,String> compose=m->{
            String who=m==null||m.isEmpty()?"Fabricante não identificado":m;
            return prefix+(finalModel.isEmpty()?who+" · modelo não anunciado":who+" · "+finalModel)+suffix;
        };
        TextView view=text("",size);
        if(!maker.isEmpty()) { view.setText(compose.apply(maker)); return view; }
        String key=deviceKey(radios.get(0).BSSID);
        if(key.startsWith("?")) { view.setText(compose.apply("")); return view; }
        String oui=key.substring(0,8);
        String vendor=manufacturerFor(oui+":00:00:00");
        boolean pending=vendor.equals("Consultando…");
        boolean known=!pending&&!vendor.equals("Não identificado")&&!vendor.equals("Consulta indisponível")&&!vendor.equals("Não registrado");
        view.setText(compose.apply(pending?"Consultando fabricante…":known?WpsInfo.shortMaker(vendor):""));
        if(pending) { view.setTag(compose); pendingVendorViews.computeIfAbsent(oui,k->new ArrayList<>()).add(view); }
        return view;
    }
    /** Agrupa os rádios por equipamento, mantendo a ordem (mais forte primeiro). */
    private List<List<ScanResult>> byDevice(List<ScanResult> radios) {
        LinkedHashMap<String,List<ScanResult>> devices=new LinkedHashMap<>();
        for(ScanResult ap:radios) devices.computeIfAbsent(deviceKey(ap.BSSID),k->new ArrayList<>()).add(ap);
        List<List<ScanResult>> list=new ArrayList<>(devices.values());
        list.sort((a,b)->Integer.compare(strongestSignal(b),strongestSignal(a)));
        return list;
    }
    private int strongestSignal(List<ScanResult> accessPoints) {
        int strongest=-127;
        for(ScanResult ap:accessPoints) strongest=Math.max(strongest,ap.level);
        return strongest;
    }
    private void addWifiScanList(WifiInfo connected) {
        TextView label=text("Redes próximas",19); label.setTypeface(null,android.graphics.Typeface.BOLD); body.addView(label);
        LinkedHashMap<String,List<ScanResult>> bySsid=new LinkedHashMap<>();
        for(ScanResult ap:wifiNetworks) {
            if(selectedWifiBand!=0&&bandOf(ap.frequency)!=selectedWifiBand) continue;
            String ssid=ap.SSID==null?"":cleanSsid(ap.SSID);
            String key=ssid.isEmpty()?"<oculto>:"+String.valueOf(ap.BSSID):ssid;
            bySsid.computeIfAbsent(key,k->new ArrayList<>()).add(ap);
        }
        if(bySsid.isEmpty()) { note("Nenhuma rede retornada pelo Android. Verifique a permissão de localização e se o Wi-Fi está ligado."); return; }
        List<List<ScanResult>> groups=new ArrayList<>(bySsid.values());
        for(List<ScanResult> group:groups)
            Collections.sort(group,(a,b)->bandOf(a.frequency)==bandOf(b.frequency)?Integer.compare(b.level,a.level):Integer.compare(bandOf(a.frequency),bandOf(b.frequency)));
        Collections.sort(groups,(a,b)->Integer.compare(strongestSignal(b),strongestSignal(a)));
        Map<String,Integer> networkColor=networkColors();
        for(List<ScanResult> group:groups) {
            ScanResult strongest=group.get(0);
            boolean active=connected!=null&&connected.getBSSID()!=null&&group.stream().anyMatch(ap->connected.getBSSID().equalsIgnoreCase(ap.BSSID));
            String ssid=strongest.SSID==null||strongest.SSID.isEmpty()?"<oculto>":cleanSsid(strongest.SSID);
            // Faixa lateral com a mesma cor da rede no espectro.
            LinearLayout outer=new LinearLayout(this); outer.setBackground(roundRect(c.surface,dp(14),c.border)); outer.setClipToOutline(true);
            View stripe=new View(this); stripe.setBackgroundColor(networkColor.getOrDefault(networkKey(strongest),NETWORK_COLORS[0]));
            outer.addView(stripe,new LinearLayout.LayoutParams(dp(6),-1));
            LinearLayout card=new LinearLayout(this); card.setOrientation(1); card.setPadding(dp(12),dp(8),dp(12),dp(8));
            outer.addView(card,new LinearLayout.LayoutParams(0,-2,1));
            List<List<ScanResult>> devices=byDevice(group);
            LinearLayout heading=new LinearLayout(this); heading.setGravity(Gravity.CENTER_VERTICAL);
            TextView network=text(ssid,16); network.setTypeface(null,android.graphics.Typeface.BOLD); network.setMaxLines(1); network.setEllipsize(android.text.TextUtils.TruncateAt.END);
            heading.addView(network,new LinearLayout.LayoutParams(0,-2,1));
            String counts=(devices.size()>1?devices.size()+" equipamentos · ":"")+group.size()+" "+(group.size()==1?"rádio":"rádios");
            TextView count=text(counts,11); count.setTextColor(c.textMuted); heading.addView(count);
            card.addView(heading);
            for(List<ScanResult> device:devices) {
                boolean deviceActive=connected!=null&&connected.getBSSID()!=null&&device.stream().anyMatch(ap->connected.getBSSID().equalsIgnoreCase(ap.BSSID));
                TextView model=deviceLabelView(device,"⌂  ",deviceActive?"  •  CONECTADO":"",14);
                model.setTextColor(deviceActive?c.good:c.text); model.setPadding(0,dp(6),0,dp(1));
                card.addView(model);
            // Rádios do equipamento 2 por linha (ex.: 2,4 GHz | 5 GHz), cada um em 3 linhas curtas.
            LinearLayout pair=null;
            for(int i=0;i<device.size();i++) {
                ScanResult ap=device.get(i);
                if(i%2==0) {
                    if(i>0) { View line=new View(this); line.setBackgroundColor(c.divider); card.addView(line,new LinearLayout.LayoutParams(-1,dp(1))); }
                    pair=new LinearLayout(this); card.addView(pair,new LinearLayout.LayoutParams(-1,-2));
                } else {
                    View split=new View(this); split.setBackgroundColor(c.divider);
                    LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(dp(1),-1); slp.topMargin=dp(6); slp.bottomMargin=dp(6); pair.addView(split,slp);
                }
                LinearLayout cell=new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
                cell.setPadding(i%2==0?0:dp(10),dp(5),dp(6),dp(5));
                LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
                TextView band=text(bandName(bandOf(ap.frequency)),15); band.setTypeface(null,android.graphics.Typeface.BOLD); band.setPadding(0,0,0,0);
                boolean radioActive=connected!=null&&connected.getBSSID()!=null&&connected.getBSSID().equalsIgnoreCase(ap.BSSID)&&connected.getRssi()!=-127;
                int level=radioActive?connected.getRssi():ap.level;
                TextView signal=text(level+" dBm",15); signal.setTypeface(null,android.graphics.Typeface.BOLD);
                signal.setTextColor(signalColor(level)); signal.setGravity(Gravity.END); signal.setPadding(0,0,0,0);
                if(radioActive) trackLiveRssi(signal,ap.BSSID);
                top.addView(band,new LinearLayout.LayoutParams(0,-2,1)); top.addView(signal);
                TextView channelText=text("Canal "+channel(ap.frequency)+" · "+width(ap.channelWidth)+" MHz",14);
                channelText.setTextColor(c.textSecondary); channelText.setPadding(0,0,0,0);
                TextView bssid=text(ap.BSSID==null?"BSSID não informado":ap.BSSID,12);
                bssid.setTextColor(c.textSecondary); bssid.setPadding(0,0,0,0); bssid.setMaxLines(1);
                bssid.setTypeface(android.graphics.Typeface.MONOSPACE);
                cell.addView(top); cell.addView(channelText); cell.addView(bssid);
                long age=scanAgeSeconds(ap);
                if(!radioActive&&age>=60) {
                    TextView stale=text("leitura de "+(age<120?age+" s":age/60+" min")+" atrás",11);
                    stale.setTextColor(c.warn); stale.setPadding(0,0,0,0); cell.addView(stale);
                }
                pair.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
                if(i==device.size()-1&&i%2==0&&device.size()>1) pair.addView(new View(this),new LinearLayout.LayoutParams(0,1,1)); // ímpar: mantém as colunas
            }
            }
            if(active) outer.setOnClickListener(v->{wifiDetail=true;show(1);});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(8); body.addView(outer,lp);
        }
    }

    private final class SpectrumView extends View {
        private final int band; private final android.graphics.Paint paint=new android.graphics.Paint(3);
        SpectrumView(int band) { super(MainActivity.this); this.band=band; setLayerType(View.LAYER_TYPE_SOFTWARE,null); }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas); float w=getWidth(),h=getHeight(),left=dp(38),right=w-dp(8),top=dp(20),bottom=h-dp(34);
            float minF=band==1?2412:band==2?5180:5955, maxF=band==1?2484:band==2?5825:7115;
            float minDb=-95,maxDb=-35;
            paint.setStyle(android.graphics.Paint.Style.STROKE); paint.setStrokeWidth(dp(1)); paint.setColor(c.divider);
            for(int db=-40;db>=-90;db-=10) {float y=top+(maxDb-db)/(maxDb-minDb)*(bottom-top); canvas.drawLine(left,y,right,y,paint);}
            paint.setTextSize(dp(10)); paint.setColor(c.textMuted);
            for(int c=0;c<6;c++) {float y=top+(maxDb-(-40-c*10))/(maxDb-minDb)*(bottom-top); canvas.drawText(""+(-40-c*10),dp(2),y+dp(4),paint);}
            Map<String,Integer> networkColor=networkColors(); // mesma cor da faixa do cartão na lista
            for(ScanResult ap:wifiNetworks) {
                if(bandOf(ap.frequency)!=band) continue;
                float center=ap.frequency, span=20;
                if(ap.channelWidth==1) span=40; else if(ap.channelWidth==2) span=80; else if(ap.channelWidth==3||ap.channelWidth==4) span=160; else if(ap.channelWidth==5) span=320;
                float x1=left+(Math.max(minF,center-span/2)-minF)/(maxF-minF)*(right-left);
                float x2=left+(Math.min(maxF,center+span/2)-minF)/(maxF-minF)*(right-left);
                float y=top+(maxDb-Math.max(minDb,Math.min(maxDb,ap.level)))/(maxDb-minDb)*(bottom-top);
                float base=bottom; int color=networkColor.getOrDefault(networkKey(ap),NETWORK_COLORS[0]);
                android.graphics.Path path=new android.graphics.Path(); path.moveTo(x1,base); path.lineTo(x1+dp(5),y+dp(4)); path.lineTo(x2-dp(5),y+dp(4)); path.lineTo(x2,base); path.close();
                paint.setStyle(android.graphics.Paint.Style.FILL); paint.setColor((color&0x00ffffff)|0x33000000); canvas.drawPath(path,paint);
                paint.setStyle(android.graphics.Paint.Style.STROKE); paint.setStrokeWidth(dp(2)); paint.setColor(color); canvas.drawPath(path,paint);
            }
            paint.setStyle(android.graphics.Paint.Style.FILL); paint.setTextSize(dp(10)); paint.setColor(c.textMuted);
            int start=band==1?1:band==2?36:1, end=band==1?14:band==2?165:233;
            int step=band==1?1:band==2?20:32;
            for(int ch=start;ch<=end;ch+=step) {
                int freq=band==1?(ch==14?2484:2407+ch*5):band==2?5000+ch*5:5950+ch*5;
                float x=left+(freq-minF)/(maxF-minF)*(right-left);
                if(x>=left&&x<=right) canvas.drawText(""+ch,x-dp(4),h-dp(7),paint);
            }
        }
    }
    private String activeTransport(NetworkCapabilities nc) {
        if(nc==null) return "Indisponível";
        if(nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN";
        if(nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
        if(nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "Celular";
        if(nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet";
        return "Outra";
    }
    private String subnetMask(int prefix) {
        long mask=prefix==0?0:(0xffffffffL << (32-prefix)) & 0xffffffffL;
        return ((mask>>24)&255)+"."+((mask>>16)&255)+"."+((mask>>8)&255)+"."+(mask&255);
    }
    /** Botão pequeno de atalho, para o cabeçalho das abas. */
    private Button compactButton(String label,Runnable action) {
        Button b=new Button(this); b.setText(label); b.setAllCaps(false);
        b.setTextSize(11); b.setTextColor(c.textSecondary);
        b.setStateListAnimator(null); b.setElevation(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(dp(10),dp(6),dp(10),dp(6));
        b.setBackground(pressable(c.surface,c.border,dp(10)));
        b.setOnClickListener(v->{ try { action.run(); } catch(Exception e) { display("Erro: "+e.getMessage()); } });
        return b;
    }
    private Button button(String label, Runnable action) {
        Button b = new Button(this); b.setText(label); styleButton(b,false);
        b.setOnClickListener(v -> {
            try { action.run(); }
            catch(IllegalArgumentException e) { if(result!=null) { result.setVisibility(View.VISIBLE); result.setText(e.getMessage()); } }
            catch(Exception e) { display("Erro: "+e.getMessage()); }
        });
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(8);
        body.addView(b,lp); return b;
    }
    private EditText input(String hint, String value) {
        EditText e = new EditText(this); e.setSingleLine(true); e.setTextColor(c.text); e.setTextSize(15);
        e.setHintTextColor(c.textMuted); e.setHint(hint); e.setText(value);
        e.setBackground(roundRect(c.surface,dp(12),c.border)); e.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(12);
        body.addView(e,lp); return e;
    }
    /**
     * Rotação e mudança de tamanho de janela (tela dividida) não recriam a Activity (configChanges no manifesto):
     * só redesenha a aba atual, mantendo página do roteador, calculadora HFC e última etiqueta lida.
     */
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        if(!busy) show(tab);
    }
    private void show(int index) {
        // PING -t não segura a navegação: trocar de aba encerra o ping contínuo.
        if(continuousPing!=null&&index!=2) { stopContinuousPing(); continuousPing=null; busy=false; }
        if (busy) { Toast.makeText(this,"Aguarde o teste atual terminar.",Toast.LENGTH_SHORT).show(); return; }
        if(index!=3&&deviceDetail){deviceDetail=false;stopBonjourScan();}
        if(tab==7&&index!=7) leaveRouter();
        if(tab==8&&index!=8) leaveSpeedTest(); // sair da tela encerra o teste de velocidade
        if(index==7&&routerTarget==null) index=4; // após recriar a Activity os dados da etiqueta não são restaurados
        // Redesenho da própria aba Wi-Fi (busca automática): mantém a posição da rolagem.
        final int keepScroll=index==1&&tab==1&&pageScroll!=null?pageScroll.getScrollY():0;
        pageScroll=null; liveRssiViews.clear(); liveRssiBssid=null;
        if(index!=1&&wifiRescanTicker!=null) handler.removeCallbacks(wifiRescanTicker);
        tab = index;
        page = new LinearLayout(this); page.setOrientation(1); page.setBackgroundColor(c.bg);
        page.setPadding(dp(16),dp(12),dp(16),dp(8));
        page.setOnApplyWindowInsetsListener((v,insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(dp(16)+bars.left,dp(12)+bars.top,dp(16)+bars.right,dp(8)+bars.bottom); return insets;
        });
        addHeader(index);
        if(index==10||index==13) {
            ScrollView menuScroll=new ScrollView(this); menuScroll.setFillViewport(true); menuScroll.setVerticalScrollBarEnabled(false);
            body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); body.setPadding(0,dp(4),0,dp(20));
            menuScroll.addView(body);
            page.addView(menuScroll,new LinearLayout.LayoutParams(-1,0,1));
            setContentView(page);
            if(index==13) addCalculatorsHome(); else addMenuHome();
            return;
        }
        if(index==6||index==7||index==8||index==12) {
            // Calculadora, página do roteador e teste de velocidade rolam dentro do WebView; sem ScrollView nem puxar para atualizar.
            page.addView(index==6?hfcCalculator():index==12?gponCalculator():index==7?routerPage():speedTestPage(),new LinearLayout.LayoutParams(-1,0,1));
            addBottomNav(index);
            setContentView(page);
            return;
        }
        pullRefresh=new androidx.swiperefreshlayout.widget.SwipeRefreshLayout(this);
        pullRefresh.setColorSchemeColors(c.accent,c.link);
        pullRefresh.setProgressBackgroundColorSchemeColor(c.surface);
        pullRefresh.setOnRefreshListener(this::refreshCurrentTab);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.setVerticalScrollBarEnabled(false);
        // Textos selecionáveis são focáveis; sem isto a ScrollView rola sozinha até o primeiro deles.
        scroll.setFocusableInTouchMode(true); scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        body=new LinearLayout(this); body.setOrientation(1); body.setPadding(0,dp(4),0,dp(16)); scroll.addView(body);
        pageScroll=scroll;
        if(keepScroll>0) scroll.post(()->scroll.scrollTo(0,keepScroll));
        pullRefresh.addView(scroll,new android.view.ViewGroup.LayoutParams(-1,-1));
        page.addView(pullRefresh,new LinearLayout.LayoutParams(-1,0,1));
        addBottomNav(index);
        setContentView(page);
        if(index==11) { addVoipScreen(); return; }
        if(index==0) {
            addDeviceInfo();
            addClientCheckCard();
            addWifiStandards();
            Network active=cm.getActiveNetwork();
            NetworkCapabilities caps=active==null?null:cm.getNetworkCapabilities(active);
            LinkProperties props=active==null?null:cm.getLinkProperties(active);
            // Conexão no título da seção; dados agrupados por versão de IP em grade de 2 colunas.
            String connection=activeTransport(caps);
            if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                // getSSID() devolve o nome entre aspas ("CLARO_XXXX"): remove as aspas.
                WifiInfo wi=wm.getConnectionInfo(); if(wi!=null&&wi.getSSID()!=null&&!wi.getSSID().equals("<unknown ssid>")) connection+=" · "+wi.getSSID().replace("\"","");
            }
            section("CONEXÃO ATIVA · "+(props==null?"sem rede ativa":connection));

            List<String[]> v4=new ArrayList<>();
            v4.add(new String[]{"IP externo","Consultando…"});
            if(props!=null) {
                boolean hasV4=false;
                for(LinkAddress address:props.getLinkAddresses()) if(address.getAddress() instanceof Inet4Address) {
                    hasV4=true;
                    v4.add(new String[]{"Endereço local",address.getAddress().getHostAddress()+"/"+address.getPrefixLength()});
                    v4.add(new String[]{"Máscara",subnetMask(address.getPrefixLength())});
                }
                if(!hasV4) v4.add(new String[]{"Endereço local","N/A"});
                for(RouteInfo route:props.getRoutes()) if(route.isDefaultRoute()&&route.getGateway() instanceof Inet4Address) v4.add(new String[]{"Gateway",route.getGateway().getHostAddress()});
                int n=0;
                for(InetAddress dns:props.getDnsServers()) if(dns instanceof Inet4Address) v4.add(new String[]{"DNS "+(++n),dns.getHostAddress()});
            }
            section("IPv4");
            publicIpv4Value=infoGrid(v4).get(0);

            List<String[]> v6=new ArrayList<>();
            v6.add(new String[]{"IP externo","Consultando…","full"}); // IPv6 completo não cabe em meia linha
            if(props!=null) {
                boolean hasV6=false;
                for(LinkAddress address:props.getLinkAddresses()) if(address.getAddress() instanceof Inet6Address ip) {
                    hasV6=true;
                    v6.add(new String[]{ip.isLinkLocalAddress()?"Endereço local (link)":"Endereço global",ip.getHostAddress()});
                }
                if(!hasV6) v6.add(new String[]{"Endereço","Sem IPv6 nesta rede","full"});
                for(RouteInfo route:props.getRoutes()) if(route.isDefaultRoute()&&route.getGateway() instanceof Inet6Address) v6.add(new String[]{"Gateway",route.getGateway().getHostAddress()});
                int n=0;
                for(InetAddress dns:props.getDnsServers()) if(dns instanceof Inet6Address) v6.add(new String[]{"DNS "+(++n),dns.getHostAddress()});
            }
            section("IPv6");
            publicIpv6Value=infoGrid(v6).get(0);

            // O atalho de Wi-Fi agora fica no cabeçalho (junto ao título).
            button("Sobre o app",()->show(5));
        } else if(index==1) {
            loadWifiScanCache();
            WifiInfo connected=wm==null?null:wm.getConnectionInfo();
            if(wifiDetail) addWifiDetails(connected);
            else {
                addWifiBandFilters();
                addBandSteeringSummary();
                addSpectrumPanel(connected);
                addWifiScanList(connected);
            }
        } else if(index==2) {
            // Teste de velocidade em primeiro: é o teste mais usado em campo.
            // Três testes na mesma linha: Brasil Banda Larga e Speedtest CLI Android rodam no app; Speedtest abre o app da Ookla.
            LinearLayout speedRow=new LinearLayout(this);
            Button bbl=primary(button("Brasil Banda Larga",()->show(8)));
            Button cli=primary(button("Speedtest CLI Android",()->startActivity(new Intent(this,SpeedtestClaroActivity.class))));
            Button ookla=button("Speedtest (Ookla)",this::openSpeedtest);
            body.removeView(bbl); body.removeView(cli); body.removeView(ookla);
            LinearLayout.LayoutParams b1=new LinearLayout.LayoutParams(0,-2,1), b2=new LinearLayout.LayoutParams(0,-2,1), b3=new LinearLayout.LayoutParams(0,-2,1);
            b2.leftMargin=dp(4); b2.rightMargin=dp(4);
            speedRow.addView(bbl,b1); speedRow.addView(cli,b2); speedRow.addView(ookla,b3);
            LinearLayout.LayoutParams srl=new LinearLayout.LayoutParams(-1,-2); srl.topMargin=dp(8); body.addView(speedRow,srl);
            note("Teste de velocidade: Brasil Banda Larga (medidor oficial EAQ/Anatel) abre aqui dentro do app. Speedtest abre o app da Ookla; para medir contra a Claro, toque no servidor e busque \"Claro\". O botão Speedtest CLI Android mede aqui dentro, no servidor Claro da cidade escolhida.");
            button("Band steering (2,4 × 5 GHz)",()->startActivity(new Intent(this,BandSteeringActivity.class)));
            addLatencyPanel();
            EditText host=input("IP ou domínio","1.1.1.1");
            // Campos lidos e validados na thread de UI; o job em segundo plano recebe só valores prontos.
            // Ping (4 pacotes), PING -t (contínuo até Parar) e Traceroute lado a lado.
            LinearLayout pingRow=new LinearLayout(this);
            Button pingOnce=primary(button("Ping",()->{String h=validHost(host); runJob(()->ping(h));}));
            continuousPingButton=button(continuousPing!=null?"Parar":"PING -t",()->toggleContinuousPing(host));
            Button traceroute=button("Traceroute",()->{String h=validHost(host); runJob(()->trace(h));});
            body.removeView(pingOnce); body.removeView(continuousPingButton); body.removeView(traceroute);
            LinearLayout.LayoutParams pl=new LinearLayout.LayoutParams(0,-2,1), pm=new LinearLayout.LayoutParams(0,-2,1), pr=new LinearLayout.LayoutParams(0,-2,1);
            pm.leftMargin=dp(4); pm.rightMargin=dp(4);
            pingRow.addView(pingOnce,pl); pingRow.addView(continuousPingButton,pm); pingRow.addView(traceroute,pr);
            LinearLayout.LayoutParams prl=new LinearLayout.LayoutParams(-1,-2); prl.topMargin=dp(8); body.addView(pingRow,prl);
            note("PING -t: contínuo, 1 pacote por segundo, com perda e tempos (mín/méd/máx) até tocar em Parar. Para sozinho ao sair da aba ou do app.");
            primary(button("Visual Trace · mapa opcional",()->startActivity(new Intent(this,VisualTraceActivity.class))));
            note("Visual Trace: mostra saltos ICMP com TTL crescente em IPv4 ou IPv6. A localização aproximada é opcional e envia IPs públicos a um serviço externo; os traços não indicam o caminho físico.");
            // Três ações na mesma linha: TCP e UDP varrem PORTAS_PADRAO; o tráfego vai para a 8080.
            LinearLayout portRow=new LinearLayout(this);
            Button scanTcp=primary(button("TCP",()->{String h=validHost(host); runPortScan(h,false);}));
            Button scanUdp=button("UDP",()->{String h=validHost(host); runPortScan(h,true);});
            Button traffic=button("Gerar tráfego",()->{String h=validHost(host); showTrafficDialog(h);});
            body.removeView(scanTcp); body.removeView(scanUdp); body.removeView(traffic);
            LinearLayout.LayoutParams q1=new LinearLayout.LayoutParams(0,-2,1), q2=new LinearLayout.LayoutParams(0,-2,1), q3=new LinearLayout.LayoutParams(0,-2,1);
            q2.leftMargin=dp(4); q2.rightMargin=dp(4);
            portRow.addView(scanTcp,q1); portRow.addView(scanUdp,q2); portRow.addView(traffic,q3);
            LinearLayout.LayoutParams prl2=new LinearLayout.LayoutParams(-1,-2); prl2.topMargin=dp(8); body.addView(portRow,prl2);
            note("Portas testadas: 22, 53, 80, 443, 445, 554, 8080 e 8443. TCP confirma aberta/fechada pela resposta do host; UDP só mostra aberta quando o serviço responde. Gerar tráfego envia MB por TCP ou UDP para a porta 8080. Use apenas em alvos sob sua administração.");
        } else if(index==3) {
            if(deviceDetail&&selectedDevice!=null) addDeviceDetailUi(selectedDevice);
            else addDeviceScanUi();
        } else if(index==4) {
            addCameraUi();
        } else if(index==5) {
            addAboutUi();
        } else if(index==9) {
            addRoomSurveyUi();
        }
        result=text("",13); result.setVisibility(View.GONE);
        result.setTypeface(android.graphics.Typeface.MONOSPACE); result.setTextIsSelectable(true);
        result.setBackground(roundRect(c.surfaceAlt,dp(12),c.border)); result.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout.LayoutParams resultLp=new LinearLayout.LayoutParams(-1,-2); resultLp.topMargin=dp(12); result.setLayoutParams(resultLp);
        if(index==0||index==1||index==3||index==4||index==5||index==9) result.setVisibility(View.GONE); // Câmera: aparece só com resultado
        body.addView(result);
        if(index==1&&!wifiDetail) {
            // Antes só a primeira entrada na aba buscava; depois a lista ficava presa no cache do Android
            // (RSSI antigo) até fechar o app. Agora busca ao entrar, se a última busca tiver mais de 35 s.
            if(SystemClock.elapsedRealtime()-lastWifiScanRequestMs>=WIFI_RESCAN_MS) handler.post(this::scanWifi);
            scheduleWifiRescan();
        }
        if(index==0) refreshPublicAddresses();
        // Volta para a lista sem varrer de novo; puxar para baixo faz nova varredura.
        if(index==3&&!deviceDetail) {
            if(lastScanOutput!=null&&!deviceScanRunning) renderDeviceScanResults(lastScanOutput);
            else handler.post(()->startDeviceScan(false));
        }
    }
    // ---------- Calculadoras HFC e G-PON (assets/hfc e assets/gpon) ----------
    // HFC: cópia de github.com/fbrendler/calculadora-hfc; G-PON: cópia de github.com/fbrendler/gpon-calculator-fbrendler.
    // Ambas embarcadas no APK (funcionam sem internet) com o layout mobile e o visual do app.

    /** Mantidas entre trocas de aba para não perder os valores digitados. */
    private android.webkit.WebView hfcWeb, gponWeb;
    private android.view.View hfcCalculator() {
        if(hfcWeb==null) hfcWeb=calculatorWebView("hfc");
        return calculatorFrame(hfcWeb);
    }
    private android.view.View gponCalculator() {
        if(gponWeb==null) gponWeb=calculatorWebView("gpon");
        return calculatorFrame(gponWeb);
    }
    private android.webkit.WebView calculatorWebView(String folder) {
        android.webkit.WebView web=new android.webkit.WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setBackgroundColor(Color.parseColor("#f7f7f7"));
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view,android.webkit.WebResourceRequest request) {
                String url=request.getUrl().toString();
                if(url.startsWith("file:///android_asset/")) return false;
                openExternal(url,null); // Relatar problema / página do projeto abrem no navegador
                return true;
            }
        });
        web.loadUrl("file:///android_asset/"+folder+"/index.html");
        return web;
    }
    private android.view.View calculatorFrame(android.webkit.WebView web) {
        if(web.getParent() instanceof android.view.ViewGroup parent) parent.removeView(web);
        web.setBackground(null);
        android.widget.FrameLayout frame=new android.widget.FrameLayout(this);
        frame.setBackground(roundRect(Color.parseColor("#f7f7f7"),dp(14),c.border));
        frame.setClipToOutline(true); frame.setPadding(dp(1),dp(1),dp(1),dp(1));
        frame.addView(web,new android.widget.FrameLayout.LayoutParams(-1,-1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-1); lp.bottomMargin=dp(8);
        frame.setLayoutParams(lp);
        return frame;
    }
    private void refreshCurrentTab() {
        if(busy) {
            if(pullRefresh!=null) pullRefresh.setRefreshing(false);
            Toast.makeText(this,"Aguarde a operação atual terminar.",Toast.LENGTH_SHORT).show();
            return;
        }
        switch(tab) {
            case 0 -> show(0);
            case 1 -> scanWifi();
            case 2 -> show(2);
            case 3 -> { if(deviceDetail&&selectedDevice!=null) show(3); else startDeviceScan(true); }
            case 4 -> show(4);
            default -> { if(pullRefresh!=null) pullRefresh.setRefreshing(false); }
        }
    }
    private void addDeviceScanUi() {
        // Atalho para o sinal por cômodo (mapa do Wi-Fi no imóvel).
        LinearLayout rooms=new LinearLayout(this); rooms.setGravity(Gravity.CENTER_VERTICAL);
        rooms.setPadding(dp(14),dp(10),dp(14),dp(10)); rooms.setBackground(pressable(c.surface,c.border,dp(14)));
        LinearLayout roomsText=new LinearLayout(this); roomsText.setOrientation(LinearLayout.VERTICAL);
        TextView roomsTitle=text("Sinal por cômodo",16); roomsTitle.setTypeface(null,android.graphics.Typeface.BOLD); roomsTitle.setPadding(0,0,0,0);
        TextView roomsSub=text(roomPoints.isEmpty()?"Meça o Wi-Fi em cada ponto do imóvel e compare":roomPoints.size()+" "+(roomPoints.size()==1?"ponto medido":"pontos medidos")+" · toque para continuar",12);
        roomsSub.setTextColor(c.textSecondary); roomsSub.setPadding(0,0,0,0);
        roomsText.addView(roomsTitle); roomsText.addView(roomsSub);
        TextView roomsArrow=text("›",22); roomsArrow.setTextColor(c.textSecondary);
        rooms.addView(roomsText,new LinearLayout.LayoutParams(0,-2,1)); rooms.addView(roomsArrow);
        rooms.setOnClickListener(v->show(9));
        LinearLayout.LayoutParams roomsLp=new LinearLayout.LayoutParams(-1,-2); roomsLp.bottomMargin=dp(8); body.addView(rooms,roomsLp);

        LinearLayout selector=new LinearLayout(this); selector.setGravity(Gravity.CENTER_VERTICAL);
        selector.setPadding(dp(6),dp(5),dp(6),dp(5));
        selector.setBackground(roundRect(c.surfaceAlt,dp(14),c.border));
        LinearLayout wifi=new LinearLayout(this); wifi.setGravity(Gravity.CENTER);
        wifi.setPadding(dp(12),dp(5),dp(12),dp(5));
        wifi.setBackground(roundRect(c.surface,dp(10),c.border));
        TextView icon=text("◉ ",16); icon.setTextColor(c.accent);
        TextView label=text("Wi-Fi",14); label.setTextColor(c.accent); label.setTypeface(null,android.graphics.Typeface.BOLD);
        wifi.addView(icon); wifi.addView(label);
        selector.addView(wifi,new LinearLayout.LayoutParams(-1,-2));
        body.addView(selector);

        LinearLayout titleRow=new LinearLayout(this); titleRow.setGravity(Gravity.CENTER_VERTICAL);
        deviceCount=text("Dispositivos (0)",16); deviceCount.setTypeface(null,android.graphics.Typeface.BOLD);
        TextView sort=text("↕",20); sort.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        titleRow.addView(deviceCount,new LinearLayout.LayoutParams(0,-2,1)); titleRow.addView(sort);
        LinearLayout.LayoutParams titleLp=new LinearLayout.LayoutParams(-1,-2); titleLp.topMargin=dp(10); body.addView(titleRow,titleLp);
        deviceList=new LinearLayout(this); deviceList.setOrientation(LinearLayout.VERTICAL); body.addView(deviceList);
        addDeviceScanMessage("Preparando varredura Wi-Fi…");
        note("A varredura identifica somente dispositivos que respondem na rede local. Clientes silenciosos ou isolados podem não aparecer. Puxe para baixo para varrer de novo.");
        note("MAC, fabricante e modelo aparecem quando o equipamento responde a NetBIOS, UPnP ou Bonjour; o Android não permite que apps leiam a tabela ARP. Fabricante pela OUI: são enviados apenas os 3 primeiros bytes do MAC ao macvendors.com.");
    }
    private void addDeviceScanMessage(String message) {
        if(deviceList==null) return;
        TextView status=text(message,13); status.setTextColor(c.textSecondary);
        status.setPadding(dp(12),dp(10),dp(12),dp(10)); deviceList.addView(status);
    }
    private void startDeviceScan(boolean fromPull) {
        if(deviceScanRunning) {
            if(fromPull&&pullRefresh!=null) pullRefresh.setRefreshing(false);
            if(!fromPull&&lastScanOutput!=null&&deviceList!=null) renderDeviceScanResults(lastScanOutput);
            return;
        }
        deviceScanRunning=true;
        androidx.swiperefreshlayout.widget.SwipeRefreshLayout refreshAtStart=fromPull?pullRefresh:null;
        if(fromPull&&refreshAtStart!=null) refreshAtStart.setRefreshing(true);
        if(deviceList!=null) { deviceList.removeAllViews(); addDeviceScanMessage("Procurando dispositivos na rede Wi-Fi…"); }
        deviceInfo.clear(); lastScanOutput=null;
        scanWorker.execute(()-> {
            String output;
            try { output=discover(); }
            catch(Exception e) { output="Varredura não concluída: "+e.getClass().getSimpleName()+" • "+e.getMessage(); }
            final String scanOutput=output;
            final boolean identify=scanOutput.startsWith("Sub-rede:");
            List<String> addresses=new ArrayList<>();
            for(DeviceEntry d:parseDeviceEntries(scanOutput)) if(!d.evidence.contains("este aparelho")) addresses.add(d.address);
            // 1ª etapa: mostra os IPs que responderam assim que a sondagem termina.
            runOnUiThread(()-> {
                if(refreshAtStart!=null) refreshAtStart.setRefreshing(false);
                if(!identify) deviceScanRunning=false;
                identifyingDevices=identify;
                lastScanOutput=scanOutput;
                report.append("\n[ Varredura Wi-Fi ]\n").append(scanOutput).append('\n');
                if(report.length()>100000) report.delete(0,report.length()-100000);
                if(isDestroyed()||tab!=3||deviceList==null||deviceDetail) return;
                renderDeviceScanResults(scanOutput);
            });
            if(!identify) return;
            // 2ª etapa: pergunta aos equipamentos quem são (NetBIOS, UPnP, Bonjour).
            Map<String,DeviceInfo> found=Collections.emptyMap();
            try {
                Network network=cm.getActiveNetwork();
                if(network!=null) found=new DeviceIdentifier(network,getSystemService(NsdManager.class),probes).identify(addresses);
            } catch(InterruptedException e) { return; }
            catch(Exception ignored) { }
            final Map<String,DeviceInfo> identified=found;
            runOnUiThread(()-> {
                deviceScanRunning=false; identifyingDevices=false;
                deviceInfo.clear(); deviceInfo.putAll(identified);
                appendIdentificationReport(identified);
                if(isDestroyed()||tab!=3) return;
                if(deviceDetail) { if(selectedDevice!=null&&identified.containsKey(selectedDevice.address)) show(3); }
                else if(deviceList!=null) renderDeviceScanResults(scanOutput);
            });
        });
    }
    private ArrayList<DeviceEntry> parseDeviceEntries(String output) {
        ArrayList<DeviceEntry> devices=new ArrayList<>();
        for(String line:output.split("\\n")) {
            int separator=line.indexOf(" • ");
            if(separator<=0) continue;
            String address=line.substring(0,separator).trim();
            if(!address.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) continue;
            devices.add(new DeviceEntry(address,line.substring(separator+3).trim()));
        }
        return devices;
    }
    private void appendIdentificationReport(Map<String,DeviceInfo> identified) {
        if(identified.isEmpty()) return;
        StringBuilder s=new StringBuilder("\n[ Identificação NetBIOS / UPnP / Bonjour ]\n");
        ArrayList<String> ips=new ArrayList<>(identified.keySet());
        ips.sort((a,b)->Long.compare(NetUtils.ipv4ToLong(a),NetUtils.ipv4ToLong(b)));
        for(String ip:ips) {
            DeviceInfo id=identified.get(ip);
            s.append(ip);
            if(id.mac()!=null) s.append(" • ").append(id.mac()).append(NetUtils.isRandomMac(id.mac())?" (aleatório)":"");
            if(id.name()!=null) s.append(" • ").append(id.name());
            if(id.product()!=null) s.append(" • ").append(id.product());
            s.append(" • fonte: ").append(id.sources()).append('\n');
        }
        report.append(s);
        if(report.length()>100000) report.delete(0,report.length()-100000);
    }
    /** Chamado quando chega um fabricante pela OUI: atualiza a lista ou o detalhe sem varrer de novo. */
    private void refreshDeviceVendors() {
        if(deviceDetail) {
            DeviceInfo id=selectedDevice==null?null:deviceInfo.get(selectedDevice.address);
            if(deviceVendorValue!=null&&id!=null&&id.mac()!=null) deviceVendorValue.setText(vendorLabel(id.mac()));
        } else if(deviceList!=null&&lastScanOutput!=null) renderDeviceScanResults(lastScanOutput);
    }
    private String vendorLabel(String mac) {
        return NetUtils.isRandomMac(mac)?"MAC aleatório (privado)":manufacturerFor(mac);
    }
    private String deviceTitle(DeviceEntry device,String gateway) {
        DeviceInfo id=deviceInfo.get(device.address);
        String named=id==null?null:id.name()!=null?id.name():id.product();
        if(device.address.equals(gateway)) return named==null?"Gateway":"Gateway • "+named;
        if(device.evidence.contains("este aparelho")) return "Este aparelho";
        return named==null?"Genérico":named;
    }
    /** Linha de identificação da lista: produto (se o título já é o nome) e MAC com fabricante da OUI. */
    private String identityLine(DeviceInfo id) {
        if(id==null) return null;
        ArrayList<String> parts=new ArrayList<>();
        String product=id.product();
        if(id.name()!=null&&product!=null&&!product.equals(id.name())) parts.add(product);
        if(id.mac()!=null) parts.add(id.mac()+" • "+vendorLabel(id.mac()));
        return parts.isEmpty()?null:String.join("  •  ",parts);
    }
    private void renderDeviceScanResults(String output) {
        deviceList.removeAllViews();
        ArrayList<DeviceEntry> devices=parseDeviceEntries(output);
        Set<String> listed=new HashSet<>();
        for(DeviceEntry d:devices) listed.add(d.address);
        // Equipamentos que ignoraram TCP/ICMP mas se anunciaram por UPnP ou Bonjour.
        for(Map.Entry<String,DeviceInfo> e:deviceInfo.entrySet())
            if(!listed.contains(e.getKey())) devices.add(new DeviceEntry(e.getKey(),"respondeu somente a "+e.getValue().sources()));
        devices.sort((a,b)->Long.compare(NetUtils.ipv4ToLong(a.address),NetUtils.ipv4ToLong(b.address)));
        deviceCount.setText("Dispositivos ("+devices.size()+")");
        if(identifyingDevices) addDeviceScanMessage("Identificando equipamentos por NetBIOS, UPnP e Bonjour…");
        if(devices.isEmpty()) {
            String message=output.startsWith("Sub-rede:")?"Nenhum dispositivo respondeu à varredura.":output;
            addDeviceScanMessage(message);
            return;
        }
        String gateway=defaultGatewayAddress();
        for(DeviceEntry device:devices) {
            boolean isGateway=device.address.equals(gateway);
            boolean isSelf=device.evidence.contains("este aparelho");
            LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10),dp(6),dp(8),dp(6));
            TextView icon=text(isGateway?"⌂":"▣",20); icon.setGravity(Gravity.CENTER);
            icon.setTextColor(isGateway?c.accent:c.textMuted);
            row.addView(icon,new LinearLayout.LayoutParams(dp(34),dp(42)));
            LinearLayout info=new LinearLayout(this); info.setOrientation(LinearLayout.VERTICAL);
            TextView name=text(deviceTitle(device,gateway),14);
            name.setTextColor(c.text); name.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)); name.setMaxLines(1); name.setEllipsize(android.text.TextUtils.TruncateAt.END); info.addView(name);
            String identity=identityLine(deviceInfo.get(device.address));
            if(identity!=null) {
                TextView idLine=text(identity,12); idLine.setTextColor(c.link); idLine.setPadding(0,0,0,0);
                idLine.setMaxLines(2); idLine.setEllipsize(android.text.TextUtils.TruncateAt.END); info.addView(idLine);
            }
            TextView evidence=text(device.evidence,11); evidence.setTextColor(c.textMuted);
            evidence.setMaxLines(1); evidence.setEllipsize(android.text.TextUtils.TruncateAt.END); info.addView(evidence);
            row.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            TextView address=text(device.address,12); address.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            address.setTextColor(c.textSecondary); row.addView(address);
            TextView arrow=text("›",21); arrow.setPadding(dp(6),0,0,0); arrow.setTextColor(c.textMuted); row.addView(arrow);
            row.setOnClickListener(v->{selectedDevice=device;deviceDetail=true;show(3);});
            deviceList.addView(row);
            View divider=new View(this); divider.setBackgroundColor(c.divider); deviceList.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        }
    }
    private void addDeviceDetailUi(DeviceEntry device) {
        LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back=text("‹",30); back.setOnClickListener(v->{stopBonjourScan();deviceDetail=false;show(3);});
        top.addView(back,new LinearLayout.LayoutParams(dp(44),-2));
        TextView title=text("Detalhes do Dispositivo",18); title.setGravity(Gravity.CENTER); title.setTypeface(null,android.graphics.Typeface.BOLD);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1)); top.addView(new View(this),new LinearLayout.LayoutParams(dp(44),1)); body.addView(top);

        TextView glyph=text("▣",42); glyph.setGravity(Gravity.CENTER); glyph.setTextColor(c.accent); body.addView(glyph,new LinearLayout.LayoutParams(-1,dp(62)));
        TextView kind=text(deviceTitle(device,defaultGatewayAddress()),15); kind.setGravity(Gravity.CENTER); kind.setTextColor(c.textSecondary); body.addView(kind);

        section("Identificação");
        deviceVendorValue=null;
        DeviceInfo id=deviceInfo.get(device.address);
        if(id==null) note(identifyingDevices?"Identificação em andamento…":"O equipamento não respondeu a NetBIOS, UPnP nem Bonjour. O Android não permite que apps leiam o MAC pela tabela ARP.");
        else {
            if(id.name()!=null) infoRow("Nome",id.name());
            if(id.manufacturer()!=null) infoRow("Fabricante (anunciado)",id.manufacturer());
            if(id.model()!=null) infoRow("Modelo",id.model());
            if(id.mac()!=null) { infoRow("Endereço MAC",id.mac()); deviceVendorValue=infoRow("Fabricante (OUI)",vendorLabel(id.mac())); }
            else infoRow("Endereço MAC","Não anunciado");
            infoRow("Fonte",id.sources());
        }

        section("Rede");
        infoRow("Endereço IP",device.address);
        TextView ping=infoRow("Ping","Verificando…");
        TextView loss=infoRow("Perda de Pacotes","Verificando…");
        worker.execute(()->{
            String output=""; try { output=command(Arrays.asList("/system/bin/ping","-n","-c","4","-W","2",device.address),11); } catch(Exception ignored) { }
            java.util.regex.Matcher avg=java.util.regex.Pattern.compile("=\\s*([0-9.]+)/([0-9.]+)/([0-9.]+)").matcher(output);
            java.util.regex.Matcher packetLoss=java.util.regex.Pattern.compile("([0-9]+(?:\\.[0-9]+)?)%\\s*packet loss").matcher(output);
            String pingText=avg.find()?avg.group(2)+" ms":"Sem resposta";
            String lossText=packetLoss.find()?(Double.parseDouble(packetLoss.group(1))==0?"Sem Perda de Pacotes":packetLoss.group(1)+"%") : "Sem resposta";
            final String p=pingText,l=lossText; runOnUiThread(()->{if(deviceDetail&&selectedDevice==device&&!isDestroyed()){ping.setText(p);loss.setText(l);}});
        });

        section("Bonjour");
        deviceBonjourResults=text("Buscando serviços na rede local…",14); deviceBonjourResults.setPadding(dp(14),dp(10),dp(14),dp(10)); body.addView(deviceBonjourResults);
        section("Portas Abertas");
        TextView scan=text("Escanear Portas",14); scan.setTextColor(c.onAccent); scan.setGravity(Gravity.CENTER); scan.setTypeface(null,android.graphics.Typeface.BOLD); scan.setBackground(pressable(c.accent,c.accent,dp(12))); scan.setPadding(dp(14),dp(12),dp(14),dp(12));
        scan.setOnClickListener(v->scanDevicePorts(device)); body.addView(scan,new LinearLayout.LayoutParams(-1,-2));
        devicePortResults=text("A varredura testa portas TCP comuns; filtros podem ocultar serviços.",13); devicePortResults.setTextColor(c.textSecondary); body.addView(devicePortResults);
        note("Ping, Bonjour e portas dependem das respostas do dispositivo e das regras da rede. Um resultado vazio não prova que o serviço esteja ausente.");
        startBonjourScan(device);
    }
    private void scanDevicePorts(DeviceEntry device) {
        if(devicePortResults==null) return;
        devicePortResults.setText("Verificando portas TCP comuns…");
        worker.execute(()->{
            String value; try { value=portScan(device.address,NetUtils.parsePorts("22,53,80,443,445,554,631,1900,2869,5357,5555,8008,8009,8080,8443,9000")); }
            catch(Exception e) { value="Falha ao verificar portas: "+e.getMessage(); }
            String finalValue=value; runOnUiThread(()->{if(deviceDetail&&selectedDevice==device&&!isDestroyed()&&devicePortResults!=null)devicePortResults.setText(finalValue);});
        });
    }
    private void startBonjourScan(DeviceEntry device) {
        stopBonjourScan();
        nsdManager=getSystemService(NsdManager.class); if(nsdManager==null){deviceBonjourResults.setText("Descoberta Bonjour indisponível.");return;}
        int token=++bonjourToken; bonjourFound.clear();
        String[] types={"_matter._tcp.","_amzn-wplay._tcp.","_airplay._tcp.","_googlecast._tcp.","_http._tcp.","_ipp._tcp.","_smb._tcp."};
        scanBonjourType(device,types,0,token);
    }
    private void scanBonjourType(DeviceEntry device,String[] types,int index,int token) {
        if(token!=bonjourToken||index>=types.length){
            if(token==bonjourToken&&deviceBonjourResults!=null&&bonjourFound.isEmpty())deviceBonjourResults.setText("Nenhum serviço Bonjour correspondente respondeu.");
            return;
        }
        try {
            NsdManager.DiscoveryListener listener=new NsdManager.DiscoveryListener(){
                @Override public void onDiscoveryStarted(String type) { }
                @Override public void onServiceFound(NsdServiceInfo service) {
                    try { nsdManager.resolveService(service,new NsdManager.ResolveListener(){
                        @Override public void onResolveFailed(NsdServiceInfo info,int code) { }
                        @Override public void onServiceResolved(NsdServiceInfo info) {
                            InetAddress host=info.getHost();
                            if(host!=null&&device.address.equals(host.getHostAddress())) {
                                String item=info.getServiceName()+"  •  Port: "+info.getPort();
                                if(bonjourFound.add(item))runOnUiThread(()->{if(deviceDetail&&selectedDevice==device&&deviceBonjourResults!=null)deviceBonjourResults.setText(String.join("\n",bonjourFound));});
                            }
                        }
                    }); } catch(Exception ignored) { }
                }
                @Override public void onServiceLost(NsdServiceInfo service) { }
                @Override public void onDiscoveryStopped(String type) { }
                @Override public void onStartDiscoveryFailed(String type,int code) { try{nsdManager.stopServiceDiscovery(this);}catch(Exception ignored){} }
                @Override public void onStopDiscoveryFailed(String type,int code) { try{nsdManager.stopServiceDiscovery(this);}catch(Exception ignored){} }
            };
            activeBonjourListener=listener; nsdManager.discoverServices(types[index],NsdManager.PROTOCOL_DNS_SD,listener);
            handler.postDelayed(()->{
                if(token!=bonjourToken)return;
                try{nsdManager.stopServiceDiscovery(listener);}catch(Exception ignored){}
                if(activeBonjourListener==listener)activeBonjourListener=null;
                handler.postDelayed(()->scanBonjourType(device,types,index+1,token),250);
            },1300);
        } catch(Exception e) { handler.postDelayed(()->scanBonjourType(device,types,index+1,token),250); }
    }
    private void stopBonjourScan() {
        bonjourToken++;
        if(nsdManager!=null&&activeBonjourListener!=null){try{nsdManager.stopServiceDiscovery(activeBonjourListener);}catch(Exception ignored){} activeBonjourListener=null;}
    }
    private void addLatencyPanel() {
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12),dp(8),dp(12),dp(8));
        card.setBackground(roundRect(c.surface,dp(14),c.border));
        // Título e seletor IPv4 | IPv6 na mesma linha: tocar numa versão mede de novo só por ela.
        LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading=text("Latência de Rede",17); heading.setTypeface(null,android.graphics.Typeface.BOLD);
        top.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        TextView v4=text("IPv4",13), v6=text("IPv6",13);
        for(TextView chip:new TextView[]{v4,v6}) {
            chip.setGravity(Gravity.CENTER); chip.setTypeface(null,android.graphics.Typeface.BOLD);
            chip.setPadding(dp(14),dp(6),dp(14),dp(6));
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-2,-2); clp.leftMargin=dp(6); top.addView(chip,clp);
        }
        card.addView(top);
        TextView hint=text("1 pacote por destino · toque em IPv4 ou IPv6 para medir de novo",11);
        hint.setTextColor(c.textMuted); hint.setPadding(0,dp(2),0,dp(6)); card.addView(hint);
        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        // Gateway primeiro: é a referência da rede local antes dos destinos na internet.
        String[] names={"Gateway","Google","Facebook","X"};
        String[] icons={"⌂","G","f","X"};
        int[] colors={0xff6b7280,0xff4285f4,0xff1877f2,0xff2b2b2b};
        String[] targets={null,"google.com","facebook.com","x.com"}; // null = gateway da versão escolhida
        TextView[] readings=new TextView[names.length];
        TextView[] addresses=new TextView[names.length];
        for(int i=0;i<names.length;i++) {
            LinearLayout tile=new LinearLayout(this); tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView icon=text(icons[i],17); icon.setGravity(Gravity.CENTER);
            icon.setTextColor(Color.WHITE); icon.setBackground(roundRect(colors[i],dp(7),colors[i]));
            LinearLayout.LayoutParams iconLp=new LinearLayout.LayoutParams(dp(36),dp(32));
            iconLp.bottomMargin=dp(3); tile.addView(icon,iconLp);
            TextView name=text(names[i],10); name.setGravity(Gravity.CENTER);
            name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setTextColor(c.textSecondary); tile.addView(name);
            // IP realmente medido (a versão escolhida), para o técnico conferir o destino.
            TextView address=text("",9); address.setGravity(Gravity.CENTER); address.setTextColor(c.textMuted);
            address.setTypeface(android.graphics.Typeface.MONOSPACE); address.setMaxLines(2); addresses[i]=address; tile.addView(address);
            TextView value=text("…",12); value.setGravity(Gravity.CENTER);
            value.setTextColor(c.good); readings[i]=value; tile.addView(value);
            row.addView(tile,new LinearLayout.LayoutParams(0,-2,1));
        }
        card.addView(row);
        LinearLayout.LayoutParams cardLp=new LinearLayout.LayoutParams(-1,-2); cardLp.bottomMargin=dp(10);
        body.addView(card,cardLp);

        Runnable paintChips=()-> {
            v4.setTextColor(latencyIpv6?c.textSecondary:c.text); v4.setBackground(latencyIpv6?pressable(c.surface,c.border,dp(14)):pressable(c.surfaceAlt,c.border,dp(14)));
            v6.setTextColor(latencyIpv6?c.text:c.textSecondary); v6.setBackground(latencyIpv6?pressable(c.surfaceAlt,c.border,dp(14)):pressable(c.surface,c.border,dp(14)));
        };
        Runnable measure=()-> {
            paintChips.run();
            boolean ipv6=latencyIpv6;
            int request=++latencyRequest;
            for(int i=0;i<targets.length;i++) {
                final int item=i;
                readings[i].setText("…"); readings[i].setTextColor(c.good); addresses[i].setText("");
                probes.execute(()-> {
                    String[] reading=measureLatency(targets[item],ipv6); // {ip exibido, resultado}
                    runOnUiThread(()-> {
                        if(isDestroyed()||tab!=2||request!=latencyRequest) return;
                        addresses[item].setText(reading[0]);
                        readings[item].setText(reading[1]);
                        readings[item].setTextColor(reading[1].endsWith(" ms")?c.good:c.bad);
                    });
                });
            }
        };
        v4.setOnClickListener(v->{ latencyIpv6=false; measure.run(); });
        v6.setOnClickListener(v->{ latencyIpv6=true; measure.run(); });
        measure.run();
    }
    /** Versão de IP escolhida no painel de latência (vale enquanto o app estiver aberto). */
    private boolean latencyIpv6=false;
    /**
     * Mede 1 pacote só pela versão de IP escolhida; sem endereço dessa versão, não cai para a outra.
     * @param host null = gateway padrão da rede ativa.
     * @return {IP exibido, "12.3 ms" | "Sem resposta" | "Sem IPv4/IPv6"}
     */
    private String[] measureLatency(String host,boolean ipv6) {
        String family=ipv6?"IPv6":"IPv4";
        try {
            Network network=cm==null?null:cm.getActiveNetwork();
            if(network==null) return new String[]{"—","Sem rede"};
            LinkProperties props=cm.getLinkProperties(network);
            InetAddress target=null;
            if(host==null) {
                if(props!=null) for(RouteInfo route:props.getRoutes()) {
                    InetAddress gw=route.getGateway();
                    if(route.isDefaultRoute()&&gw!=null&&!gw.isAnyLocalAddress()&&LatencyTarget.matches(gw,ipv6)) { target=gw; break; }
                }
            } else target=LatencyTarget.select(network.getAllByName(host),ipv6);
            if(target==null) return new String[]{"—","Sem "+family};
            // Gateway IPv6 costuma ser fe80:: (link-local): precisa da interface (%wlan0) para o ping6.
            String ip=LatencyTarget.format(target,props==null?null:props.getInterfaceName());
            String output=command(LatencyTarget.command(ip,ipv6),3);
            java.util.regex.Matcher matcher=java.util.regex.Pattern.compile("time[=<]([0-9.]+)\\s*ms").matcher(output);
            return new String[]{target.getHostAddress().replaceAll("%.*",""),matcher.find()?matcher.group(1)+" ms":"Sem resposta"};
        } catch(UnknownHostException e) { return new String[]{"—","Sem "+family}; }
        catch(Exception e) { return new String[]{"—","Sem resposta"}; }
    }
    private String defaultGatewayAddress() {
        Network network=cm==null?null:cm.getActiveNetwork();
        LinkProperties properties=network==null?null:cm.getLinkProperties(network);
        if(properties==null) return null;
        // Preferência pelo gateway IPv4: em redes dual-stack a primeira rota padrão costuma ser a IPv6 (fe80::),
        // que não casa com os IPs da varredura e não responde ao /system/bin/ping.
        String ipv6=null;
        for(RouteInfo route:properties.getRoutes()) {
            InetAddress gateway=route.getGateway();
            if(!route.isDefaultRoute()||gateway==null||gateway.isAnyLocalAddress()) continue;
            if(gateway instanceof Inet4Address) return gateway.getHostAddress();
            if(ipv6==null) ipv6=gateway.getHostAddress();
        }
        return ipv6;
    }
    // ---------- PING -t (contínuo) ----------

    /** Ping contínuo em andamento (null = parado). Só existe com a aba Testes aberta e o app em primeiro plano. */
    private PingSession continuousPing;
    private Button continuousPingButton;
    private void toggleContinuousPing(EditText hostField) {
        if(continuousPing!=null) { stopContinuousPing(); return; }
        if(busy) { Toast.makeText(this,"Aguarde o teste atual terminar.",Toast.LENGTH_SHORT).show(); return; }
        String host=validHost(hostField);
        PingSession session=new PingSession();
        PingSession.Output lines=new PingSession.Output(60); // só as últimas linhas na tela
        PingSession.Stats stats=new PingSession.Stats();
        continuousPing=session; busy=true;
        if(continuousPingButton!=null) continuousPingButton.setText("Parar");
        result.setVisibility(View.VISIBLE); result.setText("PING -t para "+host+"…");
        worker.execute(()-> {
            String error=null;
            try {
                session.run(host,line-> {
                    stats.accept(line);
                    String text=stats.summary()+"\n\n"+lines.append(line);
                    runOnUiThread(()->{ if(continuousPing==session&&!isDestroyed()) result.setText(text); });
                });
            } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            catch(Exception e) { error=e.getMessage(); }
            final String problem=error;
            runOnUiThread(()-> {
                boolean current=continuousPing==session; // se a troca de aba já encerrou, show() liberou o busy
                if(continuousPing==session) continuousPing=null;
                if(current) busy=false;
                if(continuousPingButton!=null) continuousPingButton.setText("PING -t");
                if(isDestroyed()) return;
                // Resultado final vai para o relatório: resumo + últimas respostas. Em outra aba, só no relatório.
                boolean onTests=tab==2;
                display("PING -t para "+host+" • encerrado\n"+stats.summary()
                    +(problem!=null?"\nErro: "+problem:"")+"\n\n"+lines.append(""));
                if(!onTests) result.setVisibility(View.GONE);
            });
        });
    }
    private void stopContinuousPing() {
        if(continuousPing!=null) continuousPing.stop();
    }
    private void display(String s) {
        if(isDestroyed()) return;
        result.setText(s); result.setVisibility(View.VISIBLE);
        report.append("\n[ ").append(new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss",Locale.getDefault()).format(new Date())).append(" ]\n").append(s).append('\n');
        if(report.length()>100000) report.delete(0,report.length()-100000);
    }
    private void runJob(Job job) {
        if(busy) { Toast.makeText(this,"Aguarde o teste atual terminar.",Toast.LENGTH_SHORT).show(); return; }
        busy=true; result.setVisibility(View.VISIBLE); result.setText("Executando…");
        worker.execute(()-> {
            String value;
            try { value=job.run(); } catch(Exception e) { value="Não foi possível concluir: "+e.getClass().getSimpleName()+" • "+e.getMessage(); }
            final String done=value;
            runOnUiThread(()-> { busy=false; if(!isDestroyed()) display(done); });
        });
    }
    private String validHost(EditText e) {
        String h=e.getText().toString().trim();
        if(!NetUtils.isValidHost(h)) throw new IllegalArgumentException("Informe IP ou domínio, sem URL.");
        return h;
    }
    private String local() {
        Network n=cm.getActiveNetwork(); if(n==null) return "Sem rede ativa.";
        LinkProperties lp=cm.getLinkProperties(n); NetworkCapabilities nc=cm.getNetworkCapabilities(n);
        if(lp==null||nc==null) return "Rede alterada durante leitura. Tente novamente.";
        String transport=nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)?"VPN":nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)?"Ethernet":nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)?"Wi-Fi":"Móvel/outra";
        StringBuilder s=new StringBuilder("Interface: "+lp.getInterfaceName()+"\nTransporte: "+transport+"\nInternet validada: "+nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)+"\n");
        for(LinkAddress a:lp.getLinkAddresses()) s.append(a.getAddress() instanceof Inet4Address?"IPv4 local: ":"IPv6 da interface: ").append(a).append('\n');
        for(RouteInfo r:lp.getRoutes()) if(r.isDefaultRoute()) s.append("Gateway: ").append(r.getGateway()).append('\n');
        for(InetAddress dns:lp.getDnsServers()) s.append(dns instanceof Inet4Address?"DNS IPv4: ":"DNS IPv6: ").append(dns.getHostAddress()).append('\n');
        s.append("DNS privado ativo: ").append(lp.isPrivateDnsActive()).append("\nServidor DNS privado: ").append(lp.getPrivateDnsServerName()).append("\nDNS exibidos são os configurados na interface; apps com DoH próprio podem usar outros.");
        return s.toString();
    }
    private String fetch(String url) throws Exception {
        Network n=cm.getActiveNetwork(); if(n==null) throw new IOException("Sem rede ativa");
        HttpURLConnection c=(HttpURLConnection)n.openConnection(new URL(url));
        c.setConnectTimeout(5000); c.setReadTimeout(5000); c.setInstanceFollowRedirects(false);
        try {
            if(c.getResponseCode()!=200) throw new IOException("HTTP "+c.getResponseCode());
            try(InputStream in=c.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] b=new byte[2048]; int len; while((len=in.read(b))!=-1) {out.write(b,0,len); if(out.size()>65536) throw new IOException("Resposta excessiva");}
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {c.disconnect();}
    }
    private String queryPublicAddress(String label,String url,StringBuilder output) {
        try {
            String address=fetch(url).trim();
            output.append(label).append(": ").append(address).append('\n');
            return address;
        } catch(Exception e) {
            output.append(label).append(": consulta indisponível (não comprova ausência dessa família)\n");
            return "Indisponível";
        }
    }
    private void permissions() {
        ArrayList<String> p=new ArrayList<>(Arrays.asList(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION));
        if(Build.VERSION.SDK_INT>=33) p.add(Manifest.permission.NEARBY_WIFI_DEVICES);
        requestPermissions(p.toArray(new String[0]),20);
    }
    @Override public void onRequestPermissionsResult(int request,String[] p,int[] grants) {
        super.onRequestPermissionsResult(request,p,grants);
        if(request==21) { // pedida ao conectar à rede da etiqueta: segue a conexão com ou sem a permissão
            Runnable next=afterLocationPermission; afterLocationPermission=null;
            if(next!=null) next.run();
            return;
        }
        if(request==20) {
            boolean granted=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
            if(granted&&tab==1) scanWifi();
            else if(tab==1) Toast.makeText(this,"Sem localização, o Android pode ocultar as redes próximas.",Toast.LENGTH_LONG).show();
            return;
        }
        display("Permissões atualizadas.");
    }
    @SuppressWarnings("deprecation") private String wifi() {
        WifiInfo w=wm.getConnectionInfo(); if(w==null) return "Wi-Fi indisponível.";
        int f=w.getFrequency();
        String band=f>=5925&&f<=7125?"6 GHz":f>=4900&&f<5925?"5 GHz":f>=2400&&f<=2500?"2,4 GHz":"Indisponível/outra";
        String standard=switch(w.getWifiStandard()) {case 1->"802.11 legado";case 4->"Wi-Fi 4 / 802.11n";case 5->"Wi-Fi 5 / 802.11ac";case 6->"Wi-Fi 6 ou 6E / 802.11ax";case 7->"802.11ad / 60 GHz";case 8->"Wi-Fi 7 / 802.11be";default->"Não informado";};
        return "SSID: "+w.getSSID()+"\nBSSID: "+w.getBSSID()+"\nRSSI: "+(w.getRssi()==-127?"indisponível":w.getRssi()+" dBm")+"\nBanda: "+band+"\nFrequência: "+f+" MHz\nCanal primário: "+channel(f)+"\nPadrão: "+standard+"\nTaxa PHY TX: "+w.getTxLinkSpeedMbps()+" Mbps\nTaxa PHY RX: "+w.getRxLinkSpeedMbps()+" Mbps\nMIMO/NSS: não disponibilizado por API pública universal.\nTaxa PHY não é velocidade de internet.";
    }
    static int channel(int f) { return NetUtils.channel(f); }
    static String width(int w) { return NetUtils.width(w); }
    @SuppressWarnings("deprecation") private String scanResults() {
        List<ScanResult> nets=new ArrayList<>(wm.getScanResults()); nets.sort((a,b)->Integer.compare(b.level,a.level));
        StringBuilder s=new StringBuilder("Redes retornadas: "+nets.size()+"\nIdade informa se o resultado está em cache. Largura anunciada pelo AP.\n\n");
        for(ScanResult r:nets) s.append(r.SSID.isEmpty()?"<oculto>":r.SSID).append("\n").append(r.BSSID).append(" • ").append(r.level).append(" dBm\n").append(r.frequency).append(" MHz • canal ").append(channel(r.frequency)).append(" • ").append(width(r.channelWidth)).append(" MHz\n").append(r.capabilities).append("\nIdade: ").append(Math.max(0,(SystemClock.elapsedRealtime()*1000-r.timestamp)/1000000)).append(" s\n\n");
        return s.toString();
    }
    private void clearScan() {
        if(scanTimeout!=null) handler.removeCallbacks(scanTimeout);
        if(scanReceiver!=null) { try {unregisterReceiver(scanReceiver);}catch(Exception ignored){} scanReceiver=null; }
    }
    /** Agenda a próxima busca automática da aba Wi-Fi (35 s após a última busca pedida). */
    private void scheduleWifiRescan() {
        if(wifiRescanTicker!=null) handler.removeCallbacks(wifiRescanTicker);
        wifiRescanTicker=()->{
            if(tab!=1||wifiDetail||!activityResumed||isDestroyed()) return;
            if(!busy&&scanReceiver==null) { quietWifiScan=true; try { scanWifi(); } finally { quietWifiScan=false; } }
            if(tab==1&&!wifiDetail) scheduleWifiRescan();
        };
        long wait=Math.max(1000,WIFI_RESCAN_MS-(SystemClock.elapsedRealtime()-lastWifiScanRequestMs));
        handler.postDelayed(wifiRescanTicker,wait);
    }
    private void trackLiveRssi(TextView view,String bssid) {
        if(view==null||bssid==null) return;
        liveRssiViews.add(view); liveRssiBssid=bssid;
    }
    /** Atualiza o RSSI do AP conectado sem nova varredura (WifiInfo é ao vivo; ScanResult é foto da busca). */
    @SuppressWarnings("deprecation") private void refreshLiveRssi() {
        if(liveRssiViews.isEmpty()||wm==null||liveRssiBssid==null) return;
        WifiInfo info=wm.getConnectionInfo();
        // Trocou de AP (roaming/band steering): a próxima busca redesenha a lista.
        if(info==null||info.getBSSID()==null||!info.getBSSID().equalsIgnoreCase(liveRssiBssid)) return;
        int rssi=info.getRssi(); if(rssi==-127) return;
        for(TextView v:liveRssiViews) { v.setText(rssi+" dBm"); v.setTextColor(signalColor(rssi)); }
    }
    /** Idade da leitura do ScanResult em segundos (timestamp em µs desde o boot). */
    private static long scanAgeSeconds(ScanResult ap) {
        return Math.max(0,(SystemClock.elapsedRealtime()*1000-ap.timestamp)/1_000_000);
    }
    private void scanWifi() {
        clearScan();
        final boolean quiet=quietWifiScan;
        lastWifiScanRequestMs=SystemClock.elapsedRealtime(); // também nas saídas antecipadas: a busca automática não repete a cada segundo
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED) {
            if(pullRefresh!=null) pullRefresh.setRefreshing(false);
            if(!quiet) permissions(); return;
        }
        android.location.LocationManager location=getSystemService(android.location.LocationManager.class);
        if(location!=null&&!location.isLocationEnabled()) {
            if(pullRefresh!=null) pullRefresh.setRefreshing(false);
            if(!quiet) Toast.makeText(this,"Ative a localização do Android para buscar redes Wi-Fi.",Toast.LENGTH_LONG).show(); return;
        }
        // A busca Wi-Fi não usa 'busy': o usuário pode trocar de aba enquanto o Android procura redes.
        scanReceiver=new BroadcastReceiver() { @Override public void onReceive(Context c,Intent i) {
            clearScan();
            try { wifiNetworks=new ArrayList<>(wm.getScanResults()); if(tab==1&&!busy) show(1); }
            catch(Exception e) { display("Leitura negada: "+e.getMessage()); }
        }};
        if(Build.VERSION.SDK_INT>=33) registerReceiver(scanReceiver,new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(scanReceiver,new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
        try {
            if(!wm.startScan()) {
                clearScan(); if(pullRefresh!=null) pullRefresh.setRefreshing(false);
                // Limite do Android: redesenha com o cache (pode ter busca recente de outro app) e mostra a idade das leituras.
                if(tab==1&&!busy) show(1);
                if(!quiet) Toast.makeText(this,"O Android limitou a atualização; mostrando redes disponíveis em cache.",Toast.LENGTH_LONG).show();
                return;
            }
            if(result!=null) result.setText("Buscando redes…");
            scanTimeout=()->{clearScan(); loadWifiScanCache(); if(tab==1&&!busy) { show(1); if(!quiet) Toast.makeText(this,"Tempo de busca excedido; exibindo resultados em cache.",Toast.LENGTH_LONG).show(); }};
            handler.postDelayed(scanTimeout,15000);
        }catch(Exception e) {
            clearScan(); if(pullRefresh!=null) pullRefresh.setRefreshing(false);
            display("Busca indisponível: "+e.getMessage());
        }
    }
    private String command(List<String> args,int timeout) throws Exception {
        java.lang.Process p=new ProcessBuilder(args).redirectErrorStream(true).start(); processes.add(p);
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        Thread reader=new Thread(()-> { try(InputStream in=p.getInputStream()) {byte[] b=new byte[1024];int n;while((n=in.read(b))!=-1) if(output.size()<60000) output.write(b,0,n);}catch(IOException ignored){} });
        reader.start();
        try {
            boolean ended=p.waitFor(timeout,TimeUnit.SECONDS); if(!ended)p.destroyForcibly(); reader.join(1000);
            return output.toString("UTF-8")+(ended?"\nCódigo de saída: "+p.exitValue():"\nTeste interrompido pelo limite de tempo.");
        } finally {p.destroy();processes.remove(p);}
    }
    private String ping(String host) throws Exception {
        // /system/bin/ping só envia ICMPv4; IPv6 literal precisa do ping6.
        boolean v6=NetUtils.isIpv6Literal(host);
        File binary=new File(v6?"/system/bin/ping6":"/system/bin/ping");
        if(!binary.canExecute()) return (v6?"ping6":"ping")+" indisponível neste Android.";
        return "Ping"+(v6?" IPv6":"")+" • rede padrão do sistema\n"+command(Arrays.asList(binary.getAbsolutePath(),"-c","4","-W","2",host),14);
    }
    private String trace(String host) throws Exception {
        if(NetUtils.isIpv6Literal(host)) return "Traceroute IPv6 ainda não implementado nesta versão. Use um IPv4 ou domínio com registro A.";
        StringBuilder route=new StringBuilder("Traceroute para ").append(host).append(" • até 24 saltos\n");
        route.append("Cada salto usa uma sonda ICMP com TTL crescente. Roteadores podem ocultar respostas.\n\n");
        for(int ttl=1;ttl<=24;ttl++) {
            if(Thread.currentThread().isInterrupted()) break;
            String output=command(Arrays.asList("/system/bin/ping","-n","-c","1","-W","1","-t",String.valueOf(ttl),host),3);
            java.util.regex.Matcher expired=java.util.regex.Pattern.compile("(?m)^From\\s+([^:]+):.*(?:Time to live exceeded|Time exceeded)",java.util.regex.Pattern.CASE_INSENSITIVE).matcher(output);
            java.util.regex.Matcher reached=java.util.regex.Pattern.compile("(?m)^\\d+ bytes from ([^: ]+)").matcher(output);
            java.util.regex.Matcher timing=java.util.regex.Pattern.compile("time[=<]([0-9.]+)\\s*ms").matcher(output);
            route.append(String.format(Locale.US,"%2d  ",ttl));
            if(expired.find()) {
                route.append(expired.group(1).trim());
                if(timing.find()) route.append("  ").append(timing.group(1)).append(" ms");
                route.append('\n');
            } else if(reached.find()) {
                route.append(reached.group(1));
                if(timing.find()) route.append("  ").append(timing.group(1)).append(" ms");
                route.append("  • destino\n");
                return route.toString();
            } else if(output.contains("Operation not permitted")||output.contains("Permission denied")) {
                route.append("sonda bloqueada pelo Android/permissões\n");
                return route.toString();
            } else route.append("*  sem resposta no limite de 1 s\n");
        }
        return route.append("\nFim do limite de 24 saltos; o destino pode estar filtrando ICMP.").toString();
    }
    private void refreshPublicAddresses() {
        final int request=++publicAddressRequest;
        publicIpv4Value.setText("Consultando…"); publicIpv6Value.setText("Consultando…");
        worker.execute(()-> {
            StringBuilder ignored=new StringBuilder();
            String ipv4=queryPublicAddress("IPv4 externo","https://api4.ipify.org",ignored);
            String ipv6=queryPublicAddress("IPv6 externo","https://api6.ipify.org",ignored);
            runOnUiThread(()-> {
                if(isDestroyed()||tab!=0||request!=publicAddressRequest) return;
                publicIpv4Value.setText(ipv4);
                publicIpv6Value.setText(ipv6);
            });
        });
    }
    private String resolve(String host) throws Exception {
        Network network=cm.getActiveNetwork(); if(network==null) throw new IOException("Sem rede ativa");
        StringBuilder s=new StringBuilder("Resolução pelo DNS da rede ativa:\n");
        for(InetAddress a:network.getAllByName(host)) s.append(a instanceof Inet4Address?"A: ":"AAAA: ").append(a.getHostAddress()).append('\n');
        return s.toString();
    }
    private String portScan(String host,List<Integer> ports) throws Exception {
        Network network=cm.getActiveNetwork(); if(network==null) throw new IOException("Sem rede ativa");
        InetAddress address=network.getAllByName(host)[0];
        StringBuilder s=new StringBuilder("TCP • "+address.getHostAddress()+"\nPrimeiro endereço retornado pelo DNS; informe IP literal para escolher a família.\n");
        for(int port:ports) {
            if(Thread.currentThread().isInterrupted()) break;
            try(Socket socket=network.getSocketFactory().createSocket()) {socket.connect(new InetSocketAddress(address,port),800);s.append(port).append(": ABERTA\n");}
            catch(SocketTimeoutException e) {s.append(port).append(": sem resposta/filtrada\n");}
            catch(ConnectException e) {s.append(port).append(": conexão recusada ou inacessível\n");}
            catch(IOException e) {s.append(port).append(": erro de rede\n");}
        }
        return s.toString();
    }
    // ---------- Varredura de portas TCP/UDP e gerador de tráfego ----------

    private void runPortScan(final String host, final boolean udp) {
        final List<Integer> ports=NetUtils.parsePorts(PORTAS_PADRAO);
        if(ports.isEmpty()) { display("Informe ao menos uma porta."); return; }
        if(busy) { Toast.makeText(this,"Aguarde o teste atual terminar.",Toast.LENGTH_SHORT).show(); return; }
        busy=true; result.setVisibility(View.VISIBLE); result.setText(udp?"Escaneando UDP…":"Escaneando TCP…");
        worker.execute(()-> {
            final StringBuilder out=new StringBuilder();
            String error=null;
            try {
                Network network=cm.getActiveNetwork(); if(network==null) throw new IOException("Sem rede ativa");
                final InetAddress address=network.getAllByName(host)[0];
                String scope=NetUtils.scope(address.getHostAddress());
                out.append(udp?"UDP":"TCP").append(" • ").append(address.getHostAddress());
                if(scope!=null) out.append(" (").append(scope).append(')');
                out.append(" • ").append(ports.size()).append(" porta(s)\n");
                final long[] lastPaint={0};
                PortScan.Listener listener=new PortScan.Listener() {
                    @Override public void onHit(PortScan.Hit hit) {
                        out.append(hit.line()).append('\n');
                        long now=System.currentTimeMillis();
                        if(now-lastPaint[0]>=250) {
                            lastPaint[0]=now;
                            final String snapshot=out.toString();
                            runOnUiThread(()->{ if(!isDestroyed()) result.setText(snapshot); });
                        }
                    }
                    @Override public void onDone(int open,int closed,int filtered,int errors,long elapsedMs) {
                        out.append("\nAbertas ").append(open).append(" • fechadas ").append(closed)
                           .append(" • sem resposta ").append(filtered);
                        if(errors>0) out.append(" • erros ").append(errors);
                        out.append(" • ").append(elapsedMs).append(" ms");
                    }
                    @Override public void onError(Exception e) { }
                };
                java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean(false);
                Thread scan = udp
                        ? PortScan.scanUdp(address, ports, 700, Math.min(24, Math.max(1, ports.size())), listener, cancel)
                        : PortScan.scanTcp(network.getSocketFactory(), address, ports, 900, Math.min(64, Math.max(1, ports.size())), listener, cancel);
                scan.join();
            } catch(Exception e) {
                error="Não foi possível concluir: "+e.getClass().getSimpleName()+" • "+e.getMessage();
            }
            final String text=error!=null?error:out.toString();
            runOnUiThread(()->{ busy=false; display(text); });
        });
    }

    private void showTrafficDialog(final String host) {
        final int port=8080;
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20),dp(4),dp(20),0);
        TextView target=text("Alvo: "+host+":"+port,13); target.setTextColor(c.textSecondary);
        box.addView(target,new LinearLayout.LayoutParams(-1,-2));
        EditText size=input("Tamanho do teste (MB)","20"); body.removeView(size); box.addView(size);
        EditText rate=input("Teto em Mbps (0 = máximo)","0"); body.removeView(rate); box.addView(rate);
        final Spinner proto=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"TCP","UDP"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        proto.setAdapter(adapter); box.addView(proto,new LinearLayout.LayoutParams(-1,-2));
        new AlertDialog.Builder(this)
            .setTitle("Gerar tráfego de teste")
            .setView(box)
            .setPositiveButton("Iniciar",(d,w)->{
                long bytes=parseNumber(size.getText().toString(),20)*1024L*1024L;
                int rateMbps=(int)parseNumber(rate.getText().toString(),0);
                runTraffic(host,port,proto.getSelectedItemPosition()==1,bytes,rateMbps);
            })
            .setNegativeButton("Cancelar",null)
            .show();
    }

    private long parseNumber(String value,long fallback) {
        try { return Math.max(0,Long.parseLong(value.trim())); } catch(Exception e) { return fallback; }
    }

    private void runTraffic(final String host,final int port,final boolean udp,final long totalBytes,final int rateMbps) {
        if(busy) { Toast.makeText(this,"Aguarde o teste atual terminar.",Toast.LENGTH_SHORT).show(); return; }
        busy=true; result.setVisibility(View.VISIBLE);
        result.setText(String.format(Locale.US,"Gerando %s • %s para %s:%d…",udp?"UDP":"TCP",TrafficGen.human(totalBytes),host,port));
        worker.execute(()-> {
            final long[] sent={0}; final long[] elapsed={0}; final double[] speed={0};
            final String[] detail={""}; final Exception[] failure={null};
            try {
                Network network=cm.getActiveNetwork(); if(network==null) throw new IOException("Sem rede ativa");
                final InetAddress address=network.getAllByName(host)[0];
                final long[] lastPaint={0};
                TrafficGen.Listener listener=new TrafficGen.Listener() {
                    @Override public void onProgress(long sentBytes,long elapsedMs,double mbps) {
                        long now=System.currentTimeMillis();
                        if(now-lastPaint[0]<250) return;
                        lastPaint[0]=now;
                        final String text=String.format(Locale.US,"Enviados %s • %.1f Mbps • %.1f s",
                                TrafficGen.human(sentBytes),mbps,elapsedMs/1000d);
                        runOnUiThread(()->{ if(!isDestroyed()) result.setText(text); });
                    }
                    @Override public void onDone(long sentBytes,long elapsedMs,double mbps,String info) {
                        sent[0]=sentBytes; elapsed[0]=elapsedMs; speed[0]=mbps; detail[0]=info;
                    }
                    @Override public void onError(Exception e) { failure[0]=e; }
                };
                java.util.concurrent.atomic.AtomicBoolean cancel=new java.util.concurrent.atomic.AtomicBoolean(false);
                Thread gen = udp
                        ? TrafficGen.udp(address,port,totalBytes,1200,rateMbps,listener,cancel)
                        : TrafficGen.tcp(network.getSocketFactory(),address,port,totalBytes,rateMbps,listener,cancel);
                gen.join();
            } catch(Exception e) {
                failure[0]=e;
            }
            final String text;
            if(failure[0]!=null) {
                text="Falhou: "+failure[0].getClass().getSimpleName()+" • "+failure[0].getMessage();
            } else {
                text=String.format(Locale.US,"%s • %s em %.1f s • %.1f Mbps",
                        detail[0],TrafficGen.human(sent[0]),elapsed[0]/1000d,speed[0]);
            }
            runOnUiThread(()->{ busy=false; display(text); });
        });
    }
    private String discover() throws Exception {
        Network network=cm.getActiveNetwork(); if(network==null) throw new IOException("Sem rede ativa");
        NetworkCapabilities cap=cm.getNetworkCapabilities(network);
        if(cap==null||cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)||(!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&!cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return "Conecte à rede local por Wi-Fi ou Ethernet, com VPN desligada.";
        LinkProperties lp=cm.getLinkProperties(network); LinkAddress v4=null;
        if(lp!=null)for(LinkAddress a:lp.getLinkAddresses())if(a.getAddress() instanceof Inet4Address){v4=a;break;}
        if(v4==null)return "Sem endereço IPv4 local; descoberta IPv6 não implementada.";
        int prefix=v4.getPrefixLength();if(prefix<24||prefix>30)return "Sub-rede /"+prefix+" fora do limite desta versão (suporta /24 a /30). Não truncamos a rede para evitar inventário incompleto sem aviso.";
        byte[] bytes=v4.getAddress().getAddress(); long ip=0;for(byte b:bytes)ip=(ip<<8)|(b&255);
        long mask=(0xffffffffL<<(32-prefix))&0xffffffffL, base=ip&mask, end=base+(1L<<(32-prefix))-1;
        final long own=ip; final List<Future<String>> jobs=new ArrayList<>();
        for(long current=base+1;current<end;current++) {
            final long target=current;
            jobs.add(probes.submit(()-> {
                String addr=((target>>24)&255)+"."+((target>>16)&255)+"."+((target>>8)&255)+"."+(target&255);
                if(target==own)return addr+" • este aparelho";
                for(int port:new int[]{80,443,22,445,8080}) {
                    try(Socket s=network.getSocketFactory().createSocket()) {s.connect(new InetSocketAddress(addr,port),180);return addr+" • TCP "+port+" respondeu";}
                    catch(ConnectException e){if(e.getCause() instanceof android.system.ErrnoException && ((android.system.ErrnoException)e.getCause()).errno==android.system.OsConstants.ECONNREFUSED)return addr+" • TCP recusado (host respondeu)";}
                    catch(IOException ignored){}
                }
                // ICMP probing is best effort and may be blocked by Android or the target.
                try { if(InetAddress.getByName(addr).isReachable(NetworkInterface.getByName(lp.getInterfaceName()),1,250))return addr+" • respondeu à sondagem"; } catch(Exception ignored){}
                return null;
            }));
        }
        StringBuilder s=new StringBuilder("Sub-rede: "+v4+"\nDispositivos que responderam:\n");int found=0;
        try {for(Future<String> j:jobs){String r=j.get(35,TimeUnit.SECONDS);if(r!=null){s.append(r).append('\n');found++;}}}
        finally {for(Future<String> j:jobs)if(!j.isDone())j.cancel(true);}
        return s+"\nEncontrados: "+found+"\nOutros dispositivos podem estar silenciosos ou isolados. MAC, fabricante e meio físico não disponíveis nesta sondagem.";
    }
    private void pick(int mode) {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);intent.setType("image/*");intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent,mode==MODE_QR?PICK_QR:mode==MODE_LABEL?PICK_LABEL:PICK_TEXT);
    }
    private void capture(int mode) {
        try {
            deletePhoto();
            File dir=new File(getCacheDir(),"captures"); if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cache indisponível");
            File file=File.createTempFile("photo-",".jpg",dir); photoPath=file.getAbsolutePath();
            photo=FileProvider.getUriForFile(this,getPackageName()+".files",file);photoMode=mode;
            Intent i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE);i.putExtra(MediaStore.EXTRA_OUTPUT,photo);i.setClipData(ClipData.newRawUri("Foto",photo));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivityForResult(i,PHOTO);
        } catch(Exception e) {deletePhoto(); display("Câmera indisponível: "+e.getMessage());}
    }
    @Override protected void onActivityResult(int request,int status,Intent data) {
        super.onActivityResult(request,status,data);
        if(request==SAVE_WIFI) {
            if(status!=RESULT_OK||data==null) {display("Adição da rede cancelada ou sem resultado. Confira em Ajustes Wi-Fi.");return;}
            ArrayList<Integer> codes=data.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST);
            int code=codes==null||codes.isEmpty()?-1:codes.get(0);
            if(code==Settings.ADD_WIFI_RESULT_SUCCESS||code==Settings.ADD_WIFI_RESULT_ALREADY_EXISTS) {
                // O Android salva a rede mas não troca sozinho se a atual estiver boa: abre o painel para o técnico tocar nela.
                display((code==Settings.ADD_WIFI_RESULT_SUCCESS?"Rede salva.":"Rede já estava salva.")+(pendingSsid==null?"":" Toque em "+pendingSsid+" no painel de Wi-Fi para conectar."));
                try { startActivity(new Intent(Settings.Panel.ACTION_WIFI)); } catch(ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); }
            } else display("O Android não salvou a rede (código "+codes+"). Confira a senha ou conecte pelos Ajustes de Wi-Fi.");
            pendingSsid=null;
            return;
        }
        if(request==PHOTO) {
            if(status==RESULT_OK&&photo!=null) readPhoto(photo,photoMode,true); else deletePhoto();
            return;
        }
        if(status!=RESULT_OK)return;
        if((request==PICK_TEXT||request==PICK_QR||request==PICK_LABEL)&&data!=null&&data.getData()!=null)
            readPhoto(data.getData(),request==PICK_QR?MODE_QR:request==PICK_LABEL?MODE_LABEL:MODE_TEXT,false);
    }
    private void readPhoto(Uri uri,int mode,boolean temporary) {
        final String tempPath=temporary?photoPath:null;
        if(temporary) { photo=null; photoPath=null; }
        if(result!=null) { result.setVisibility(View.VISIBLE); result.setText("Processando imagem…"); }
        // fromFilePath decodifica o bitmap inteiro: fora da thread principal para não travar a tela (risco de ANR).
        images.execute(()-> {
            try {
                // Foto de etiqueta tirada pelo app: guarda uma cópia na galeria para conferir depois.
                if(mode==MODE_LABEL&&tempPath!=null) {
                    String saved=saveLabelToGallery(new File(tempPath));
                    runOnUiThread(()->Toast.makeText(this,saved==null?"Não foi possível salvar a foto na galeria.":"Foto salva na galeria ("+saved+").",Toast.LENGTH_SHORT).show());
                }
                InputImage image=InputImage.fromFilePath(this,uri);
                if(mode==MODE_LABEL) {
                    // Texto e QR na mesma foto: o QR (quando é de Wi-Fi) é exato e prevalece sobre o OCR.
                    var recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                    var scanner=BarcodeScanning.getClient();
                    var textTask=recognizer.process(image);
                    var qrTask=scanner.process(image);
                    com.google.android.gms.tasks.Tasks.whenAllComplete(textTask,qrTask).addOnCompleteListener(all->{
                        recognizer.close(); scanner.close(); deleteQuietly(tempPath);
                        if(isDestroyed()) return;
                        List<RouterLabel.Line> lines=new ArrayList<>();
                        if(textTask.isSuccessful()) for(var block:textTask.getResult().getTextBlocks()) for(var line:block.getLines()) {
                            android.graphics.Rect b=line.getBoundingBox();
                            if(b!=null) lines.add(new RouterLabel.Line(line.getText(),b.left,b.top,b.right,b.bottom));
                        }
                        RouterLabel label=RouterLabel.parse(lines);
                        if(qrTask.isSuccessful()) for(Barcode code:qrTask.getResult()) {
                            Barcode.WiFi w=code.getWifi(); if(w==null) continue;
                            if(w.getSsid()!=null&&!w.getSsid().isEmpty()) label.ssid=w.getSsid();
                            if(w.getPassword()!=null&&!w.getPassword().isEmpty()) label.wifiPassword=w.getPassword();
                            label.wifiFromQr=true; break;
                        }
                        if(label.isEmpty()) {
                            display(textTask.isSuccessful()?"Nenhum dado de roteador reconhecido. Aproxime a câmera da etiqueta, com boa luz e sem reflexo."
                                :"Falha no OCR: "+(textTask.getException()==null?"desconhecida":textTask.getException().getMessage()));
                            return;
                        }
                        StringBuilder raw=new StringBuilder();
                        for(RouterLabel.Line l:lines) raw.append(l.text).append('\n');
                        offerRouter(label,raw.toString().trim());
                    });
                } else if(mode==MODE_QR) {
                    var scanner=BarcodeScanning.getClient();
                    scanner.process(image).addOnSuccessListener(codes->{
                        if(isDestroyed()) return;
                        for(Barcode code:codes)if(code.getWifi()!=null){offerWifi(code.getWifi());return;}
                        display("Nenhum QR Code de Wi-Fi legível nesta foto.");
                    }).addOnFailureListener(e->display("Falha no QR: "+e.getMessage())).addOnCompleteListener(t->{scanner.close(); deleteQuietly(tempPath);});
                } else {
                    var recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                    recognizer.process(image).addOnSuccessListener(t->display(t.getText().isEmpty()?"Nenhum texto reconhecido.":"Texto extraído (revise):\n"+t.getText()))
                        .addOnFailureListener(e->display("Falha no OCR: "+e.getMessage())).addOnCompleteListener(t->{recognizer.close(); deleteQuietly(tempPath);});
                }
            } catch(Exception e) {
                deleteQuietly(tempPath);
                runOnUiThread(()->display("Não foi possível ler a imagem: "+e.getMessage()));
            }
        });
    }
    private void offerWifi(Barcode.WiFi wifi) {
        String ssid=wifi.getSsid();if(ssid==null||ssid.isEmpty()){display("QR sem SSID.");return;}
        new AlertDialog.Builder(this).setTitle("Adicionar rede Wi-Fi?").setMessage(ssid+"\nO Android pedirá confirmação. A senha não será incluída no relatório.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Continuar",(d,w)->{
                try {
                    WifiNetworkSuggestion.Builder builder=new WifiNetworkSuggestion.Builder().setSsid(ssid);
                    if(wifi.getEncryptionType()==Barcode.WiFi.TYPE_WPA)builder.setWpa2Passphrase(Objects.requireNonNull(wifi.getPassword()));
                    else if(wifi.getEncryptionType()!=Barcode.WiFi.TYPE_OPEN){display("Segurança não suportada nesta versão. Abra os ajustes Wi-Fi.");return;}
                    ArrayList<WifiNetworkSuggestion> suggestions=new ArrayList<>();suggestions.add(builder.build());
                    Intent intent=new Intent(Settings.ACTION_WIFI_ADD_NETWORKS);intent.putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST,suggestions);startActivityForResult(intent,SAVE_WIFI);
                } catch(Exception e){display("Não foi possível adicionar Wi-Fi: "+e.getClass().getSimpleName());}
            }).show();
    }
    // ---------- Etiqueta do roteador: conectar ao Wi-Fi ou abrir a configuração ----------

    /** Dados da etiqueta em uso na página do roteador (somente em memória; nunca vão para o relatório). */
    private RouterLabel routerTarget;
    private android.webkit.WebView routerWeb;
    private TextView routerStatus;
    private boolean routerBound;
    private Button routerUseCurrent;
    /** Rede enviada ao Android para salvar; usada na mensagem depois do resultado. */
    private String pendingSsid;
    private int routerFillTry;

    /** Mostra o que foi lido, em campos editáveis (o OCR pode trocar 0/O e l/I), e pergunta o que fazer. */
    private void offerRouter(RouterLabel label,String rawText) {
        // Já conectado ao Wi-Fi da etiqueta: o gateway é o IP real do roteador (o OCR às vezes troca 0 por 9).
        String gateway=currentGateway();
        boolean onLabelNetwork=!label.ssid.isEmpty()&&label.ssid.equalsIgnoreCase(connectedSsid());
        if(!gateway.isEmpty()&&(label.ip.isEmpty()||onLabelNetwork)) label.ip=gateway;
        LinearLayout form=new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(20),dp(4),dp(20),0);
        EditText ssid=dialogField(form,"Rede Wi-Fi",label.ssid,false);
        EditText wifiPass=dialogField(form,"Senha Wi-Fi",label.wifiPassword,true);
        EditText ip=dialogField(form,"IP da página de configuração",label.ip,false);
        EditText user=dialogField(form,"Usuário de acesso",label.user,false);
        EditText adminPass=dialogField(form,"Senha de acesso",label.adminPassword,true);
        TextView hint=new TextView(this); hint.setTextSize(12); hint.setPadding(0,dp(10),0,0);
        hint.setText((label.wifiFromQr?"Rede e senha Wi-Fi lidas do QR Code. ":"")
            +"Confira os campos: na leitura da foto, 0/O, 1/l/I e símbolos como $ podem se confundir. Senhas não vão para o relatório.");
        form.addView(hint);
        // Ações dentro da caixa (não nos botões do AlertDialog): em tela estreita o Android empilha os botões
        // e o terceiro some abaixo da tela. Aqui eles rolam junto com os campos.
        // Ordem do trabalho em campo: primeiro conecta ao Wi-Fi, depois acessa as configurações.
        Button connect=new Button(this); connect.setText("Conectar ao Wi-Fi"); styleButton(connect,true);
        Button configure=new Button(this); configure.setText("Acessar configurações"); styleButton(configure,false);
        LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(-1,-2); first.topMargin=dp(14);
        LinearLayout.LayoutParams second=new LinearLayout.LayoutParams(-1,-2); second.topMargin=dp(8);
        form.addView(connect,first); form.addView(configure,second);
        // Texto bruto da foto (recolhido): se um campo vier vazio ou errado, o técnico acha e copia o valor daqui.
        TextView rawTitle=new TextView(this); rawTitle.setText("▸ Ver texto lido da etiqueta"); rawTitle.setTextSize(13); rawTitle.setPadding(0,dp(14),0,dp(6));
        TextView raw=new TextView(this); raw.setText(rawText); raw.setTextSize(12); raw.setTypeface(android.graphics.Typeface.MONOSPACE); raw.setTextIsSelectable(true);
        raw.setVisibility(View.GONE);
        rawTitle.setOnClickListener(v->{ boolean open=raw.getVisibility()!=View.VISIBLE; raw.setVisibility(open?View.VISIBLE:View.GONE); rawTitle.setText((open?"▾ Ocultar":"▸ Ver")+" texto lido da etiqueta"); });
        form.addView(rawTitle); form.addView(raw);
        ScrollView scroll=new ScrollView(this); scroll.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Etiqueta do roteador").setView(scroll)
            .setNegativeButton("Cancelar",null).create();
        // Os valores editados ficam guardados (só em memória) para não precisar fotografar de novo.
        Runnable keep=()->{
            label.ssid=ssid.getText().toString().trim(); label.wifiPassword=wifiPass.getText().toString();
            label.ip=RouterLabel.cleanIp(ip.getText().toString()); label.user=user.getText().toString().trim();
            label.adminPassword=adminPass.getText().toString();
        };
        boolean reopened=label==lastLabel;
        lastLabel=label; lastLabelText=rawText;
        dialog.setOnDismissListener(d->{ keep.run(); if(tab==4) show(4); }); // atualiza o atalho na aba Câmera
        // Validam antes de fechar a caixa, para o técnico corrigir o campo sem perder o resto.
        connect.setOnClickListener(v->{
            keep.run();
            if(label.ssid.isEmpty()) { Toast.makeText(this,"Informe o nome da rede Wi-Fi.",Toast.LENGTH_LONG).show(); return; }
            Runnable go=()->{
                Network before=wifiNetwork();
                String error=connectWifi(label.ssid,label.wifiPassword);
                if(error!=null) { Toast.makeText(this,error,Toast.LENGTH_LONG).show(); return; }
                awaitLabelConnection(before);
            };
            dialog.dismiss();
            // Sem localização o Android esconde o nome da rede e o app não confirma a conexão: pede antes.
            if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED) {
                afterLocationPermission=go;
                ArrayList<String> p=new ArrayList<>(Arrays.asList(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION));
                if(Build.VERSION.SDK_INT>=33) p.add(Manifest.permission.NEARBY_WIFI_DEVICES);
                requestPermissions(p.toArray(new String[0]),21);
            } else go.run();
        });
        configure.setOnClickListener(v->{
            keep.run();
            if(label.ip.isEmpty()) { Toast.makeText(this,"Informe o IP da página de configuração (ex.: 192.168.0.1).",Toast.LENGTH_LONG).show(); return; }
            dialog.setOnDismissListener(null); dialog.dismiss(); openRouter(copyOf(label),false);
        });
        dialog.show();
        if(!reopened) display("Etiqueta lida: rede "+(label.ssid.isEmpty()?"não encontrada":label.ssid)+" • IP "+(label.ip.isEmpty()?"não encontrado":label.ip)
            +(label.user.isEmpty()?"":" • usuário "+label.user)+"\nSenhas omitidas no relatório.");
    }

    // ---------- Última etiqueta: esperar a conexão e oferecer a configuração ----------

    /** Última etiqueta lida nesta sessão (somente em memória; some ao fechar o app). */
    private RouterLabel lastLabel;
    private String lastLabelText="";
    private ConnectivityManager.NetworkCallback connectWatcher;
    private Network networkBeforeConnect;
    private boolean awaitingLabelConnection;
    /** Continuação de "Conectar ao Wi-Fi" depois da resposta ao pedido de localização. */
    private Runnable afterLocationPermission;

    private static RouterLabel copyOf(RouterLabel l) {
        RouterLabel c=new RouterLabel();
        c.ssid=l.ssid; c.wifiPassword=l.wifiPassword; c.ip=l.ip; c.user=l.user; c.adminPassword=l.adminPassword; c.wifiFromQr=l.wifiFromQr;
        return c;
    }
    /** Depois de "Conectar ao Wi-Fi": observa o Wi-Fi e, quando o aparelho entrar na rede da etiqueta, oferece a configuração. */
    private void awaitLabelConnection(Network before) {
        stopConnectWatcher();
        networkBeforeConnect=before; awaitingLabelConnection=true;
        connectWatcher=new ConnectivityManager.NetworkCallback() {
            @Override public void onLinkPropertiesChanged(Network network,LinkProperties lp) { runOnUiThread(MainActivity.this::checkLabelConnection); }
        };
        try { cm.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),connectWatcher); }
        catch(Exception e) { connectWatcher=null; }
    }
    private void stopConnectWatcher() {
        if(connectWatcher!=null) { try { cm.unregisterNetworkCallback(connectWatcher); } catch(Exception ignored) { } connectWatcher=null; }
    }
    private void checkLabelConnection() {
        if(!awaitingLabelConnection||lastLabel==null||isDestroyed()) return;
        Network now=wifiNetwork();
        if(now==null||gatewayOf(now).isEmpty()) return; // ainda conectando
        String ssid=connectedSsid();
        // Só oferece com o nome da rede confirmado. Sem a permissão de localização o Android esconde o nome e
        // não dá para saber se a conexão deu certo (ex.: senha errada e volta para a rede anterior com o mesmo IP
        // de gateway): nesse caso fica o atalho da aba Câmera, que conecta direto à rede da etiqueta.
        if(ssid.isEmpty()||!ssid.equalsIgnoreCase(lastLabel.ssid)) return;
        awaitingLabelConnection=false; stopConnectWatcher();
        RouterLabel target=copyOf(lastLabel);
        new AlertDialog.Builder(this).setTitle("Conectado a "+ssid)
            .setMessage("Abrir a página de configuração "+(target.ip.isEmpty()?"do roteador":target.ip)+" com o usuário e a senha da etiqueta?")
            .setPositiveButton("Acessar configurações",(d,w)->openRouter(target,true))
            .setNegativeButton("Agora não",null).show();
    }
    /**
     * Copia a foto da etiqueta para a galeria (Pictures/Técnico Analyzer) pelo MediaStore — sem permissão de
     * armazenamento no Android 10+. Retorna o nome do arquivo salvo ou null se falhar.
     */
    private String saveLabelToGallery(File source) {
        String name="etiqueta_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date())+".jpg";
        ContentResolver resolver=getContentResolver();
        ContentValues values=new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME,name);
        values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/Técnico Analyzer");
        values.put(MediaStore.Images.Media.IS_PENDING,1);
        Uri target=null;
        try {
            target=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            if(target==null) return null;
            try(InputStream in=new FileInputStream(source); OutputStream out=resolver.openOutputStream(target)) {
                if(out==null) throw new IOException("sem saída");
                in.transferTo(out);
            }
            values.clear(); values.put(MediaStore.Images.Media.IS_PENDING,0);
            resolver.update(target,values,null,null);
            return name;
        } catch(Exception e) {
            if(target!=null) try { resolver.delete(target,null,null); } catch(Exception ignored) { }
            return null;
        }
    }
    private static final long LABEL_PHOTO_DAYS=10;
    /**
     * Apaga da galeria as fotos de etiqueta com mais de 10 dias (contêm senhas). Só alcança arquivos criados
     * por esta instalação do app: sem permissão de leitura, o MediaStore lista apenas os nossos.
     */
    private void purgeOldLabelPhotos() {
        images.execute(()->{
            long limit=System.currentTimeMillis()/1000-LABEL_PHOTO_DAYS*24*60*60;
            String where=MediaStore.Images.Media.RELATIVE_PATH+"=? AND "+MediaStore.Images.Media.DATE_ADDED+"<?";
            String[] args={Environment.DIRECTORY_PICTURES+"/Técnico Analyzer/",String.valueOf(limit)};
            try(android.database.Cursor cur=getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Images.Media._ID},where,args,null)) {
                if(cur==null) return;
                while(cur.moveToNext()) {
                    Uri item=ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,cur.getLong(0));
                    try { getContentResolver().delete(item,null,null); } catch(Exception ignored) { } // não é nossa: fica
                }
            } catch(Exception ignored) { }
        });
    }
    /** Aba Câmera: etiqueta do roteador em destaque; QR Code e texto como opções compactas. */
    private void addCameraUi() {
        // Cartão principal: etiqueta do roteador (uso mais comum em campo).
        LinearLayout hero=new LinearLayout(this); hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(16),dp(14),dp(16),dp(12)); hero.setBackground(roundRect(c.surface,dp(16),c.border));
        TextView title=text("Etiqueta do roteador",18); title.setTypeface(null,android.graphics.Typeface.BOLD); title.setTextColor(c.text);
        TextView sub=text("Rede, senhas, IP e login em uma foto. Depois: conectar ao Wi-Fi e abrir a configuração já logado.",13);
        sub.setTextColor(c.textSecondary); sub.setPadding(0,dp(2),0,dp(12));
        Button shoot=new Button(this); shoot.setText("Fotografar etiqueta"); styleButton(shoot,true);
        shoot.setOnClickListener(v->capture(MODE_LABEL));
        TextView gallery=text("Escolher foto da galeria",14); gallery.setTextColor(c.link); gallery.setGravity(Gravity.CENTER);
        gallery.setPadding(0,dp(12),0,dp(2)); gallery.setOnClickListener(v->pick(MODE_LABEL));
        title.setPadding(0,0,0,0);
        hero.addView(title); hero.addView(sub); hero.addView(shoot,new LinearLayout.LayoutParams(-1,-2)); hero.addView(gallery,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams heroLp=new LinearLayout.LayoutParams(-1,-2); heroLp.bottomMargin=dp(8);
        body.addView(hero,heroLp);
        addLastLabelCard();
        // Outras leituras: uma linha por tipo, com Câmera e Galeria lado a lado.
        section("Outras leituras");
        LinearLayout list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(roundRect(c.surface,dp(14),c.border));
        list.addView(cameraOption("QR Code Wi-Fi","Conecta à rede do QR",MODE_QR));
        View divider=new View(this); divider.setBackgroundColor(c.divider);
        LinearLayout.LayoutParams dl=new LinearLayout.LayoutParams(-1,dp(1)); dl.leftMargin=dp(14); dl.rightMargin=dp(14);
        list.addView(divider,dl);
        list.addView(cameraOption("Extrair texto","Copia o texto de uma foto",MODE_TEXT));
        body.addView(list,new LinearLayout.LayoutParams(-1,-2));
        TextView privacy=text("Tudo é processado no aparelho. Fotos de etiqueta ficam no álbum Técnico Analyzer da galeria por 10 dias (contêm senhas); as demais são apagadas após a leitura. Senhas não entram no relatório.",12);
        privacy.setTextColor(c.textMuted); privacy.setPadding(dp(4),dp(10),dp(4),0);
        body.addView(privacy);
    }
    private View cameraOption(String label,String hint,int mode) {
        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(14),dp(10),dp(10),dp(10));
        LinearLayout texts=new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        TextView name=text(label,15); name.setTextColor(c.text); name.setTypeface(null,android.graphics.Typeface.BOLD);
        TextView desc=text(hint,12); desc.setTextColor(c.textSecondary);
        name.setPadding(0,0,0,0); desc.setPadding(0,dp(2),0,0);
        texts.addView(name); texts.addView(desc);
        row.addView(texts,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(smallAction("Câmera",()->capture(mode)));
        LinearLayout.LayoutParams gap=new LinearLayout.LayoutParams(-2,-2); gap.leftMargin=dp(6);
        View g=smallAction("Galeria",()->pick(mode)); row.addView(g,gap);
        return row;
    }
    private TextView smallAction(String label,Runnable action) {
        TextView b=text(label,13); b.setTextColor(c.text); b.setTypeface(null,android.graphics.Typeface.BOLD);
        b.setPadding(dp(12),dp(8),dp(12),dp(8)); b.setBackground(pressable(c.surfaceAlt,c.border,dp(10)));
        b.setOnClickListener(v->action.run());
        return b;
    }
    /** Atalho na aba Câmera para a última etiqueta, sem fotografar de novo. */
    private void addLastLabelCard() {
        if(lastLabel==null) return;
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14),dp(12),dp(14),dp(12)); card.setBackground(roundRect(c.surface,dp(14),c.border));
        LinearLayout head=new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts=new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
        TextView title=text("Última etiqueta",12); title.setTextColor(c.textSecondary);
        TextView name=text((lastLabel.ssid.isEmpty()?"Rede não identificada":lastLabel.ssid)+(lastLabel.ip.isEmpty()?"":" • "+lastLabel.ip),16);
        name.setTypeface(null,android.graphics.Typeface.BOLD); name.setTextColor(c.text);
        title.setPadding(0,0,0,0); name.setPadding(0,dp(2),0,0);
        texts.addView(title); texts.addView(name);
        TextView discard=text("Descartar",13); discard.setTextColor(c.link); discard.setPadding(dp(12),dp(8),0,dp(8));
        discard.setOnClickListener(v->{ lastLabel=null; lastLabelText=""; awaitingLabelConnection=false; stopConnectWatcher(); show(4); });
        head.addView(texts,new LinearLayout.LayoutParams(0,-2,1)); head.addView(discard);
        card.addView(head);
        LinearLayout actions=new LinearLayout(this); actions.setPadding(0,dp(10),0,0);
        Button configure=new Button(this); configure.setText("Acessar configurações"); styleButton(configure,true);
        configure.setOnClickListener(v->{
            if(lastLabel.ip.isEmpty()) { offerRouter(lastLabel,lastLabelText); return; }
            openRouter(copyOf(lastLabel),false);
        });
        Button details=new Button(this); details.setText("Ver dados"); styleButton(details,false);
        details.setOnClickListener(v->offerRouter(lastLabel,lastLabelText));
        LinearLayout.LayoutParams half=new LinearLayout.LayoutParams(0,-2,1); half.rightMargin=dp(8);
        actions.addView(configure,half); actions.addView(details,new LinearLayout.LayoutParams(0,-2,1));
        card.addView(actions);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(8);
        body.addView(card,lp);
    }
    private EditText dialogField(LinearLayout form,String label,String value,boolean secret) {
        TextView title=new TextView(this); title.setText(label); title.setTextSize(12); title.setPadding(0,dp(10),0,0);
        EditText field=new EditText(this); field.setSingleLine(true); field.setText(value); field.setTextSize(16);
        // Senha visível de propósito: o técnico precisa comparar com a etiqueta.
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|(secret?android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD:android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        form.addView(title); form.addView(field); return field;
    }
    /** Pede ao Android para salvar a rede (o sistema mostra a confirmação). Retorna mensagem de erro ou null. */
    private String connectWifi(String ssid,String password) {
        if(ssid.isEmpty()) return "Informe o nome da rede Wi-Fi.";
        if(!password.isEmpty()&&(password.length()<8||password.length()>63)) return "A senha Wi-Fi precisa ter de 8 a 63 caracteres. Confira com a etiqueta.";
        try {
            WifiNetworkSuggestion.Builder builder=new WifiNetworkSuggestion.Builder().setSsid(ssid);
            if(!password.isEmpty()) builder.setWpa2Passphrase(password);
            ArrayList<WifiNetworkSuggestion> suggestions=new ArrayList<>(); suggestions.add(builder.build());
            Intent intent=new Intent(Settings.ACTION_WIFI_ADD_NETWORKS); intent.putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST,suggestions);
            pendingSsid=ssid;
            startActivityForResult(intent,SAVE_WIFI);
            return null;
        } catch(Exception e) { return "Não foi possível adicionar a rede: "+e.getClass().getSimpleName(); }
    }
    private Network wifiNetwork() {
        for(Network n:cm.getAllNetworks()) {
            NetworkCapabilities caps=cm.getNetworkCapabilities(n);
            if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return n;
        }
        return null;
    }
    private String currentGateway() {
        Network n=wifiNetwork(); LinkProperties lp=n==null?null:cm.getLinkProperties(n);
        if(lp!=null) for(RouteInfo route:lp.getRoutes())
            if(route.isDefaultRoute()&&route.getGateway() instanceof Inet4Address) return route.getGateway().getHostAddress();
        return "";
    }
    private String connectedSsid() {
        WifiInfo info=wm==null?null:wm.getConnectionInfo();
        String s=info==null?null:info.getSSID();
        return s==null||s.equals("<unknown ssid>")?"":s.replace("\"","");
    }
    /** Rede usada pela página do roteador e conexão temporária pedida ao Android (quando o aparelho está em outra rede). */
    private Network routerNetwork;
    private ConnectivityManager.NetworkCallback routerCallback;
    private boolean routerLoaded, routerOnLabelNetwork;
    /** Rede em que o aparelho estava antes da conexão temporária (para avisar se ele não voltar sozinho). */
    private String routerPreviousSsid="";

    /** @param justConnected o aparelho acabou de entrar na rede da etiqueta (mesmo que o Android esconda o nome dela). */
    private void openRouter(RouterLabel target,boolean justConnected) {
        if(routerWeb!=null) { routerWeb.destroy(); routerWeb=null; }
        releaseRouterNetwork();
        awaitingLabelConnection=false; stopConnectWatcher();
        routerTarget=target; routerLoaded=false; routerNetwork=null;
        boolean onLabel=justConnected||!target.ssid.isEmpty()&&target.ssid.equalsIgnoreCase(connectedSsid());
        if(onLabel||target.ssid.isEmpty()||target.wifiPassword.isEmpty()) {
            routerNetwork=wifiNetwork(); routerOnLabelNetwork=onLabel;
        } else { routerPreviousSsid=connectedSsid(); requestLabelNetwork(target); }
        show(7);
    }
    /**
     * Conecta só o app à rede da etiqueta (WifiNetworkSpecifier): o Android pede confirmação e,
     * ao sair da tela, o aparelho volta para a rede anterior. Evita abrir a página de outro roteador
     * com o mesmo IP (192.168.0.1 é comum a vários modelos).
     */
    private void requestLabelNetwork(RouterLabel target) {
        try {
            WifiNetworkSpecifier.Builder spec=new WifiNetworkSpecifier.Builder().setSsid(target.ssid);
            if(target.wifiPassword.length()>=8) spec.setWpa2Passphrase(target.wifiPassword);
            NetworkRequest request=new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(spec.build()).build();
            routerCallback=new ConnectivityManager.NetworkCallback() {
                @Override public void onLinkPropertiesChanged(Network network,LinkProperties lp) {
                    runOnUiThread(()->{
                        if(routerTarget==null||gatewayOf(network).isEmpty()) return; // espera o DHCP
                        if(routerLoaded) {
                            // O Android pode recriar a rede durante a conexão: acompanha a nova sem recarregar a página.
                            if(!network.equals(routerNetwork)) { routerNetwork=network; routerBound=cm.bindProcessToNetwork(network); }
                            return;
                        }
                        routerNetwork=network; routerOnLabelNetwork=true;
                        loadRouter();
                    });
                }
                @Override public void onUnavailable() {
                    runOnUiThread(()->{
                        if(routerStatus==null) return;
                        routerStatus.setText("A rede "+target.ssid+" não foi encontrada ou a conexão foi recusada. Se o Wi-Fi do roteador foi renomeado, conecte-se a ele e toque em Usar rede atual.");
                        if(routerUseCurrent!=null) routerUseCurrent.setVisibility(View.VISIBLE);
                    });
                }
                @Override public void onLost(Network network) {
                    // Só avisa se nenhuma rede nova substituir a perdida em alguns segundos.
                    handler.postDelayed(()->{
                        if(routerStatus==null||!network.equals(routerNetwork)) return;
                        // O Android às vezes recria a rede ao conectar: se ainda estamos no Wi-Fi da etiqueta, só acompanha a nova.
                        Network current=wifiNetwork();
                        if(current!=null&&target.ssid.equalsIgnoreCase(connectedSsid())) { routerNetwork=current; routerBound=cm.bindProcessToNetwork(current); return; }
                        routerStatus.setText("Conexão com "+target.ssid+" perdida. Toque em Recarregar ou volte e tente de novo.");
                    },4000);
                }
            };
            cm.requestNetwork(request,routerCallback,120000);
        } catch(Exception e) {
            routerCallback=null;
            Toast.makeText(this,"Não foi possível pedir a conexão com "+target.ssid+": "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();
        }
    }
    private String gatewayOf(Network network) {
        LinkProperties lp=network==null?null:cm.getLinkProperties(network);
        if(lp!=null) for(RouteInfo route:lp.getRoutes())
            if(route.isDefaultRoute()&&route.getGateway() instanceof Inet4Address) return route.getGateway().getHostAddress();
        return "";
    }
    /** Prende o app à rede do roteador, confere o IP com o gateway e abre a página. */
    private void loadRouter() {
        if(routerWeb==null||routerTarget==null||routerNetwork==null||routerLoaded) return;
        routerLoaded=true;
        if(routerUseCurrent!=null) routerUseCurrent.setVisibility(View.GONE);
        routerBound=cm.bindProcessToNetwork(routerNetwork);
        String gateway=gatewayOf(routerNetwork), note="";
        if(routerOnLabelNetwork&&!gateway.isEmpty()&&!gateway.equals(routerTarget.ip)) {
            note=" • IP corrigido pelo gateway da rede (a etiqueta foi lida como "+routerTarget.ip+")";
            routerTarget.ip=gateway;
        }
        String ssid=connectedSsid();
        if(routerOnLabelNetwork&&!routerTarget.ssid.isEmpty()) ssid=routerTarget.ssid;
        routerStatus.setText("Abrindo http://"+routerTarget.ip+" pela rede "+(ssid.isEmpty()?"Wi-Fi":ssid)+note
            +(!routerOnLabelNetwork&&!routerTarget.ssid.isEmpty()&&!ssid.equalsIgnoreCase(routerTarget.ssid)?" • atenção: a etiqueta é da rede "+routerTarget.ssid:""));
        routerWeb.loadUrl("http://"+routerTarget.ip+"/");
    }
    private void releaseRouterNetwork() {
        if(routerBound) { cm.bindProcessToNetwork(null); routerBound=false; }
        if(routerCallback!=null) { try { cm.unregisterNetworkCallback(routerCallback); } catch(Exception ignored) { } routerCallback=null; }
        routerNetwork=null;
    }
    private View routerPage() {
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        routerStatus=text("",12); routerStatus.setTextColor(c.textSecondary); routerStatus.setPadding(0,0,0,dp(6));
        box.addView(routerStatus);
        LinearLayout actions=new LinearLayout(this);
        Button fill=new Button(this); fill.setText("Preencher login"); styleButton(fill,true); fill.setOnClickListener(v->{routerFillTry=0; tryFillLogin(true);});
        Button reload=new Button(this); reload.setText("Recarregar"); styleButton(reload,false); reload.setOnClickListener(v->{ if(routerWeb!=null) routerWeb.reload(); });
        LinearLayout.LayoutParams half=new LinearLayout.LayoutParams(0,-2,1); half.rightMargin=dp(8);
        actions.addView(fill,half); actions.addView(reload,new LinearLayout.LayoutParams(0,-2,1));
        // Rede da etiqueta não encontrada (ex.: Wi-Fi renomeado): abrir pela rede em que o aparelho já está.
        routerUseCurrent=new Button(this); routerUseCurrent.setText("Usar rede atual"); styleButton(routerUseCurrent,false);
        // Visível enquanto espera a rede da etiqueta: o técnico pode pular a busca a qualquer momento.
        routerUseCurrent.setVisibility(routerCallback!=null&&!routerLoaded?View.VISIBLE:View.GONE);
        routerUseCurrent.setOnClickListener(v->{
            releaseRouterNetwork();
            routerNetwork=wifiNetwork(); routerOnLabelNetwork=false; routerLoaded=false;
            if(routerNetwork==null) { routerStatus.setText("Nenhum Wi-Fi conectado."); return; }
            v.setVisibility(View.GONE); loadRouter();
        });
        LinearLayout.LayoutParams useLp=new LinearLayout.LayoutParams(0,-2,1); useLp.leftMargin=dp(8);
        actions.addView(routerUseCurrent,useLp);
        box.addView(actions);
        if(routerCallback!=null&&routerNetwork==null) routerStatus.setText("Conectando à rede "+routerTarget.ssid+"… confirme no aviso do Android. Ao sair desta tela o aparelho volta para a rede anterior. Se o Wi-Fi foi renomeado, toque em Usar rede atual.");
        else if(routerNetwork==null) routerStatus.setText("Sem Wi-Fi conectado. Conecte à rede do roteador para abrir a página "+routerTarget.ip+".");
        if(routerWeb==null) {
            routerWeb=new android.webkit.WebView(this);
            android.webkit.WebSettings s=routerWeb.getSettings();
            s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true);
            s.setBuiltInZoomControls(true); s.setDisplayZoomControls(false); s.setSaveFormData(false);
            // Interfaces de roteador (ex.: ZTE /2.0/gui) quebram com a identificação de WebView ("; wv"): apresenta-se como o Chrome.
            s.setUserAgentString(s.getUserAgentString().replace("; wv","").replaceAll("Version/[\\d.]+ ",""));
            android.webkit.CookieManager.getInstance().setAcceptCookie(true);
            routerWeb.setWebViewClient(new android.webkit.WebViewClient() {
                @Override public void onPageFinished(android.webkit.WebView view,String url) { routerFillTry=0; tryFillLogin(false); }
                @Override public void onReceivedSslError(android.webkit.WebView view,android.webkit.SslErrorHandler handler,android.net.http.SslError error) {
                    // Roteadores usam certificado próprio, que nunca é "verificado": aceita sem perguntar, mas só para
                    // o IP da etiqueta e só se for endereço de rede local. Qualquer outro site continua exigindo certificado válido.
                    if(isRouterUrl(error.getUrl())&&RouterLabel.isPrivate(routerTarget.ip)) handler.proceed();
                    else handler.cancel();
                }
                @Override public void onReceivedError(android.webkit.WebView view,android.webkit.WebResourceRequest request,android.webkit.WebResourceError error) {
                    if(request.isForMainFrame()&&routerStatus!=null) routerStatus.setText("Não foi possível abrir "+routerTarget.ip+": "+error.getDescription()
                        +". Confira se o aparelho está conectado ao Wi-Fi do roteador e se o IP está correto.");
                }
            });
        } else if(routerWeb.getParent() instanceof android.view.ViewGroup parent) parent.removeView(routerWeb);
        handler.post(this::loadRouter); // já com rede: carrega; senão espera o callback da conexão
        android.widget.FrameLayout frame=new android.widget.FrameLayout(this);
        frame.setBackground(roundRect(Color.WHITE,dp(14),c.border)); frame.setClipToOutline(true); frame.setPadding(dp(1),dp(1),dp(1),dp(1));
        frame.addView(routerWeb,new android.widget.FrameLayout.LayoutParams(-1,-1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1); lp.topMargin=dp(8); lp.bottomMargin=dp(8);
        box.addView(frame,lp);
        return box;
    }
    private boolean isRouterUrl(String url) {
        if(routerTarget==null||url==null) return false;
        String host=Uri.parse(url).getHost();
        return routerTarget.ip.equals(host);
    }
    /** Preenche usuário e senha no formulário de login do roteador (inclusive dentro de frames). Não envia o formulário. */
    private void tryFillLogin(boolean manual) {
        if(routerWeb==null||routerTarget==null||isDestroyed()) return;
        if(!isRouterUrl(routerWeb.getUrl())) { if(manual) Toast.makeText(this,"Esta página não é do roteador "+routerTarget.ip+"; login não preenchido.",Toast.LENGTH_LONG).show(); return; }
        if(routerTarget.adminPassword.isEmpty()&&routerTarget.user.isEmpty()) { if(manual) Toast.makeText(this,"A etiqueta não tem usuário e senha de acesso.",Toast.LENGTH_LONG).show(); return; }
        String js="(function(u,p){"
            +"function vis(e){return !!(e.offsetWidth||e.offsetHeight||e.getClientRects().length)}"
            +"function set(e,v){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');d.set.call(e,v);"
            +"['input','change','keyup','blur'].forEach(function(t){e.dispatchEvent(new Event(t,{bubbles:true}))})}"
            +"function fill(doc){if(!doc)return '';"
            +"var pw=[].slice.call(doc.querySelectorAll('input[type=password]')).filter(vis)[0];"
            +"if(pw){var user=null;var ins=[].slice.call(doc.querySelectorAll('input')).filter(function(e){"
            +"return vis(e)&&/^(text|email|tel)?$/i.test(e.getAttribute('type')||'')&&!e.disabled});"
            +"ins.forEach(function(e){if(e.compareDocumentPosition(pw)&Node.DOCUMENT_POSITION_FOLLOWING)user=e});"
            +"var sel=null;[].slice.call(doc.querySelectorAll('select')).forEach(function(s){if(vis(s)&&(s.compareDocumentPosition(pw)&Node.DOCUMENT_POSITION_FOLLOWING))sel=s});"
            +"if(u&&user&&!user.readOnly)set(user,u);"
            +"else if(u&&sel){[].slice.call(sel.options).forEach(function(o,i){if((o.value||o.text).toUpperCase()==u.toUpperCase())sel.selectedIndex=i});sel.dispatchEvent(new Event('change',{bubbles:true}))}"
            +"if(p)set(pw,p);pw.focus();return 'ok'}"
            +"var fr=doc.querySelectorAll('iframe,frame');for(var i=0;i<fr.length;i++){try{var r=fill(fr[i].contentDocument);if(r)return r}catch(e){}}"
            +"return ''}"
            +"return fill(document)})("+JSONObject.quote(routerTarget.user)+","+JSONObject.quote(routerTarget.adminPassword)+")";
        routerWeb.evaluateJavascript(js,value->{
            if(isDestroyed()||routerStatus==null) return;
            if("\"ok\"".equals(value)) {
                routerStatus.setText("Login preenchido em "+routerTarget.ip+(routerTarget.user.isEmpty()?"":" (usuário "+routerTarget.user+")")+". Confira e toque em Entrar na página.");
            } else if(routerFillTry++<12) {
                // Páginas de login montadas por script demoram a mostrar o formulário.
                handler.postDelayed(()->tryFillLogin(manual),700);
            } else if(routerFillTry==13) {
                routerStatus.setText(manual?"Campo de senha não encontrado nesta página. Se já estiver logado, siga normalmente."
                    :"Página "+routerTarget.ip+" aberta. Se o formulário de login aparecer depois, toque em Preencher login.");
            }
        });
    }
    private void leaveRouter() {
        String labelSsid=routerTarget==null?"":routerTarget.ssid, previous=routerPreviousSsid;
        releaseRouterNetwork();
        if(routerWeb!=null) { routerWeb.stopLoading(); routerWeb.destroy(); routerWeb=null; }
        routerTarget=null; routerStatus=null; routerPreviousSsid="";
        // Se o aparelho trocou de antena (2,4↔5 GHz) durante a conexão temporária, o Android a mantém como conexão
        // comum e não volta sozinho para a rede anterior: avisa e oferece o painel de Wi-Fi.
        if(!labelSsid.isEmpty()&&!previous.isEmpty()&&!previous.equalsIgnoreCase(labelSsid)) handler.postDelayed(()->{
            if(isDestroyed()||!labelSsid.equalsIgnoreCase(connectedSsid())) return;
            new AlertDialog.Builder(this).setTitle("Ainda conectado a "+labelSsid)
                .setMessage("O aparelho continuou na rede do roteador. Antes ele estava em "+previous+". Quer escolher a rede no painel de Wi-Fi?")
                .setPositiveButton("Abrir Wi-Fi",(d,w)->{ try { startActivity(new Intent(Settings.Panel.ACTION_WIFI)); } catch(ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); } })
                .setNegativeButton("Ficar nesta rede",null).show();
        },3000);
    }
    @Override public void onBackPressed() {
        if(tab==11||tab==13) { show(10); return; }
        if(tab==6||tab==12) { show(13); return; } // calculadora → Calculadoras
        if(tab==7) {
            if(routerWeb!=null&&routerWeb.canGoBack()) routerWeb.goBack(); else show(4);
            return;
        }
        if(tab==8) { show(2); return; } // teste de velocidade → Testes
        if(tab==9) { show(3); return; } // sinal por cômodo → Varredura
        if(tab>=0&&tab<=5) { show(10); return; }
        super.onBackPressed();
    }

    // ---------- Teste de velocidade (Brasil Banda Larga, dentro do app) ----------

    private static final String SPEED_TEST_URL="https://www.brasilbandalarga.com.br/";
    private android.webkit.WebView speedWeb;
    private View speedTestPage() {
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout actions=new LinearLayout(this);
        Button back=new Button(this); back.setText("‹  Voltar aos testes"); styleButton(back,false); back.setOnClickListener(v->show(2));
        Button reload=new Button(this); reload.setText("Recarregar"); styleButton(reload,false);
        reload.setOnClickListener(v->{ if(speedWeb!=null) speedWeb.loadUrl(SPEED_TEST_URL); });
        LinearLayout.LayoutParams half=new LinearLayout.LayoutParams(0,-2,1); half.rightMargin=dp(8);
        actions.addView(back,half); actions.addView(reload,new LinearLayout.LayoutParams(0,-2,1));
        box.addView(actions);
        TextView status=text("Mede pela rede em uso agora (Wi-Fi ou dados móveis). O resultado fica na página do medidor; sair desta tela encerra o teste.",12);
        status.setTextColor(c.textSecondary); status.setPadding(0,dp(6),0,0); box.addView(status);
        speedWeb=new android.webkit.WebView(this);
        android.webkit.WebSettings s=speedWeb.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        // O site entrega a celulares Android só a página "baixe o app"; o medidor web aparece para computador.
        // Apresenta-se como Chrome no Linux (mesma versão do WebView) para receber o medidor.
        java.util.regex.Matcher chrome=java.util.regex.Pattern.compile("Chrome/[\\d.]+").matcher(s.getUserAgentString());
        s.setUserAgentString("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
            +(chrome.find()?chrome.group():"Chrome/130.0.0.0")+" Safari/537.36");
        speedWeb.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view,android.webkit.WebResourceRequest request) {
                // Medidor e seus servidores ficam aqui dentro; outros links (redes sociais, lojas) abrem no navegador.
                String host=request.getUrl().getHost();
                if(host!=null&&(host.endsWith("brasilbandalarga.com.br")||host.endsWith("eaq.org.br")||host.endsWith("medidor.eaq.org.br"))) return false;
                openExternal(request.getUrl().toString(),null);
                return true;
            }
            @Override public void onReceivedError(android.webkit.WebView view,android.webkit.WebResourceRequest request,android.webkit.WebResourceError error) {
                if(request.isForMainFrame()) status.setText("Não foi possível abrir o medidor: "+error.getDescription()+". Confira a internet e toque em Recarregar.");
            }
        });
        speedWeb.loadUrl(SPEED_TEST_URL);
        android.widget.FrameLayout frame=new android.widget.FrameLayout(this);
        frame.setBackground(roundRect(Color.WHITE,dp(14),c.border)); frame.setClipToOutline(true); frame.setPadding(dp(1),dp(1),dp(1),dp(1));
        frame.addView(speedWeb,new android.widget.FrameLayout.LayoutParams(-1,-1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,0,1); lp.topMargin=dp(8); lp.bottomMargin=dp(8);
        box.addView(frame,lp);
        return box;
    }
    private void leaveSpeedTest() {
        if(speedWeb!=null) { speedWeb.stopLoading(); speedWeb.loadUrl("about:blank"); speedWeb.destroy(); speedWeb=null; }
    }

    // ---------- Sinal por cômodo ----------

    /** Uma medição do Wi-Fi conectado num ponto do imóvel. */
    private static final class RoomPoint {
        String name, ssid, bssid, apLabel, band, latency="medindo…";
        int rssi, rx, tx, channel;
        long at;
    }
    /** Medições da sessão (somem ao fechar o app; o resumo fica no relatório). */
    private final List<RoomPoint> roomPoints=new ArrayList<>();
    /** Últimas leituras de RSSI (1 por segundo) para tirar a média ao adicionar um ponto. */
    private final ArrayDeque<Integer> roomSamples=new ArrayDeque<>();
    private Runnable roomTicker;
    private LinearLayout roomList;
    private RoomChart roomChart;

    @SuppressWarnings("deprecation") private void addRoomSurveyUi() {
        button("‹  Voltar à varredura",()->show(3));
        primary(button("RSSI na câmera (AR)",()->startActivity(new Intent(this,WifiArCoreActivity.class))));
        // Leitura ao vivo do Wi-Fi conectado.
        LinearLayout live=new LinearLayout(this); live.setOrientation(LinearLayout.VERTICAL);
        live.setPadding(dp(14),dp(10),dp(14),dp(10)); live.setBackground(roundRect(c.surface,dp(14),c.border));
        LinearLayout liveTop=new LinearLayout(this); liveTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView liveSsid=text("—",16); liveSsid.setTypeface(null,android.graphics.Typeface.BOLD); liveSsid.setPadding(0,0,0,0);
        TextView liveSignal=text("—",26); liveSignal.setTypeface(null,android.graphics.Typeface.BOLD); liveSignal.setPadding(0,0,0,0);
        liveTop.addView(liveSsid,new LinearLayout.LayoutParams(0,-2,1)); liveTop.addView(liveSignal);
        TextView liveInfo=text("",13); liveInfo.setTextColor(c.textSecondary); liveInfo.setPadding(0,0,0,0);
        live.addView(liveTop); live.addView(liveInfo);
        LinearLayout.LayoutParams liveLp=new LinearLayout.LayoutParams(-1,-2); liveLp.topMargin=dp(8); body.addView(live,liveLp);

        // Nome do ponto + Adicionar.
        LinearLayout addRow=new LinearLayout(this); addRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText name=input("Cômodo (ex.: Sala, Quarto 1)","");
        Button add=primary(button("Adicionar",()->{}));
        body.removeView(name); body.removeView(add);
        addRow.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams addLp=new LinearLayout.LayoutParams(-2,-2); addLp.leftMargin=dp(8); addRow.addView(add,addLp);
        LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2); rowLp.topMargin=dp(8); body.addView(addRow,rowLp);
        add.setOnClickListener(v->{ addRoomPoint(name.getText().toString().trim()); name.setText(""); });
        note("Vá até cada cômodo, espere uns 3 segundos o sinal estabilizar e toque em Adicionar. A medição usa o Wi-Fi conectado; em rede mesh, o ponto de acesso mostra em qual equipamento o aparelho estava.");

        roomChart=new RoomChart();
        LinearLayout.LayoutParams chartLp=new LinearLayout.LayoutParams(-1,dp(190)); chartLp.topMargin=dp(8);
        roomChart.setBackground(roundRect(c.surface,dp(14),c.border)); body.addView(roomChart,chartLp);
        roomList=new LinearLayout(this); roomList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp=new LinearLayout.LayoutParams(-1,-2); listLp.topMargin=dp(8); body.addView(roomList,listLp);
        renderRoomPoints();
        button("Limpar medições",()->{
            if(roomPoints.isEmpty()) return;
            new AlertDialog.Builder(this).setTitle("Limpar medições?").setMessage("Os "+roomPoints.size()+" pontos desta sessão serão apagados. O que já foi para o relatório continua lá.")
                .setPositiveButton("Limpar",(d,w)->{ roomPoints.clear(); renderRoomPoints(); }).setNegativeButton("Cancelar",null).show();
        });

        // Atualiza a leitura ao vivo a cada segundo enquanto esta tela estiver aberta.
        roomSamples.clear();
        if(roomTicker!=null) handler.removeCallbacks(roomTicker);
        roomTicker=new Runnable() { @Override public void run() {
            if(tab!=9||isDestroyed()) return;
            WifiInfo wi=wm==null?null:wm.getConnectionInfo();
            if(wi==null||wi.getFrequency()<=0) {
                liveSsid.setText("Sem Wi-Fi conectado"); liveSignal.setText("—"); liveSignal.setTextColor(c.textMuted);
                liveInfo.setText("Conecte ao Wi-Fi que vai medir.");
            } else {
                int rssi=wi.getRssi();
                roomSamples.addLast(rssi); while(roomSamples.size()>3) roomSamples.removeFirst();
                String ssid=wi.getSSID()==null||wi.getSSID().equals("<unknown ssid>")?"Wi-Fi conectado":wi.getSSID().replace("\"","");
                liveSsid.setText(ssid); liveSignal.setText(rssi+" dBm"); liveSignal.setTextColor(signalColor(rssi));
                liveInfo.setText("↓ "+wi.getRxLinkSpeedMbps()+"  ↑ "+wi.getTxLinkSpeedMbps()+" Mbps · "+wifiBand(wi.getFrequency())+" · Canal "+channel(wi.getFrequency())
                    +"\nPonto de acesso: "+accessPointLabel(wi.getBSSID()));
            }
            handler.postDelayed(this,1000);
        }};
        handler.post(roomTicker);
    }
    /** Equipamento do BSSID: modelo/fabricante pelo WPS da varredura Wi-Fi, ou o próprio BSSID. */
    private String accessPointLabel(String bssid) {
        if(bssid==null||bssid.equals("02:00:00:00:00:00")) return "não informado (permita a localização)";
        for(ScanResult ap:wifiNetworks) if(bssid.equalsIgnoreCase(ap.BSSID)) {
            WpsInfo w=wpsOf(ap);
            String label=w==null?"":w.label();
            return label.isEmpty()?bssid:label+" · "+bssid;
        }
        return bssid;
    }
    @SuppressWarnings("deprecation") private void addRoomPoint(String name) {
        WifiInfo wi=wm==null?null:wm.getConnectionInfo();
        if(wi==null||wi.getFrequency()<=0) { Toast.makeText(this,"Conecte ao Wi-Fi antes de medir.",Toast.LENGTH_LONG).show(); return; }
        RoomPoint p=new RoomPoint();
        p.name=name.isEmpty()?"Ponto "+(roomPoints.size()+1):name;
        int sum=0; for(int r:roomSamples) sum+=r;
        p.rssi=roomSamples.isEmpty()?wi.getRssi():Math.round((float)sum/roomSamples.size()); // média dos últimos 3 s
        p.rx=wi.getRxLinkSpeedMbps(); p.tx=wi.getTxLinkSpeedMbps();
        p.band=wifiBand(wi.getFrequency()); p.channel=channel(wi.getFrequency());
        p.ssid=wi.getSSID()==null?"":wi.getSSID().replace("\"","");
        p.bssid=wi.getBSSID(); p.apLabel=accessPointLabel(wi.getBSSID()); p.at=System.currentTimeMillis();
        roomPoints.add(p);
        renderRoomPoints();
        // Latência até o gateway (IPv4), medida em segundo plano.
        probes.execute(()-> {
            String[] r=measureLatency(null,false);
            runOnUiThread(()-> {
                p.latency=r[1];
                report.append("\n[ ").append(new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss",Locale.getDefault()).format(new Date(p.at))).append(" ] Sinal por cômodo\n")
                    .append(p.name).append(": ").append(p.rssi).append(" dBm · ↓").append(p.rx).append(" ↑").append(p.tx).append(" Mbps · ")
                    .append(p.band).append(" canal ").append(p.channel).append(" · gateway ").append(p.latency).append(" · ").append(p.ssid).append(" · AP ").append(p.apLabel).append('\n');
                if(tab==9&&!isDestroyed()) renderRoomPoints();
            });
        });
    }
    private void renderRoomPoints() {
        if(roomList==null) return;
        roomList.removeAllViews();
        if(roomChart!=null) roomChart.invalidate();
        if(roomPoints.isEmpty()) {
            TextView empty=text("Nenhum ponto medido ainda.",13); empty.setTextColor(c.textMuted); empty.setPadding(dp(4),dp(4),0,dp(4));
            roomList.addView(empty); return;
        }
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14),dp(4),dp(10),dp(4)); card.setBackground(roundRect(c.surface,dp(14),c.border));
        for(int i=0;i<roomPoints.size();i++) {
            RoomPoint p=roomPoints.get(i);
            if(i>0) { View line=new View(this); line.setBackgroundColor(c.divider); card.addView(line,new LinearLayout.LayoutParams(-1,dp(1))); }
            LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0,dp(6),0,dp(6));
            LinearLayout info=new LinearLayout(this); info.setOrientation(LinearLayout.VERTICAL);
            LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
            TextView pname=text((i+1)+". "+p.name,15); pname.setTypeface(null,android.graphics.Typeface.BOLD); pname.setPadding(0,0,0,0);
            TextView signal=text(p.rssi+" dBm",15); signal.setTypeface(null,android.graphics.Typeface.BOLD); signal.setTextColor(signalColor(p.rssi)); signal.setPadding(0,0,0,0);
            top.addView(pname,new LinearLayout.LayoutParams(0,-2,1)); top.addView(signal);
            TextView details=text("↓ "+p.rx+"  ↑ "+p.tx+" Mbps · "+p.band+" · Canal "+p.channel+" · Gateway "+p.latency,13);
            details.setTextColor(c.textSecondary); details.setPadding(0,0,0,0);
            TextView ap=text("AP "+p.apLabel,11); ap.setTextColor(c.textMuted); ap.setPadding(0,0,0,0);
            info.addView(top); info.addView(details); info.addView(ap);
            TextView remove=text("×",22); remove.setTextColor(c.textMuted); remove.setPadding(dp(12),0,dp(4),0);
            remove.setContentDescription("Remover "+p.name);
            final RoomPoint target=p;
            remove.setOnClickListener(v->{ roomPoints.remove(target); renderRoomPoints(); });
            row.addView(info,new LinearLayout.LayoutParams(0,-2,1)); row.addView(remove);
            card.addView(row);
        }
        roomList.addView(card);
    }
    /** Gráfico do sinal ao longo dos pontos medidos, com faixas de qualidade (como o percurso do UniFi). */
    private final class RoomChart extends View {
        private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        RoomChart() { super(MainActivity.this); }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float w=getWidth(), h=getHeight(), left=dp(40), right=w-dp(14), top=dp(14), bottom=h-dp(30);
            float maxDb=-30, minDb=-90;
            // Faixas: bom (≥ -60), regular (-60 a -70), fraco (< -70).
            int[][] bands={{-30,-60,c.good},{-60,-70,c.warn},{-70,-90,c.bad}};
            for(int[] b:bands) {
                float y1=top+(maxDb-b[0])/(maxDb-minDb)*(bottom-top), y2=top+(maxDb-b[1])/(maxDb-minDb)*(bottom-top);
                paint.setStyle(android.graphics.Paint.Style.FILL); paint.setColor((b[2]&0x00ffffff)|0x1f000000);
                canvas.drawRect(left,y1,right,y2,paint);
            }
            paint.setTextSize(dp(10)); paint.setColor(c.textMuted);
            for(int db=-30;db>=-90;db-=10) { float y=top+(maxDb-db)/(maxDb-minDb)*(bottom-top); canvas.drawText(String.valueOf(db),dp(6),y+dp(4),paint); }
            int n=roomPoints.size();
            if(n==0) {
                paint.setTextSize(dp(12)); paint.setColor(c.textMuted);
                String msg="O gráfico aparece ao adicionar pontos";
                canvas.drawText(msg,(w-paint.measureText(msg))/2,(top+bottom)/2,paint);
                return;
            }
            float step=n==1?0:(right-left-dp(24))/(n-1);
            float[] xs=new float[n], ys=new float[n];
            for(int i=0;i<n;i++) {
                int rssi=Math.max((int)minDb,Math.min((int)maxDb,roomPoints.get(i).rssi));
                xs[i]=n==1?(left+right)/2:left+dp(12)+i*step;
                ys[i]=top+(maxDb-rssi)/(maxDb-minDb)*(bottom-top);
            }
            paint.setStyle(android.graphics.Paint.Style.STROKE); paint.setStrokeWidth(dp(2)); paint.setColor(c.link);
            for(int i=1;i<n;i++) canvas.drawLine(xs[i-1],ys[i-1],xs[i],ys[i],paint);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            for(int i=0;i<n;i++) {
                RoomPoint p=roomPoints.get(i);
                paint.setColor(signalColor(p.rssi)); canvas.drawCircle(xs[i],ys[i],dp(5),paint);
                paint.setColor(c.text); paint.setTextSize(dp(10));
                String v=String.valueOf(p.rssi); canvas.drawText(v,xs[i]-paint.measureText(v)/2,ys[i]-dp(8),paint);
                // Nome curto sob o ponto (número + início do nome).
                paint.setColor(c.textSecondary);
                String label=(i+1)+" "+(p.name.length()>10?p.name.substring(0,9)+"…":p.name);
                if(n>6) label=String.valueOf(i+1);
                float tw=paint.measureText(label);
                canvas.drawText(label,Math.max(0,Math.min(w-tw,xs[i]-tw/2)),h-dp(10),paint);
            }
        }
    }
    @Override protected void onPause() {
        super.onPause();
        activityResumed=false;
        if(wifiRescanTicker!=null) handler.removeCallbacks(wifiRescanTicker);
        // App em segundo plano: o PING -t não continua escondido.
        stopContinuousPing();
    }
    @Override protected void onResume() {
        super.onResume();
        activityResumed=true;
        // Voltando para a aba Wi-Fi: retoma a busca automática (imediata se a última tiver mais de 35 s).
        if(tab==1&&!wifiDetail) scheduleWifiRescan();
        // Voltando do painel de Wi-Fi: se já entrou na rede da etiqueta, oferece a configuração na hora.
        handler.postDelayed(this::checkLabelConnection,800);
        // Voltando da tela "instalar apps desconhecidos": se liberou, segue para a instalação.
        if(pendingUpdateApk!=null&&getPackageManager().canRequestPackageInstalls()&&pendingUpdateApk.exists()) installUpdate(pendingUpdateApk);
    }
    @Override protected void onDestroy() {
        stopContinuousPing();
        stopConnectWatcher();
        releaseRouterNetwork();
        stopBonjourScan();clearScan();handler.removeCallbacksAndMessages(null);worker.shutdownNow();scanWorker.shutdownNow();images.shutdownNow();probes.shutdownNow();vendorWorker.shutdownNow();
        for(java.lang.Process p:processes)p.destroyForcibly();super.onDestroy();
    }
}
