# Validação de campo — ainda não executada

## Build

- [ ] Sincronizar dependências e compilar `:app:assembleDebug` com Gradle 8.9 / JDK 17 / SDK 35.
- [ ] Executar `gradle :app:testDebugUnitTest`; todos os testes de `NetUtilsTest` devem passar.
- [ ] Executar `gradle :app:lintDebug`; corrigir falhas antes de distribuição.
- [ ] Instalar em Android 11 e versão recente; confirmar navegação, tamanho de fonte, barras do sistema e rotação.
- [ ] Android 11–14 e 15+: conteúdo não fica atrás da barra de status/navegação; teclado não cobre os campos da aba Testes.

## Rede

- [ ] Comparar IPv4, IPv6, gateway, DNS e interface com configuração conhecida.
- [ ] Repetir sem internet, sem IPv6, em Ethernet por USB e com VPN.
- [ ] Conferir aviso antes das consultas públicas, erro de serviço e provedor estimado.
- [ ] Conferir que Speedtest abre externamente e que não aparece resultado fictício no app.
- [ ] Ping de gateway, domínio, IPv6 literal (`::1`, `2606:4700:4700::1111`), domínio só com AAAA, host sem resposta; conferir contagem, código de saída e limite de tempo.
- [ ] Traceroute presente/ausente, destino sem resposta e cancelamento ao encerrar Activity.
- [ ] Testar TCP contra servidor conhecido aberto, porta recusada e firewall silencioso. Verificar resultado por IP literal IPv4 e IPv6.
- [ ] Portas: `22,,80,` aceito; `8000-8010` expandido; `0`, `65536`, `abc`, `10-5` e mais de 64 portas mostram mensagem clara, sem entrar no relatório.
- [ ] Comparar resolução A/AAAA com respostas conhecidas do DNS da rede.

## Wi-Fi e inventário

- [ ] Permissões concedidas/negadas e localização precisa/aproximada; não travar nem inventar campos ocultos.
- [ ] Android 13+: negar "Dispositivos próximos" e conferir que o app informa quais permissões faltam.
- [ ] Localização do sistema desligada: busca de redes avisa em vez de retornar lista vazia.
- [ ] AP de 2,4 GHz, 5 GHz e 6 GHz em celular compatível; comparar canal e RSSI com ferramenta de referência.
- [ ] Comparar largura anunciada no scan com configuração do AP; verificar aviso de dado em cache e idade.
- [ ] Repetir scans rapidamente, testar limitação do sistema e timeout de 15 segundos.
- [ ] Tocar em outro teste durante a busca/descoberta: deve aparecer "Aguarde o teste atual terminar".
- [ ] Em /24, /25 e /30 conferir IPs conhecidos que respondem. Redes maiores precisam mostrar limite, sem fingir scan completo.
- [ ] Dispositivo silencioso/isolado deve permanecer uma limitação declarada; não classificá-lo como desconectado.
- [ ] Confirmar que MAC/fabricante, MIMO e cabo/Wi-Fi não são preenchidos com valores supostos.

## Fotos e dados

- [ ] Tirar foto e selecionar imagem para OCR; validar foco, rotação, imagem grande (12 MP+) sem travar a tela, e imagem sem texto.
- [ ] QR aberto e WPA2 com caracteres especiais; confirmar que SSID é mostrado e senha fica oculta.
- [ ] Recusar conexão, salvar rede, rede já existente, WEP e QR inválido.
- [ ] Confirmar associação real em Ajustes antes de afirmar conexão; teste sem app de câmera.
- [ ] Compartilhar relatório somente após escolha do aplicativo pelo usuário; conferir data/hora e limpeza.
- [ ] Verificar que `cache/captures` fica vazio após processar a foto, após cancelar a câmera e ao reabrir o app.
- [ ] Relatório grande (vários OCRs) sobrevive à rotação sem fechar o app; reabrir o app do zero começa com relatório vazio.
- [ ] Verificar ausência de senhas QR nos relatórios.

## Critério de saída

Release de testes somente após build, lint e roteiro básico em aparelho. Release de produção também exige gestão de dependências, revisão de privacidade, assinatura segura, testes de cancelamento/rotação e política de retenção. Funcionalidades marcadas como pendentes no README não devem ser anunciadas como prontas.
