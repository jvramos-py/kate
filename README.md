# Kate Kitty

Bot de Discord com personalidade própria que conversa por texto e por voz, usa RAG sobre wikis de jogos, responde com Ollama e sintetiza a fala com Piper TTS.

## Funcionalidades

- Conversa em canais de texto quando é chamada pelo nome.
- Entra em canais de voz com `/join` e sai com `/leave`.
- Transcreve falas com `whisper.cpp` e responde em voz com Piper + FFmpeg.
- Mantém um histórico resumido por canal/conversa no PostgreSQL.
- Recupera contexto local com pgvector e, opcionalmente, complementa com SearXNG.
- Base de conhecimento de Dark Souls, Elden Ring e Helldivers 2.

## Requisitos

**Com Docker (recomendado):** apenas Docker + Docker Compose. A imagem já inclui JDK 21,
Ollama, Piper, FFmpeg e `whisper-cli`.

**Sem Docker:**

- JDK 21.
- PostgreSQL com a extensão `pgvector`.
- [Ollama](https://ollama.com/) com os modelos configurados.
- [Piper TTS](https://github.com/rhasspy/piper) (`piper-tts` no `PATH`).
- FFmpeg com o filtro `rubberband`.
- [whisper.cpp](https://github.com/ggerganov/whisper.cpp) (`whisper-cli`).
- Opcional: [SearXNG](https://docs.searxng.org/) para busca na web.

## Configuração

1. Instale as dependências do sistema e copie o arquivo de exemplo:

   ```bash
   cp .env.example .env
   ```

2. Preencha o `BOT_TOKEN` e ajuste os caminhos/serviços se necessário. As tarefas `run` e `ingestRag` carregam o `.env` automaticamente. Variáveis já exportadas no shell têm precedência sobre o arquivo (útil para `KATE_RUN_MODE=desktop ./gradlew run`). Se preferir exportar manualmente:

   ```bash
   set -a
   source .env
   set +a
   ```

3. Baixe os modelos que não ficam versionados no repositório:

   - Piper: coloque `pt_BR-dii-high.onnx` e `pt_BR-dii-high.onnx.json` em
     `src/main/resources/voices/`.
   - Whisper: coloque `ggml-base.bin` em `models/`.

4. Suba o PostgreSQL com pgvector:

   ```bash
   docker compose up -d postgres
   ```

   As credenciais padrão são `kate` / `kate` / banco `kate`. Para usar outros valores,
   ajuste `KATE_DB_URL`, `KATE_DB_USER` e `KATE_DB_PASSWORD`.

5. Crie o modelo principal no Ollama:

   ```bash
   ollama create kate -f kate.mf
   ollama pull embeddinggemma
   ollama pull qwen3.5:4b
   ```

6. Rode a aplicação:

   ```bash
   ./gradlew run
   ```

## Modo desktop (avatar 3D no Godot)

O modo desktop roda a Kate **no host**, sem Discord, e conversa com um frontend
3D via WebSocket. Ele reaproveita o mesmo pipeline de IA (Ollama, RAG, Whisper,
Piper e detecção da palavra de ativação).

```bash
KATE_RUN_MODE=desktop ./gradlew run
```

Ou, com as variáveis exportadas:

```bash
set -a && source .env && set +a
export KATE_RUN_MODE=desktop
./gradlew run
```

Variáveis específicas:

| Variável | Padrão | Uso |
| --- | --- | --- |
| `KATE_RUN_MODE` | `discord` | `discord` ou `desktop` |
| `KATE_DESKTOP_WS_HOST` | `localhost` | host do servidor WebSocket |
| `KATE_DESKTOP_WS_PORT` | `8765` | porta do servidor WebSocket |
| `KATE_DESKTOP_MAX_RESPONSE_MS` | `10000` | teto para começar a responder, medido após a transcrição |

O avatar deve conectar em `ws://localhost:8765`. A Kate envia JSON como:

```json
{"emotion": "happy", "mouth_open": 0.75}
```

- `mouth_open`: `0.0` a `1.0`, calculado pelo RMS do áudio durante a fala
  e suavizado para não tremer.

O modelo é instruído a iniciar a resposta em voz com **exatamente uma** tag.
A tag é removida antes do TTS e enviada separadamente ao avatar. Tags inválidas
ou ausentes caem para `neutral`. O mesmo tratamento vale para a voz do Discord,
para a tag nunca ser falada.

| Tag no LLM | `emotion` no JSON | BlendShapes no Godot |
| --- | --- | --- |
| `[NEUTRAL]` | `neutral` | todos os pesos em `0.0` |
| `[HAPPY]` | `happy` | `Joy: 1.0` |
| `[RELAXED]` | `relaxed` | `Fun: 0.8` |
| `[SAD]` | `sad` | `Sorrow: 1.0` |
| `[ANGRY]` | `angry` | `Angry: 1.0` |
| `[SURPRISED]` | `surprised` | `Surprised: 1.0` (fallback `Fun: 0.4` + `A: 0.3`) |
| `[WINK_R]` | `wink_r` | `Blink_R: 1.0` + `Joy: 0.5` |
| `[WINK_L]` | `wink_l` | `Blink_L: 1.0` + `Joy: 0.5` |
| `[SARCASTIC]` | `sarcastic` | `Angry: 0.4` + `Blink_L: 0.45` + `LookLeft: 0.6` |
| `[THINKING]` | `thinking` | `LookUp: 0.7` + `Sorrow: 0.2` + cabeça inclinada 5° |
| `[SHY]` | `shy` | `Sorrow: 0.35` + `Joy: 0.45` + `LookDown: 0.4` |

O VRM usado não tem BlendShapes de olhar (`LookLeft`/`LookUp`/`LookDown`);
esses casos são aproximados por uma rotação suave da cabeça no Godot.
Os nomes reais no modelo são prefixados (`Fcl_ALL_Joy`, `Fcl_MTH_A`,
`Fcl_EYE_Close_L`), e o frontend normaliza e resolve esses aliases.

### Postura do avatar

O VRM é importado em T-pose. O `main.gd` aplica uma pose idle no `Skeleton3D`
(braços soltos ao lado, cotovelos levemente flexionados e mãos relaxadas) e uma
respiração sutil na coluna. Os ângulos estão no Inspector, em **Postura**:
`Arm Euler Axis`, `Arm Down`, `Elbow Bend`, `Hand Relax`, `Expression Strength`
(padrão `0.65`), `Breathing Deg` e `Breathing Speed`. Neste VRM o eixo correto é `X` e **os dois lados usam sinal
negativo** (o eixo local dos dois braços aponta no mesmo sentido). Se trocar de
modelo, ajuste `Arm Euler Axis` e os sinais em `_apply_idle_pose()`.

### Teto de latência

O modo desktop tenta **começar a falar em até 10 s** após o fim da fala do
usuário (`KATE_DESKTOP_MAX_RESPONSE_MS`). Para isso:

- a resposta de voz é curta (`num_predict=120`, `num_ctx=4096`);
- a busca web é desativada em respostas faladas;
- se sobrarem menos de ~6 s, o RAG é pulado;
- o histórico é salvo em background, depois de iniciar a fala;
- se o LLM não responder a tempo, a Kate usa uma resposta fallback já
  sintetizada na inicialização: "Tô pensando, me dá um segundo." (emoção
  `thinking`).

O teto vale para o **início do áudio**. A duração da fala depende do tamanho da
resposta. Os logs mostram o tempo de cada etapa (`contexto+RAG`, `LLM`, `TTS`,
`total até falar`).

Fluxo do modo desktop:

1. microfone local (`javax.sound.sampled`, 16 kHz mono) detecta uma frase;
2. Whisper transcreve e `WakeWordMatcher` verifica se a Kate foi chamada;
3. Ollama + RAG geram a resposta, com tag de emoção;
4. Piper gera o WAV e a `SourceDataLine` reproduz localmente;
5. o RMS de cada bloco vira `mouth_open` e é enviado ao WebSocket.

> O modo desktop precisa de microfone e placa de som no host. Ele não roda
> dentro do container `kate` do Docker Compose, que não tem esses dispositivos.
> Envie `ping` pela conexão WebSocket para receber o estado atual
> (`mouth_open = 0.0`).

### Frontend Tauri (substitui o Godot)

O avatar 3D pode rodar num shell Tauri em vez do Godot. O backend JVM continua
exatamente o mesmo — a única interface é o WebSocket em `ws://localhost:8765`.
O frontend é Kotlin/JS (módulo `avatar-js`) com `three` + `@pixiv/three-vrm`, e
o contrato/emoções ficam no módulo compartilhado `shared` (`commonMain`).

Pré-requisitos: JDK 21, Rust/Cargo e Node (para o CLI do Tauri). No Arch/CachyOS:

```bash
sudo pacman -Syu
sudo pacman -S --needed webkit2gtk-4.1 base-devel curl wget file openssl \
  appmenu-gtk-module libappindicator-gtk3 librsvg xdotool
curl --proto '=https' --tlsv1.2 https://sh.rustup.rs -sSf | sh
source "$HOME/.cargo/env"   # ou abra um novo terminal
```

Verifique com `cargo --version` e `pkg-config --modversion webkit2gtk-4.1`.

```bash
# terminal 1 — backend (mesmo de sempre)
KATE_RUN_MODE=desktop ./gradlew run

# terminal 2 — app Tauri
cd avatar-tauri
npm install
npm run dev
```

O `beforeDevCommand` do Tauri já sobe o dev server do Kotlin/JS em
`http://localhost:8081` (a porta 8080 é usada pelo SearXNG); o
`beforeBuildCommand` compila o `avatar-js` em
`avatar-js/build/dist/js/productionExecutable` e prepara o sidecar JVM
(`kate-backend`) via task Gradle `prepareTauriSidecar`.

Janela: transparente, sem borda, sempre no topo e ancorada no canto inferior
direito, como no `main.gd`. Arraste pela janela para movê-la.

#### Menu de Contexto, Bandeja e Configurações

- **Menu de contexto e bandeja do sistema:** clique com o botão direito sobre o
  avatar ou use o ícone na bandeja do sistema (*System Tray*) para abrir
  **Configurações...**, **Resetar Posição** ou **Sair** (que também encerra o
  processo JVM do sidecar).
- **Janela de Configurações:** permite escolher o provedor LLM (Google AI Studio
  ou Ollama), informar `GOOGLE_API_KEY`, definir o modelo (`GOOGLE_MODEL` /
  `OLLAMA_MODEL`), ajustar a força das expressões faciais e importar um arquivo
  `.vrm` customizado. As preferências e o `.vrm` importado são salvos no
  diretório de dados da aplicação (`$APPDATA/kate/` no Windows ou
  `~/.local/share/kate/` no Linux) e aplicados em tempo real sem reiniciar o app.

> O repositório inclui um modelo `.vrm` *sample* livre por padrão em
> `avatar-tauri/src-tauri/resources/default.vrm` (demais arquivos `*.vrm` ficam
> ignorados no `.gitignore`). Você pode carregar o seu próprio avatar `.vrm` a
> qualquer momento pela janela de **Configurações**.

#### Empacotamento e Releases

- **Build local (frontend Kotlin/JS + sidecar JVM + instalador Tauri):**

  ```bash
  cd avatar-tauri
  npm run build
  ```

- **Build multiplataforma via GitHub Actions:** o workflow
  `.github/workflows/release-desktop.yml` é disparado automaticamente em *push*
  de tags `v*` (ou manualmente via `workflow_dispatch`), compilando para Linux
  (`.deb`, `.AppImage`) e Windows (`.msi`, `.exe`) e publicando os instaladores
  como *draft release* no GitHub.

> A compilação do shell Tauri requer toolchain Rust. O Docker Compose do bot não
> usa esse módulo. Se o WebKitGTK não habilitar WebGL/transparência no Linux,
> use fundo opaco (`transparent: false` no `tauri.conf.json`) — a animação
> continua igual.

## Provedores de LLM

Por padrão a Kate usa a API do Google AI Studio (Gemini). Se a chamada falhar
(HTTP, quota, timeout de rede), ela cai automaticamente para o Ollama local.
Embeddings do RAG e resumo de histórico continuam no Ollama.

```bash
export GOOGLE_API_KEY=sua-chave-do-ai-studio
export GOOGLE_MODEL=gemini-3.5-flash-lite
./gradlew run

# para usar somente o Ollama, sem fallback
KATE_LLM_PROVIDER=ollama ./gradlew run
```

| Variável | Padrão | Uso |
| --- | --- | --- |
| `KATE_LLM_PROVIDER` | `google` | `google` (com fallback) ou `ollama` |
| `GOOGLE_API_KEY` | — | também aceita `GEMINI_API_KEY` ou `GOOGLE_AI_STUDIO_API_KEY` |
| `GOOGLE_MODEL` | `gemini-3.5-flash-lite` | modelo do `generateContent` |
| `KATE_VERBOSE` | `false` | `true` para logs detalhados |

O prompt do sistema (persona, regras de RAG e tags de emoção) é compartilhado
pelos dois provedores, então a resposta é equivalente.

### Logs

Por padrão a Kate imprime a inicialização, erros/avisos e, a cada interação no
modo desktop, as três etapas principais:

```text
🎤 [DESKTOP] Ouvi: ...
🗣️ [DESKTOP] [happy] ...
🔊 [DESKTOP] Resposta final: ... (1234ms)
```

Para ver o pipeline completo (RAG, LLM, TTS, latências, logs do Ktor/Exposed e
stderr do Piper/FFmpeg), use:

```bash
./gradlew run --args="verbose"
# ou
KATE_VERBOSE=true ./gradlew run
```

Isso também habilita os logs informativos do Ktor/Exposed e o stderr do
Piper/FFmpeg.

## Docker

O `Dockerfile` empacota o bot com Piper, FFmpeg e `whisper-cli`. Os modelos grandes
(`models/` e `src/main/resources/voices/`) são montados do host.

1. Copie o `.env` e preencha o token:

   ```bash
   cp .env.example .env
   # edite BOT_TOKEN
   ```

### Opção A — stack completa (tudo em container)

Sobe Postgres, Ollama, SearXNG e o bot:

```bash
docker compose up -d --build
docker compose logs -f kate
```

O serviço `ollama-models` baixa `qwen3.5:4b`, cria o modelo `kate` a partir do
`kate.mf` e baixa o modelo de embeddings. A primeira execução pode demorar
bastante por causa do download dos modelos (~10 GB).

Se você já tem os modelos em um Ollama local (`~/.ollama/models`), importe-os para
o volume da stack e pule o download:

```bash
docker compose -f docker-compose.yml -f docker-compose.gpu-amd.yml \
               -f docker-compose.models-local.yml up -d --build
```

O serviço `ollama-import` copia o store local (montado somente para leitura) para o
volume `kate_ollama_data` e não faz nada se o volume já estiver populado. Aponte
`OLLAMA_MODELS_DIR` no `.env` para usar outro diretório (o padrão é
`~/.ollama/models`).

GPU (apenas na opção A):

```bash
# AMD — Vulkan (recomendado; sem configuração por arquitetura)
docker compose -f docker-compose.yml -f docker-compose.gpu-amd.yml up -d

# AMD — ROCm (opcional; veja a comparação abaixo)
./scripts/amd-gpu.sh --write
docker compose -f docker-compose.yml -f docker-compose.gpu-amd-rocm.yml up -d

# NVIDIA — requer driver NVIDIA + NVIDIA Container Toolkit
docker compose -f docker-compose.yml -f docker-compose.gpu-nvidia.yml up -d
```

### AMD: Vulkan ou ROCm?

O caminho padrão usa **Vulkan** (`OLLAMA_VULKAN=1` + `/dev/dri`). Ele descobre a GPU
pelo driver Mesa e **não precisa de `HSA_OVERRIDE_GFX_VERSION`**, então RDNA1, RDNA2,
RDNA3 e RDNA4 usam exatamente a mesma configuração.

| | Vulkan | ROCm |
|---|---|---|
| Configuração | nenhuma | `HSA_OVERRIDE_GFX_VERSION` depende da arquitetura |
| Compatibilidade | RDNA1–4, Vega, Polaris e iGPU | lista oficial do ROCm |
| Desempenho | bom | geralmente melhor em placas suportadas |
| Maturidade | backend mais novo no Ollama | backend mais maduro em cargas longas |

**Use ROCm quando:**

- sua placa está na lista oficial do ROCm (ex.: RX 6800/6900 = `gfx1030`,
  RX 7900 = `gfx1100`, MI200 = `gfx90a`) — aí não há override e o desempenho
  tende a ser maior;
- você roda modelos grandes e contextos longos e quer o melhor *prompt processing*;
- o bot fica ligado 24/7 e você prefere o backend mais maduro.

**Prefira Vulkan quando:**

- sua placa é `gfx1031`/`gfx1032`/`gfx1034` (RX 6600/6650/6700), RDNA1 ou RDNA4 recente;
- você usa iGPU;
- quer zero configuração ou teve erros/instabilidade com o override do ROCm.

Rode `./scripts/amd-gpu.sh` para ver o `gfx` da sua placa e a recomendação:

```text
GPU: AMD Radeon RX 6650 XT (RADV NAVI23)
gfx: gfx1032 (RDNA2)

ROCm: HSA_OVERRIDE_GFX_VERSION=10.3.0

Vulkan (recomendado, sem configuração):
  docker compose -f docker-compose.yml -f docker-compose.gpu-amd.yml up -d
```

Com `--write`, o valor é gravado no `.env` (ou removido, se a GPU for nativa).

> No **modo host** (opção B) quem escolhe o backend é o Ollama do host. O pacote
> oficial para Linux traz apenas ROCm, então o Vulkan não está disponível lá.

> Se você já tinha o compose antigo em `lavalink/`, remova os containers antes
> (`docker rm -f postgres kate-lavalink`) e, para reaproveitar os dados do RAG,
> defina `POSTGRES_VOLUME=compose-amd_postgres_data` no `.env`.

### Opção B — reaproveitar serviços do host

Se o Ollama, o Postgres e o SearXNG já rodam na máquina (fora do Docker), suba só o
bot e o bootstrap de modelos:

```bash
docker compose -f docker-compose.yml -f docker-compose.host.yml up -d --build
```

O `docker-compose.host.yml` aponta `OLLAMA_URL`, `KATE_DB_URL` e `SEARXNG_URL` para
`host.docker.internal` e desativa as cópias em container. Requer que os serviços
escutem em `0.0.0.0` (não apenas `127.0.0.1`).

O SearXNG é opcional nos dois modos: sem ele o bot continua funcionando, apenas sem
busca na web.

### Solução de problemas

**`Bind for 0.0.0.0:5432 failed: port is already allocated`**
Já existe um Postgres usando a porta `5432` (por exemplo, o container `postgres` da
stack antiga). Use a opção B ou remova o container antigo antes de subir a stack
completa:

```bash
docker rm -f postgres
# e, para reaproveitar os dados: POSTGRES_VOLUME=compose-amd_postgres_data no .env
```

**`ollama-models` falha com `dial tcp ...:11434: i/o timeout`**
O Ollama do host não está rodando (na opção B), não escuta em `0.0.0.0` ou o firewall
está bloqueando o tráfego vindo do Docker. Verifique:

```bash
curl -s http://localhost:11434/api/tags
sudo systemctl enable --now ollama
# se o firewall (ufw) estiver ativo, libere as portas para as redes do Docker:
sudo ufw allow from 172.16.0.0/12 to any port 11434 proto tcp
sudo ufw allow from 172.16.0.0/12 to any port 8080 proto tcp
```

**`kate` fica reiniciando**
Veja os logs (`docker compose logs kate`). As causas mais comuns são `BOT_TOKEN`
inválido, Postgres inacessível ou modelos ausentes no Ollama.

**`401: Unauthorized` mesmo com o token correto no `.env`**
Se `BOT_TOKEN` estiver **exportado no seu shell**, ele tem precedência sobre o `.env`
na interpolação do Compose. Confirme e rode sem ele:

```bash
printenv BOT_TOKEN >/dev/null && echo "exportado no shell"
unset BOT_TOKEN
```

**A GPU não está sendo usada**
Confirme qual backend o Ollama escolheu:

```bash
docker compose logs ollama | grep "inference compute"
docker compose exec ollama ollama ps
```

O esperado é `library=Vulkan` (AMD) ou `library=ROCm`, e `100% GPU` na saída do
`ollama ps`. Se aparecer apenas CPU, revise `devices` e os grupos do usuário no host
(`video`, `render`).

## Ingestão da base de conhecimento

A ingestão roda do host (a porta `5432` do Postgres é publicada justamente para isso).
O comando abaixo baixa páginas da Fandom, gera chunks e embeddings e grava tudo no PostgreSQL:

```bash
./gradlew ingestRag --args="--all"
```

Opções disponíveis:

- sem `--limit`: ingere **todas** as páginas, sem teto de quantidade nem de tempo;
- `--limit=N`: limita a N páginas por jogo (útil para testar uma wiki);
- `--resume`: salva e retoma o índice da última página processada;
- `--minutes=N`: encerra a execução após N minutos (padrão **30** quando `--resume` é usado; `0` = sem limite);
- `--force`: reingere tudo e zera o checkpoint do jogo.

```bash
./gradlew ingestRag --args="helldivers2 eldenring --limit=200 --force"
```

Jogos disponíveis (chave → wiki Fandom):

| Chave | Jogo | Wiki |
| --- | --- | --- |
| `helldivers2` | Helldivers 2 | `helldivers` |
| `darksouls1` | Dark Souls | `darksouls` |
| `darksouls2` | Dark Souls II | `darksouls` |
| `darksouls3` | Dark Souls III | `darksouls` |
| `eldenring` | Elden Ring | `eldenring` |
| `sekiro` | Sekiro: Shadows Die Twice | `sekiro-shadows-die-twice` |
| `bloodborne` | Bloodborne | `bloodborne` |
| `wuchang` | Wuchang: Fallen Feathers | `wuchang-fallen-feathers` |
| `yakuza0` | Yakuza 0 | `yakuza` |
| `baldursgate3` | Baldur's Gate 3 | `baldursgate` |

Cada chave pode ser ingerida isoladamente. As wikis de Yakuza e Baldur's Gate
cobrem vários jogos, então a ingestão usa apenas as categorias específicas de
Yakuza 0 e Baldur's Gate 3. Nas wikis dedicadas (Sekiro, Bloodborne e Wuchang),
todas as páginas de conteúdo são usadas.

```bash
./gradlew ingestRag --args="darksouls1 bloodborne baldursgate3 --limit=300"
```

### Ingestão em partes (checkpoint)

Para dividir uma ingestão longa em várias noites, use `--resume`. O índice da
última página processada fica na tabela `rag_ingest_state` (uma linha por jogo),
junto com uma assinatura da lista de títulos — se a wiki mudar, o checkpoint é
descartado e a ingestão recomeça.

```bash
# ~30 min por execução, retomando de onde parou
./gradlew ingestRag --args="--all --resume"

# outro orçamento de tempo
./gradlew ingestRag --args="--all --resume --minutes=45"

# um jogo específico
./gradlew ingestRag --args="darksouls3 --resume --minutes=30"
```

Ao estourar o tempo, a execução imprime o progresso e salva o índice:

```text
Checkpoint: darksouls3 1830/3260 (56%) — índice salvo
```

Para acompanhar os checkpoints:

```bash
docker compose exec -T postgres psql -U kate -d kate -c \
  "SELECT game, last_index, total, round(100.0*last_index/total,1) AS pct FROM rag_ingest_state;"
```

`--minutes` sem `--resume` é ignorado, porque sem checkpoint não haveria como
retomar. `--force` apaga o checkpoint do jogo e recomeça do zero.

### Separação Helldivers 1 x Helldivers 2

A wiki `helldivers.fandom.com` cobre os dois jogos. A ingestão usa apenas as
categorias específicas de HD2 (`... (Helldivers 2)`) e descarta páginas com o
prefixo `Helldivers 1:`. Ao ingerir `helldivers2`, os registros antigos de HD1
que estavam gravados com a chave `helldivers2` também são removidos
automaticamente. As buscas vetorial e por palavra-chave ainda aplicam um filtro
defensivo para nunca retornar títulos `Helldivers 1:`.

Para limpar e repopular a base de HD2 após essa correção:

```bash
./gradlew ingestRag --args="helldivers2 --force"
```

## Qualidade e build

```bash
./gradlew build
./gradlew ktlintCheck
```

O projeto usa `ktlint` no build para manter o estilo do código.

## Estrutura

```text
src/main/kotlin/dev/notnull/
  Main.kt               Entrada Discord/desktop
  config/               Configuração por variáveis de ambiente
  audio/                Microfone, TTS, Whisper, PCM e voz do Discord
  avatar/               Servidor WebSocket e orquestração do modo desktop
  llm/                  Cliente Ollama, modelos e formatação da resposta
  rag/                  Ingestão, busca vetorial, Fandom/SearXNG e histórico
src/main/java/            Patch local do PacketTransformer do Discord4J
src/main/resources/       Logback e modelos de voz (não versionados)
lavalink/sounds/          Pasta de áudio (TTS gerado e som de introdução)
models/                   Modelos do whisper.cpp (não versionados)
searxng/                  settings.yml usado pelo container do SearXNG
scripts/                  Utilitários (detecção de GPU AMD)
Dockerfile                Imagem do bot (JRE 21 + Piper + FFmpeg + whisper-cli)
docker-compose*.yml       Stack completa (Postgres, Ollama, SearXNG, bot)
```

## Observações

- O `AudioReceiver` do Discord4J é marcado como deprecated porque o Discord não
  oferece suporte oficial à recepção de áudio por bots. A dependência é mantida
  de forma intencional e isolada em `VoiceAudioReceiver`.
- O `PacketTransformer` local corrige o tratamento de padding RTP/DAVE antes de
  entregar o áudio ao decodificador Opus.
- Nunca faça commit do `.env` nem de modelos grandes; ambos já estão no
  `.gitignore`.

## Créditos e Licenças

- **TTS (`tiny-voca-ptbr`):** tiny-voca-ptbr, por SemFence (Gustavo Toledo), CC BY 4.0.
- **Fonemizador (`dizione-ptbr`):** adaptado de [SemFence/dizione-ptbr](https://github.com/SemFence/dizione-ptbr) (Apache-2.0) com léxico derivado do MFA Brazilian Portuguese dictionary (CC BY 4.0).
