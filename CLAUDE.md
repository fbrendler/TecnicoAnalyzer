# Técnico Analyzer — instruções para o Claude

App Android nativo (Java, Android 11+/API 30) de ferramentas de campo para técnicos. Responda sempre em **português do Brasil**; a interface do app também é em português.

## Onde as coisas estão (computador do Fábio, Windows)

| O quê | Caminho |
|---|---|
| Este projeto | `C:\APPs\Ferramentas\TecnicoAnalyzer\codigo` |
| Página de download (repo público) | `C:\APPs\Ferramentas\TecnicoAnalyzer\download-pagina` — se não existir: `git clone https://github.com/fbrendler/tecnico-analyzer-download.git download-pagina` dentro de `C:\APPs\Ferramentas\TecnicoAnalyzer` |
| Chave de assinatura | `C:\Users\DELL7070\OneDrive\FÁBIO\tecnico-analyzer-assinatura\tecnico-analyzer-release.jks` (cópia de segurança no Google Drive, pasta `tecnico-analyzer`) |
| Senhas da chave | `keystore.properties` na raiz deste projeto (fora do Git) |
| Gradle 9.6.0 | `%USERPROFILE%\.gradle\wrapper\dists\gradle-9.6.0-bin\...\bin\gradle.bat` (o projeto **não** tem `gradlew`) |
| JDK | JBR do Android Studio (JDK 25) funciona; o CI usa JDK 17 |
| apksigner | `%LOCALAPPDATA%\Android\Sdk\build-tools\<versão>\apksigner.bat` |

Caminhos do OneDrive têm acento (`FÁBIO`): o PowerShell pode mostrar `F├üBIO`, é só exibição. O `app/build.gradle` lê o `keystore.properties` em UTF-8.

## Regras

- **Nunca** leia, mostre, copie ou faça commit de `keystore.properties`, `*.jks`, `*.keystore` ou senhas. Para assinar, só rode o Gradle.
- **Nunca** assine com outra chave: o Android recusa a atualização e todos os técnicos teriam que desinstalar o app.
- Não publique release nem faça push para `main` sem o Fábio pedir.
- Arquivos `.java`/`.gradle`/`.md` em UTF-8.

## Cada alteração no app (convenção do projeto)

1. `app/build.gradle`: `versionName` +0.01 e `versionCode` +1.
2. `MainActivity.java`: nova entrada **no topo** de `CHANGELOG` (aparece na tela Sobre).
3. `README.md`: atualizar a linha **"Versão atual: X.YY (versionCode N)."** com o resumo da novidade.
4. Criar `DESCRITIVO_vX.YY.txt` no mesmo formato dos anteriores.

## Build e testes

```powershell
gradle :app:assembleDebug :app:testDebugUnitTest   # APK de teste + testes unitários
gradle :app:assembleRelease                        # APK oficial assinado
```

- Debug: pacote `br.com.brendler.tecnicoanalyzer.teste` — instala **ao lado** do app oficial, sem conflito. O ▶ Run do Android Studio usa esse.
- Release: `app\build\outputs\apk\release\app-release.apk` (~30 MB, minificado, só arm64-v8a e armeabi-v7a).
- CI: `.github/workflows/android.yml` ("Gerar APK de teste"), acionamento manual; compila debug, roda testes e lint.

## Publicar uma versão

Use o comando `/publicar` (arquivo `.claude/commands/publicar.md`), que tem o passo a passo completo e as conferências.

O aviso de atualização dentro do app lê a última release de `fbrendler/tecnico-analyzer-download` (asset `tecnico-analyzer.apk`). Publicar só neste repositório não chega a ninguém.

## Código

- Quase toda a interface está em `MainActivity.java` (abas por índice em `show(int)`; `tab==1` é Wi-Fi). Telas separadas: `BandSteeringActivity`, `WifiArActivity`, `SpeedtestClaroActivity`.
- Calculadoras HFC e G-PON são páginas web embarcadas em `app/src/main/assets/hfc` e `assets/gpon`.
- Wi-Fi: o Android limita `startScan()` a 4 buscas a cada 2 min por app em primeiro plano. A aba Wi-Fi busca ao entrar e a cada 35 s (`WIFI_RESCAN_MS`); o RSSI da rede conectada vem ao vivo do `WifiInfo`.
- Testes unitários em `app/src/test/java/...` (JUnit 4) para a lógica pura (`BandSteering`, `NetUtils`, etc.).
