# Técnico Analyzer — Android nativo

## Telas (capturas da v0.42; o menu de ferramentas da v0.52 ainda não tem print)

| Início | Wi-Fi · espectro | Wi-Fi · redes |
|:-:|:-:|:-:|
| <img src="docs/prints/inicio.png" width="240"> | <img src="docs/prints/wifi-espectro.png" width="240"> | <img src="docs/prints/wifi-redes.png" width="240"> |
| **Testes** | **Câmera** | **Calculadora HFC** |
| <img src="docs/prints/testes.png" width="240"> | <img src="docs/prints/camera.png" width="240"> | <img src="docs/prints/calculadora-hfc.png" width="240"> |

Capturas do POCO X5 Pro (Android 14); os endereços MAC (BSSID) foram cobertos.

Ferramentas de campo do Fábio Brendler. Código Java, Android 11+ (API 30), interface em português e processamento local de fotos com ML Kit.

**Versão atual: 0.60 (versionCode 51).** O RSSI na câmera (AR) usa ARCore: etiquetas de sinal (dBm e latência) ancoradas no local real da medição, soltas sozinhas a cada 2 m (modo Auto) ou com Fixar ponto; sem ARCore cai no modo por giroscópio. Versão 0.59: A tela Informações localiza o nome comercial de modelos recentes (tabela embutida + lista do Google Play, com cache). Versão 0.58: a Calculadora HFC embarcada foi atualizada para a versão 0.34: o alerta de sinal desalinhado usa a faixa de TX do TAP de 36 a 43 dBmV (antes 37 a 44); a G-PON já estava atual (0.71). Versão 0.57: na aba Wi-Fi o RSSI das redes próximas volta a atualizar: nova busca ao entrar na aba e a cada 35 s enquanto ela está aberta (antes só a primeira entrada buscava e a lista ficava presa no cache até reabrir o app), sinal ao vivo no rádio conectado e idade das leituras antigas. Versão anterior: O cartão **Calculadoras** do menu (antes "Calculadora HFC") abre uma tela para escolher a tecnologia: **Calculadora HFC** ou a nova **Calculadora G-PON** (da NAP/DIO à ONT, 1490 nm), ambas embarcadas no APK, sem internet, no layout de celular; voltar de uma calculadora retorna à tela Calculadoras. No fim do menu, o cartão **VoIP** abre a consulta pública de numeração da ABR Telecom (`consultanumero.abrtelecom.com.br`): a tela tem um único botão que abre o site no navegador, onde o técnico digita o número e vê a operadora atual e a portabilidade. A tela Informações mantém, entre a ficha do aparelho e o suporte a padrões Wi-Fi, o cartão **"Verifique o celular do cliente"**: QR code gerado no próprio aparelho que abre `https://tecnico-analyzer.pages.dev/` no navegador do cliente (ficha do aparelho dele, sem instalar nada), com link tocável e compartilhamento. Menu de ferramentas com cartões que crescem conforme o conteúdo (na 0.52 o texto de apoio era cortado em telas de densidade alta); a barra inferior compacta saiu e as telas internas voltam ao menu pelo cabeçalho ou pelo botão Voltar. Inclui o Visual Trace (0.50) e a correção do fechamento da aba Testes (0.51).

Build debug e release assinado compilados localmente com Gradle 9.6.0, AGP 9.5.1 e JDK 17. Ainda **não** houve homologação em aparelhos reais de campo: o roteiro está em `VALIDACAO.md`.

## Como gerar o APK

1. Instale Android Studio com JDK 17, Android SDK Platform 35 e Build Tools 35.0.0.
2. Abra esta pasta (`TecnicoAnalyzer`) como projeto existente.
3. Toolchain: **Gradle 9.6.0 + AGP 9.5.1**. O repositório traz `gradle/wrapper/gradle-wrapper.properties`, porém **sem** `gradlew`/`gradlew.bat` e sem o JAR do wrapper: use o Gradle 9.6.0 instalado (`gradle`) ou rode `gradle wrapper` uma vez para criar os scripts.
4. Sincronize as dependências (requer internet) e compile com `gradle :app:assembleDebug` ou `gradle :app:assembleRelease` (ou **Build > Build APK(s)**).
5. Saídas: depuração em `app/build/outputs/apk/debug/app-debug.apk`; release em `app/build/outputs/apk/release/app-release.apk` (minificado, `shrinkResources`, ABIs arm64-v8a e armeabi-v7a, ~30 MB).
6. Assinatura do release: crie `keystore.properties` na raiz (fora do Git, já no `.gitignore`) com `storeFile`, `storePassword`, `keyAlias` e `keyPassword`. Sem esse arquivo o release sai sem assinatura e não instala.
7. Instale no aparelho Android 11+, libere localização precisa/Dispositivos próximos quando solicitado e ative a localização para a busca Wi-Fi.

CI: `.github/workflows/android.yml` ("Gerar APK de teste") roda por acionamento manual (`workflow_dispatch`; Actions > Run workflow). Ele compila `:app:assembleDebug`, executa os testes unitários, roda `lintDebug` sem bloquear o build e publica os artefatos `TecnicoAnalyzer-debug` e `relatorios-testes-e-lint`.

Dependências fixadas: AGP 9.5.1, Gradle 9.6.0, AndroidX Core 1.15.0, SwipeRefreshLayout 1.1.0, ML Kit Text Recognition 16.0.1, ML Kit Barcode Scanning 17.3.0 e JUnit 4.13.2.

## Publicando uma atualização

O aviso de atualização dentro do app não lê este repositório: ele consulta a última release do canal **público** `fbrendler/tecnico-analyzer-download` (`releases/latest`, asset `tecnico-analyzer.apk`) e abre `https://fbrendler.github.io/tecnico-analyzer-download/` como página de download. Publicar só aqui não chega ao celular de ninguém.

1. Gere o release assinado: `gradle :app:assembleRelease` (precisa de `keystore.properties`).
2. Copie `app/build/outputs/apk/release/app-release.apk` para um arquivo chamado **exatamente** `tecnico-analyzer.apk`.
3. Publique no canal: `gh release create vX.YY tecnico-analyzer.apk -R fbrendler/tecnico-analyzer-download --title "Tecnico Analyzer X.YY" --notes-file notas.md`.
4. Atualize o `index.html` do canal (versão, tamanho, SHA-256 no rodapé e "Novidades").
5. Confira `https://api.github.com/repos/fbrendler/tecnico-analyzer-download/releases/latest`: precisa trazer a tag nova e o asset `tecnico-analyzer.apk`. Um app antigo avisa ~2,5 s depois de abrir, ou em **Sobre › Verificar atualização**.

Assinatura: o APK do canal tem de ser assinado com a mesma chave do que já está instalado, senão o Android recusa ("assinatura diferente" — desinstalar e reinstalar resolve uma vez). Builds `debug` usam o pacote `.teste` e nunca atualizam o app publicado: são outro aplicativo.

## Recursos e limites reais

| Recurso solicitado | Estado do código v0.52 |
|---|---|
| Speedtest Ookla | Três caminhos: **Brasil Banda Larga** (medidor oficial EAQ/Anatel) e **Speedtest CLI Android** (medidor em Java nos servidores Claro, resultado em JSON) rodam dentro do app; **Speedtest (Ookla)** abre o app ou o site oficial. O SDK da Ookla não é embarcado. |
| Ping | Executa `/system/bin/ping`, 4 pacotes, tempo limitado. Pode ser bloqueado ou variar no fabricante; usa rede padrão do sistema. |
| Tracert/traceroute | **Visual Trace** (v0.50): traceroute visual IPv4/IPv6, até 30 saltos, cancelamento e exportação. Mapa aproximado opcional de até 10 saltos públicos via ipwho.is + Leaflet/OpenStreetMap, só quando ativado; a lista continua disponível quando roteadores não respondem. Sem saltos simulados. |
| IPv4/IPv6 da interface | `LinkProperties`, incluindo prefixo, gateway e interface. IPv6 local não é automaticamente chamado de público. |
| IPv4/IPv6 públicos | Consultas separadas api4.ipify.org/api6.ipify.org. Falha de serviço não prova ausência da família IP. |
| DNS IPv4/IPv6 | DNS configurado na interface e estado de DNS privado. Não identifica DoH próprio de outros apps. |
| Provedor | Consulta ipwho.is e mostra ISP/ASN estimados e IP usado nessa consulta; VPN pode mudar o resultado. |
| Wi-Fi | SSID, BSSID, RSSI em dBm, frequência, canal, padrão, taxas PHY TX/RX, scan ordenado por sinal. Campos podem ser ocultos por permissões/sistema. |
| 2,4 / 5 / 6 GHz | Lidos quando hardware, permissões e AP disponibilizam dados. Não habilita bandas que o aparelho não suporta. |
| Largura de canal | Anunciada pelo AP via `ScanResult`, incluindo 20/40/80/160/80+80/320 MHz quando exposta. Não é largura efetiva negociada. |
| Band steering | Tela em Testes (v0.48) compara 2,4 e 5 GHz do mesmo SSID: canal, largura, BSSID, delta em dB, veredito e histórico das trocas da sessão. Não troca a banda pelo app. |
| MIMO/NSS | Exibe indisponibilidade. Não infere número de streams por taxa PHY. Integração com controladora/fabricante pendente. |
| Dispositivos na LAN | Sondagem ICMP/TCP de IPv4 /24 a /30 (máximo 254 IPs), 16 tarefas paralelas. Limitada a uma sub-rede local. Sem varredura IPv6, mDNS, SSDP ou integração DHCP nesta versão. |
| Clientes Wi-Fi versus cabo | Não distingue por sondagem IP. Precisa da tabela de associações/portas de um roteador, switch ou controladora compatível. |
| MAC e fabricante de cada cliente | Pendente de integração com roteador/controladora e base OUI. Sem acesso genérico confiável no Android moderno; MAC aleatório limita identificação. |
| Portas abertas | Conexão TCP em até 64 portas por alvo; timeout e erro são tratados separadamente. Sem teste UDP ou abertura externa pelo NAT. |
| Câmera para Wi-Fi | Foto ou imagem de QR Wi-Fi, confirmação do usuário e do Android; redes abertas/WPA/WPA2 pessoal. Não implementa WEP, EAP, rede oculta ou SAE exclusivo. |
| OCR estilo Lens | Extrai texto latino de foto ou imagem e permite selecionar/copiar/compartilhar via relatório. Sem busca visual, tradução ou OCR em vídeo. |
| Calculadoras | **HFC** (`assets/hfc`): RG6/RG11, divisores e DCs. **G-PON** (`assets/gpon`, cópia da 0.71 de `fbrendler/gpon-calculator-fbrendler`): potência na NAP/DIO, fibra a 0,00023 dB/m, divisor 1:2, cordões, conectores e PTO, faixa estimada de RX na ONT e comparação com −25 a 0 dBm (NAP/DIO) e −27 a −8 dBm (ONT). Calculadoras, não medição de potência. |
| Relatório | Resultados com data/hora, compartilhamento pelo Android e limpeza. Sessão em memória; sem histórico durável ou PDF. |

## Privacidade e operação

- Sem root, telemetria própria ou backend do projeto.
- Consultas externas acontecem apenas após tocar em Consultar e confirmar o aviso. ipify/ipwho.is recebem o IP e metadados normais da conexão; o Speedtest tem política própria. Disponibilidade e quotas desses serviços podem mudar.
- Fotos são processadas no aparelho pelos modelos ML Kit embarcados. Capturas ficam no cache privado até limpeza pelo sistema; imagens abertas não são copiadas para uma galeria pública.
- Senhas de QR Wi-Fi não entram no relatório. Texto extraído por OCR pode conter senhas ou dados pessoais: revise antes de compartilhar.
- A permissão de câmera não é necessária para delegar a captura ao aplicativo de câmera do aparelho. Acesso a imagens usa o seletor do Android, sem permissão ampla de galeria.
- Uma resposta negativa a ping/scan não indica necessariamente defeito: isolamento de clientes, firewalls e economia de bateria podem bloquear sondagens.
- Testes usam a rede ativa ou a rede padrão do sistema indicada na tela. Não existe seleção manual/bloqueio de transporte; desative dados móveis/VPN quando precisar garantir um ensaio exclusivo no Wi-Fi.
- Não há serviço em segundo plano. A saída da Activity encerra o executor e processos. Rotação pode interromper testes; execute novamente. Relatório é mantido no estado da Activity quando possível, sem persistência garantida após encerramento do processo.

## Próximos recursos sugeridos

1. **iPerf3 local**: separar capacidade do Wi-Fi/LAN do desempenho do acesso à internet, com servidor no notebook do técnico.
2. **Perda, jitter e latência sob carga**: bateria de testes controlada com metas e comparação antes/depois. O ping atual apenas mostra saída bruta.
3. **Cobertura por cômodo**: salvar RSSI, banda e desempenho em pontos nomeados, com relatório comparativo.
4. **Diagnóstico DNS**: comparar resolução do DNS configurado com servidores escolhidos, latência, timeout, A/AAAA e validação de DNS64/NAT64.
5. **Indício de CGNAT/duplo NAT**: comparação assistida com IP WAN informado/lido do roteador; IP privado do celular sozinho não comprova CGNAT.
6. **Inventário integrado ao CPE**: DHCP/ARP, dispositivos associados, MAC, OUI e tipo de conexão via APIs documentadas. Credenciais no Android Keystore.
7. **XGS-PON**: incluir nas Calculadoras o orçamento óptico de XGS-PON (a G-PON já existe desde a 0.56).
8. **Leitura de etiquetas**: extrair serial, MAC, SSID e número de patrimônio com revisão manual e vínculo à ordem de serviço.
9. **Laudo técnico**: histórico local, PDF, fotos autorizadas, ordem de serviço e comparação antes/depois.
10. **Segurança Wi-Fi**: classificar WPA2/WPA3 e alertar sobre rede aberta; recomendação de canal deve considerar redes sobrepostas e limitações da medição.

## Roteiro de teste em aparelho

Veja `VALIDACAO.md`. Não use esta versão para laudos oficiais antes de executar o roteiro em modelos representativos.

## Referências primárias

- https://developer.android.com/reference/android/net/LinkProperties
- https://developer.android.com/reference/android/net/wifi/WifiInfo
- https://developer.android.com/reference/android/net/wifi/ScanResult
- https://developer.android.com/about/versions/10/privacy/changes
- https://developer.android.com/develop/connectivity/wifi/wifi-save-network-passpoint-config
- https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- https://developers.google.com/ml-kit/vision/barcode-scanning/android
- https://www.ookla.com/speedtest-sdk

Network Analyzer, Fing, WiFiman e WiFi Analyzer servem como referências funcionais mencionadas pelo solicitante. Nenhum código, marca gráfica ou layout desses aplicativos foi copiado.
