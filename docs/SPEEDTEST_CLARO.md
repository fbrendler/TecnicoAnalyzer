# Speedtest CLI Android — medidor embarcado (servidores Claro / Ookla)

Mede latência, download e upload **dentro do app**, contra o servidor Claro da cidade — sem abrir o
app da Ookla e sem depender do binário do CLI (que o Android bloqueia em processo de app por
seccomp: `SIGSYS`, testado em Android 14/16).

## Por que não usar o binário do Speedtest CLI

O CLI oficial é estático (musl) e roda em Android via `adb`, mas **não** dentro de um app: o
processo é morto pelo seccomp do Android (`exit 159 = 128 + SIGSYS`) ao chamar uma syscall não
permitida para apps. Não é permissão de arquivo nem `targetSdk`; é política de kernel. Sem root,
não há flag que resolva. Por isso o medidor aqui é código Java, usando os mesmos servidores.

## O que foi medido (aparelho real, Wi-Fi 6, servidor FLN id 16338)

| Implementação | Download | Upload | Ping |
|---|---|---|---|
| CLI oficial (referência) | 814 Mbps | 670 Mbps | 7,1 ms |
| Medidor do app (`SpeedtestClaro`, 4 streams) | 759 Mbps | 660 Mbps | 7,8 ms |
| Medidor do app (8 streams) | 728 Mbps | 656 Mbps | 6,1 ms |

Diferença de ~7% no download (o CLI usa mais conexões e um protocolo próprio); upload e ping
ficaram equivalentes. Para aferição de campo (o uso do app), é a mesma ordem de grandeza.

## Como funciona

Três etapas contra `http://<host-do-servidor>:8080`:

1. **Latência**: 10 GETs em `/speedtest/latency.txt` (2 primeiras descartadas). Ping = média;
   jitter = média da diferença entre amostras consecutivas.
2. **Download**: 4 conexões paralelas lendo `/download?size=25000000` por 10 s; os primeiros
   1,5 s são aquecimento e não entram na conta.
3. **Upload**: 3 conexões paralelas fazendo POST em `/speedtest/upload.php` com blocos de 2 MB
   por 8 s (1 s de aquecimento).

O resultado sai no mesmo formato do `speedtest -f json`, para reaproveitar o que o app já faz com
o JSON da Ookla (`{"type":"result","ping":{...},"download":{...},"upload":{...},"server":{...}}`).

## Arquivos

| Arquivo | Papel |
|---|---|
| `SpeedtestClaro.java` | motor: latência, download, upload, progresso, cancelamento |
| `SpeedtestClaroResult.java` | resultado + `toJson()` no formato do CLI |
| `SpeedtestClaroTable.java` | 30 cidades → servidor Claro (id, host, porta, coordenadas) |
| `SpeedtestClaroActivity.java` | tela pronta (escolhe cidade ou usa a localização) |
| `SpeedtestClaroTableTest.java` | testes da tabela (sem rede) |

## Uso

A tela já é aberta pelo botão **“Speedtest CLI Android”** na aba *Testes*:

```java
startActivity(new Intent(this, SpeedtestClaroActivity.class));
```

Para medir sem UI (relatório, automação):

```java
SpeedtestClaroTable.Server server = SpeedtestClaroTable.byCity("Florianópolis");
// ou, com localização: SpeedtestClaroTable.nearest(lat, lon)

SpeedtestClaro.Config cfg = new SpeedtestClaro.Config();
cfg.isp = "Claro NET";

Thread t = SpeedtestClaro.runAsync(server, cfg, new SpeedtestClaro.Listener() {
    @Override public void onPhase(SpeedtestClaro.Phase phase) { /* atualize a UI */ }
    @Override public void onProgress(SpeedtestClaro.Phase phase, double mbps, long bytes) { }
    @Override public void onResult(SpeedtestClaroResult r) { String json = r.toJson(); }
    @Override public void onError(Exception e) { }
}, new SpeedtestClaro.Canceller());
```

`run(...)` é a versão síncrona (chame fora da thread de UI). `Canceller.cancel()` aborta.

## Cuidados

- **Consumo de dados**: um teste completo pode passar de 1 GB em links rápidos (é o mesmo
  comportamento do Speedtest). Em rede móvel, avise o técnico.
- **Servidores mudam**: IDs/hosts da Ookla podem mudar. A tabela foi conferida em 2026-11-15
  contra `https://www.speedtest.net/api/js/servers`. Se um teste falhar, use `nearest(lat, lon)`
  ou atualize `SpeedtestClaroTable` (basta id/host/porta/coordenadas).
- **Resultado não é homologação**: EAQ/Anatel continua sendo o medidor oficial para reclamação;
  este teste é para diagnóstico de campo.
- `android:usesCleartextTraffic="true"` já está no manifesto (os servidores são HTTP na porta 8080).
