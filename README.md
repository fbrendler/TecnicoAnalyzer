# Técnico Analyzer — Android nativo

## Telas (v0.42)

| Início | Wi-Fi · espectro | Wi-Fi · redes |
|:-:|:-:|:-:|
| <img src="docs/prints/inicio.png" width="240"> | <img src="docs/prints/wifi-espectro.png" width="240"> | <img src="docs/prints/wifi-redes.png" width="240"> |
| **Testes** | **Câmera** | **Calculadora HFC** |
| <img src="docs/prints/testes.png" width="240"> | <img src="docs/prints/camera.png" width="240"> | <img src="docs/prints/calculadora-hfc.png" width="240"> |

Capturas do POCO X5 Pro (Android 14); os endereços MAC (BSSID) foram cobertos.

Primeira base experimental para ferramentas de campo do Fábio Brendler.
Código Java, Android 11+ (API 30), interface em português e processamento local de fotos com ML Kit.

**Entrega: projeto fonte v0.1.0. Não é APK instalado, homologado ou compilado.**
O ambiente de criação não dispõe de SDK Android/Gradle/JDK 17. A validação feita é estrutural; é necessário compilar e testar em aparelhos reais.

## Como gerar o APK

1. Instale Android Studio com JDK 17, Android SDK Platform 35 e Build Tools compatíveis.
2. Abra esta pasta (`TecnicoAnalyzer`) como projeto existente.
3. Se o Studio pedir a distribuição do Gradle, selecione **Gradle 8.9**. O projeto não contém Gradle Wrapper nem binários baixados.
4. Sincronize as dependências (requer internet) e use **Build > Build APK(s)**, ou execute `gradle :app:assembleDebug` com Gradle 8.9 instalado.
5. O APK de depuração fica em `app/build/outputs/apk/debug/app-debug.apk`.
6. Instale no aparelho Android 11+, libere localização precisa/Dispositivos próximos quando solicitado e ative a localização para busca Wi-Fi.

Alternativa: envie o projeto para um repositório seu no GitHub, incluindo `.github/workflows/android.yml`; execute o workflow manualmente na aba Actions e baixe o artefato `TecnicoAnalyzer-debug`. O workflow foi fornecido, mas não executado nesta entrega. Não foi criado repositório nem enviado código para terceiros.

Dependências fixadas: AGP 8.7.3, AndroidX Core 1.15.0, ML Kit Text Recognition 16.0.1 e Barcode Scanning 17.3.0. A compatibilidade de build precisa ser confirmada na primeira compilação.

## Recursos e limites reais

| Recurso solicitado | Estado do código v0.1 |
|---|---|
| Speedtest Ookla | Abre o site oficial no navegador/app associado. Sem integração ou importação de resultados. SDK embarcado pendente de acesso comercial e documentação da Ookla. |
| Ping | Executa `/system/bin/ping`, 4 pacotes, tempo limitado. Pode ser bloqueado ou variar no fabricante; usa rede padrão do sistema. |
| Tracert/traceroute | Tenta binário do sistema se existir. Frequentemente indisponível no Android; implementação nativa portátil pendente. Não simula saltos. |
| IPv4/IPv6 da interface | `LinkProperties`, incluindo prefixo, gateway e interface. IPv6 local não é automaticamente chamado de público. |
| IPv4/IPv6 públicos | Consultas separadas api4.ipify.org/api6.ipify.org. Falha de serviço não prova ausência da família IP. |
| DNS IPv4/IPv6 | DNS configurado na interface e estado de DNS privado. Não identifica DoH próprio de outros apps. |
| Provedor | Consulta ipwho.is e mostra ISP/ASN estimados e IP usado nessa consulta; VPN pode mudar o resultado. |
| Wi-Fi | SSID, BSSID, RSSI em dBm, frequência, canal, padrão, taxas PHY TX/RX, scan ordenado por sinal. Campos podem ser ocultos por permissões/sistema. |
| 2,4 / 5 / 6 GHz | Lidos quando hardware, permissões e AP disponibilizam dados. Não habilita bandas que o aparelho não suporta. |
| Largura de canal | Anunciada pelo AP via `ScanResult`, incluindo 20/40/80/160/80+80/320 MHz quando exposta. Não é largura efetiva negociada. |
| MIMO/NSS | Exibe indisponibilidade. Não infere número de streams por taxa PHY. Integração com controladora/fabricante pendente. |
| Dispositivos na LAN | Sondagem ICMP/TCP de IPv4 /24 a /30 (máximo 254 IPs), 16 tarefas paralelas. Limitada a uma sub-rede local. Sem varredura IPv6, mDNS, SSDP ou integração DHCP nesta versão. |
| Clientes Wi-Fi versus cabo | Não distingue por sondagem IP. Precisa da tabela de associações/portas de um roteador, switch ou controladora compatível. |
| MAC e fabricante de cada cliente | Pendente de integração com roteador/controladora e base OUI. Sem acesso genérico confiável no Android moderno; MAC aleatório limita identificação. |
| Portas abertas | Conexão TCP em até 64 portas por alvo; timeout e erro são tratados separadamente. Sem teste UDP ou abertura externa pelo NAT. |
| Câmera para Wi-Fi | Foto ou imagem de QR Wi-Fi, confirmação do usuário e do Android; redes abertas/WPA/WPA2 pessoal. Não implementa WEP, EAP, rede oculta ou SAE exclusivo. |
| OCR estilo Lens | Extrai texto latino de foto ou imagem e permite selecionar/copiar/compartilhar via relatório. Sem busca visual, tradução ou OCR em vídeo. |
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
7. **Ferramentas HFC e GPON/XGS-PON**: orçamento óptico, perdas por conector/splitter/PTO, atenuação de coaxial e consulta de faixas de referência. Calculadoras, não medições de potência feitas pelo celular.
8. **Leitura de etiquetas**: extrair serial, MAC, SSID e número de patrimônio com revisão manual e vínculo à ordem de serviço.
9. **Laudo técnico**: histórico local, PDF, fotos autorizadas, ordem de serviço e comparação antes/depois.
10. **Segurança Wi-Fi**: classificar WPA2/WPA3 e alertar sobre rede aberta; recomendação de canal deve considerar redes sobrepostas e limitações da medição.

## Roteiro de teste em aparelho

Veja `VALIDACAO.md`. Não use esta versão para laudos oficiais antes de compilar e executar o roteiro em modelos representativos.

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
