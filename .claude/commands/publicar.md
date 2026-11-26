---
description: Gera o APK assinado, confere e publica a versão no canal de download
---

Publique a versão atual do Técnico Analyzer. Siga os passos na ordem e **pare e me avise** se qualquer conferência falhar. Nunca leia nem mostre o `keystore.properties`.

1. **Conferir o código**
   - `git status`: não pode haver alteração sem commit. Branch `main` atualizada com `origin/main`.
   - Ler `versionName`/`versionCode` em `app/build.gradle` (chame de X.YY).
   - Conferir que existem: entrada X.YY no topo do `CHANGELOG` da `MainActivity.java`, "Versão atual: X.YY" no `README.md` e `DESCRITIVO_vX.YY.txt`.
   - Conferir que a tag `vX.YY` ainda **não** existe em `fbrendler/tecnico-analyzer-download`.

2. **Build**: `gradle :app:testDebugUnitTest :app:assembleRelease`. Precisa terminar com BUILD SUCCESSFUL.

3. **Conferir o APK** `app\build\outputs\apk\release\app-release.apk`
   - tamanho (bytes e MB) e SHA-256 (`certutil -hashfile ... SHA256`);
   - baixar a release atual (`https://github.com/fbrendler/tecnico-analyzer-download/releases/latest/download/tecnico-analyzer.apk`) para uma pasta temporária e rodar `apksigner verify --print-certs` nos dois. O SHA-256 do certificado tem que ser **igual**. Se for diferente, PARE.
   - `aapt dump badging` (ou `apksigner`/manifest) deve mostrar `versionName` X.YY e pacote `br.com.brendler.tecnicoanalyzer` (sem `.teste`).

4. **Mostrar um resumo e pedir minha confirmação** antes de publicar: versão, tamanho, SHA-256, certificado conferido e as notas da release (baseadas no `DESCRITIVO_vX.YY.txt`).

5. **Publicar** (só depois do meu "ok"):
   - copiar para `C:\APPs\Ferramentas\TecnicoAnalyzer\apk\tecnico-analyzer.apk` (nome exato);
   - `gh release create vX.YY C:\APPs\Ferramentas\TecnicoAnalyzer\apk\tecnico-analyzer.apk -R fbrendler/tecnico-analyzer-download --title "Tecnico Analyzer X.YY" --notes-file <notas.md> --latest`;
   - conferir: baixar de novo o link `releases/latest/download/tecnico-analyzer.apk` e comparar o SHA-256 com o do passo 3. (Evite `gh release view --json isLatest`: o campo não existe nesta versão do `gh`.)

6. **Página de download** em `C:\APPs\Ferramentas\TecnicoAnalyzer\download-pagina\index.html` (fazer `git pull` antes):
   - "Versão X.YY · 30 MB" (tamanho arredondado);
   - novo bloco "Novidades da X.YY" no topo da seção de novidades; o anterior vira "Na X.YY-0.01";
   - no texto de instalação: "Quem estiver entre a 0.41 e a <versão anterior> recebe o aviso da X.YY";
   - rodapé: `SHA-256 do APK X.YY: <hash em minúsculas>`;
   - commit "Pagina: versao X.YY" e push para `main` (o GitHub Pages publica sozinho).

7. **Push do código**: se houver commits locais em `main` neste projeto, `git push origin main`.

No fim, me mostre: link da release, tamanho, SHA-256 e se a página foi atualizada.
