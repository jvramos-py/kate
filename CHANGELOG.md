# Changelog

Todas as mudanças notáveis deste projeto serão documentadas neste arquivo.

O formato é baseado em [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/), e este projeto adere ao [Semantic Versioning](https://semver.org/lang/pt-BR/).

## [0.1.3] - 2026-12-02

### ✨ Adicionado
- **Síntese de voz TinyVoca & Dizione PT-BR (`audio/`):** Suporte ao motor TTS `TinyVocaEngine` com fonemizador `DizionePtBr` e dicionário léxico embarcado (`lexicon.tsv`, `open_table.json`).
- **Política de Conversação Desktop (`avatar/DesktopConversationPolicy.kt`):** Regras dedicadas para controle de turno e fluidez no modo desktop.

### 🔄 Alterado
- **Engine de Animação do Avatar (`avatar-js`):** Refatoração de `EmotionAnimator` e `SettingsView` para maior fluidez nas expressões e configurações.
- **Pipeline de Áudio e Runners (`LocalMicrophone`, `Speaker`, `DesktopRunner`):** Melhorias no fluxo de captura, reprodução e sincronização com o avatar via WebSocket.
- **Versionamento Unificado:** Todos os pacotes (`kate`, `:shared`, `:avatar-js`, `avatar-tauri` npm/Cargo/Tauri) alinhados na versão `0.1.3`.

## [1.0.0] - 2026-12-02

Primeira release oficial da **Kate (Kate Kitty)** — assistente de IA com personalidade própria, suporte a voz em tempo real, base de conhecimento gamer via RAG e operação híbrida como bot do Discord ou assistente desktop com avatar 3D interativo.

### ✨ Adicionado

#### 🖥️ Aplicativo Desktop & Avatar 3D (`avatar-tauri`, `avatar-js`, `shared`)
- **Shell Desktop Multiplataforma (Tauri v2):** Janela transparente, sem bordas (*borderless*) e sempre no topo (*always-on-top*), ancorada no canto da tela com suporte a arrastar e soltar pela área de trabalho (Linux X11/Wayland e Windows).
- **Renderização 3D VRM em Kotlin/JS:** Frontend escrito em Kotlin/JS utilizando `three` e `@pixiv/three-vrm`, compartilhando o contrato de comunicação e emoções com o backend através do módulo multiplataforma `shared`.
- **Sincronia Labial e Expressões Dinâmicas:**
  - Cálculo de volume RMS suavizado em tempo real durante a fala para movimentação labial (`mouth_open`).
  - Suporte a 11 estados emocionais acionados por tags do LLM (`neutral`, `happy`, `relaxed`, `sad`, `angry`, `surprised`, `wink_r`, `wink_l`, `sarcastic`, `thinking` e `shy`), além de piscar automático e postura *idle* procedural.
- **Menu de Contexto, System Tray e Janela de Configurações:**
  - Acesso rápido pelo clique direito no avatar ou ícone na bandeja do sistema (*Configurações...*, *Resetar Posição*, *Sair*).
  - Interface gráfica dedicada para configurar provedor de IA, chave de API, modelos, intensidade das expressões e importar modelos `.vrm` customizados diretamente para o diretório de dados do usuário (`$APPDATA`).
  - Recarregamento dinâmico (*hot-reload*) do avatar e das configurações em tempo real sem reiniciar o aplicativo.
- **Empacotamento Autônomo (Sidecar & CI/CD):**
  - Backend Kotlin/JVM empacotado como *sidecar* gerenciado automaticamente pelo ciclo de vida do Tauri.
  - Pipeline automatizada via GitHub Actions para geração de instaladores nativos em Linux (`.deb`, `.AppImage`) e Windows (`.msi`, `.exe`).

#### 🧠 Inteligência Artificial & Provedores Híbridos (`llm/`)
- **Suporte Híbrido Cloud + Local:** Integração nativa com o **Google AI Studio** (`gemini-3.5-flash-lite` por padrão) com *fallback* automático para o **Ollama** local (`kate` / `qwen3.5:4b`) em caso de erro HTTP, limite de cota ou falha de rede.
- **Otimização de Latência em Voz:** Teto configurável de resposta (`KATE_DESKTOP_MAX_RESPONSE_MS`, padrão `10000 ms`) com resposta *fallback* pré-sintetizada na inicialização (*"Tô pensando, me dá um segundo."*) para manter a fluidez da conversa.
- **Memória de Conversa:** Resumo contínuo de histórico por canal/sessão armazenado no PostgreSQL.

#### 🎙️ Pipeline de Áudio e Voz (`audio/`, `discord4j.voice`)
- **Modo Desktop (Host):** Captura de microfone local em 16 kHz mono (`javax.sound.sampled`), detecção de palavra de ativação (*Wake Word*), transcrição via `whisper.cpp` (`whisper-cli`) e síntese de voz local com **Piper TTS** + **FFmpeg** (`rubberband`).
- **Modo Discord:** Interação em canais de texto quando chamada pelo nome e entrada/saída em canais de voz via `/join` e `/leave`, incluindo *patch* local de `PacketTransformer` para tratamento de pacotes RTP/Opus.

#### 📚 RAG e Busca Web (`rag/`, `searxng/`)
- **Busca Vetorial com PostgreSQL + `pgvector`:** Armazenamento de *chunks* e embeddings gerados via Ollama (`embeddinggemma`) para consulta contextualizada durante as conversas.
- **Ingestão de Wikis de Jogos (`ingestRag`):** Suporte a 10 títulos (*Helldivers 2*, *Dark Souls I, II e III*, *Elden Ring*, *Sekiro*, *Bloodborne*, *Wuchang: Fallen Feathers*, *Yakuza 0* e *Baldur's Gate 3*), com isolamento específico para evitar mistura entre *Helldivers 1* e *Helldivers 2*.
- **Checkpoints Incrementais:** Ingestão retomável com `--resume` e controle de orçamento de tempo (`--minutes`) persistidos na tabela `rag_ingest_state`.
- **Busca Web Privada:** Integração opcional com **SearXNG** para complementar respostas em texto.

#### 🐳 Infraestrutura & Suporte Multi-GPU (`Docker`, `scripts/`)
- **Stack Containerizada:** Arquivos `docker-compose` modulares para subir PostgreSQL (`pgvector`), Ollama, SearXNG e o bot, com opção de reaproveitar serviços e modelos já instalados no host (`docker-compose.host.yml` e `docker-compose.models-local.yml`).
- **Aceleração de GPU:** Perfis dedicados para **NVIDIA** e **AMD** (modo **Vulkan** recomendado para arquiteturas RDNA1–4 sem necessidade de *override*, e modo **ROCm** com script de detecção automática `scripts/amd-gpu.sh`).