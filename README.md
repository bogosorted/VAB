# VAB — Virtual Assistant Buddy

**VAB (Virtual Assistant Buddy)** é um aplicativo Android 100% nativo (**Kotlin + Jetpack Compose + C++/JNI**) de **captura e triagem executiva de pendências mentais com fricção zero**, com **captura, triagem e IA no dispositivo**. A agenda do Google Classroom usa internet para sincronizar as atividades.

Cada dispositivo gera, a partir de uma **seed imutável (`ANDROID_ID`)**, um **Buddy Tamagotchi em Pixel Art Procedural (`16x16`) completamente único** que vive sobre qualquer tela como o próprio botão flutuante do sistema. Com **1 toque**, o usuário narra (ou digita) suas tarefas e ideias sem abrir aplicativos pesados; uma fila em segundo plano utiliza **`whisper.cpp`** para transcrição de voz e **`Qwen2.5-0.5B-Instruct` via `llama.cpp` com Constrained Decoding (Gramática GBNF dinâmica)** para sintetizar anotações, decidir prioridades (`P1`/`P2`/`P3`), inferir prazos (`📅 YYYY-MM-DD`) e organizar tickets diretamente em um **documento Markdown vivo dividido por seções (`vab_board.md`)**.

---

## Sumário

1. [Problema & Proposta de Valor](#1-problema--proposta-de-valor)
2. [Arquitetura Geral & Fluxo de Dados](#2-arquitetura-geral--fluxo-de-dados)
3. [Pilares Técnicos](#3-pilares-técnicos)
   - [3.1. Buddy Tamagotchi Procedural (`16x16`) & Seed Imutável](#31-buddy-tamagotchi-procedural-16x16--seed-imutável)
   - [3.2. Captura Global de Fricção Zero (`FloatingBubbleService`)](#32-captura-global-de-fricção-zero-floatingbubbleservice)
   - [3.3. Motor On-Device AI (`whisper.cpp` + `llama.cpp` via JNI)](#33-motor-on-device-ai-whispercpp--llamacpp-via-jni)
   - [3.4. Constrained Decoding com Gramática GBNF Dinâmica](#34-constrained-decoding-com-gramática-gbnf-dinâmica)
   - [3.5. Quadro Markdown Vivo (`vab_board.md`) & Visão Dupla Sincronizada](#35-quadro-markdown-vivo-vab_boardmd--visão-dupla-sincronizada)
   - [3.6. Fila Resiliente com Snapshots de Desfazer (Undo) & Lazy RAM](#36-fila-resiliente-com-snapshots-de-desfazer-undo--lazy-ram)
4. [Estrutura do Repositório](#4-estrutura-do-repositório)
5. [Metodologia STDD (Specification & Test-Driven Development)](#5-metodologia-stdd-specification--test-driven-development)
6. [Como Compilar, Testar e Instalar](#6-como-compilar-testar-e-instalar)
7. [Google Classroom](#google-classroom)
8. [Memória de tarefas e benchmark](#memória-de-tarefas-e-benchmark)

---

## 1. Problema & Proposta de Valor

Quando várias tarefas, prazos de disciplinas ou pendências surgem ao longo do dia, aplicativos tradicionais de anotação exigem abrir o app, esperar carregar, escolher uma pasta, criar uma página e formatar o texto — fazendo com que a pessoa desista de anotar.

O **VAB** resolve isso separando **captura** de **organização**:
- **Captura em `< 50ms` na palma da mão:** O seu Buddy flutuante está sempre acessível sobre qualquer aplicativo. Um toque inicia a gravação em `.wav` 16kHz mono (sem cortar pausas de pensamento); outro toque envia o áudio direto para a fila.
- **Triagem Executiva, não mera transcrição:** A IA local não apenas transcreve o que foi dito — ela interpreta o contexto, sintetiza títulos acionáveis, extrai observações importantes, decide a prioridade (`P1`, `P2`, `P3`), calcula datas relativas (*"sexta-feira"*, *"amanhã"*) e decide em qual seção do Markdown o ticket deve entrar (ou qual ticket aberto deve ser atualizado/concluído).
- **Zero interface de chat:** O resultado final não é uma conversa prolixa com um chatbot, e sim um **documento Markdown estruturado por seções** que você pode visualizar como **Cards interativos** ou editar livremente como **código `.md` cru** (inclusive sincronizado com uma pasta externa do **Obsidian**).

---

## 2. Arquitetura Geral & Fluxo de Dados

```mermaid
flowchart TD
    S["ANDROID_ID Imutavel"] -->|"FNV-1a 64-bit + SplitMix64"| B["Gerador Procedural Tamagotchi 16x16"]
    B --> A["Buddy Flutuante Global - ForegroundService"]
    A -->|"1 toque: grava WAV PCM 16kHz + reage a voz"| C["Fila Local SQLite / Room"]
    A -->|"Toque longo: mini-card de texto rapido"| C
    C --> D["QueueOrchestrator"]
    D -->|"Lote de audios pendentes"| E["JNI whisper.cpp - Transcricao PT-BR"]
    D -->|"Item de texto"| F["PromptBuilder + Indice de Tickets Abertos"]
    E -->|"Libera Whisper da RAM"| F
    G["Configuracoes: Secoes + Regras + Contexto"] -->|"Gera enums estritos"| H["GbnfGrammarBuilder"]
    F --> I["JNI llama.cpp - Qwen2.5-0.5B + GBNF Sampler"]
    H --> I
    I -->|"JSON estrito: create / update / complete"| J["BoardPatchEngine + Snapshot Undo"]
    J -->|"Editor MD fechado"| K["vab_board.md - Interno + SAF / Obsidian"]
    J -->|"Editor MD aberto"| L["WAITING_EDITOR: aguarda salvar MD sem conflito"]
    K -->|"Tickets P1 vencendo atualizam humor"| A
    K --> M["UI Dual-View: Secoes & Cards <-> Editor MD Cru"]
```

---

## 3. Pilares Técnicos

### 3.1. Buddy Tamagotchi Procedural (`16x16`) & Seed Imutável
Implementado em `com.aragao.vab.core.buddy.BuddyGenerator`:
- **DNA Exclusivo por Dispositivo:** Derivado do `Settings.Secure.ANDROID_ID` via hash FNV-1a de 64 bits alimentando um gerador pseudoaleatório determinístico `SplitMix64`. Cada celular gera um código de DNA imutável (ex: `VAB-9F2A-C41E`).
- **Sprite Simétrico `16x16` com Contorno Automático:** Gera metade da matriz (`8x16`), espelha horizontalmente, garante conectividade da massa central via *flood-fill*, aplica variações procedurais de cabeça (`EARS`, `ANTENNA`, `HORNS`, `TUFT`, `ROUND`), estilo de olhos (`CLASSIC`, `BIG_KAWAII`, `VISOR`, `WIDE`), paleta HSL harmônica e contorno escuro automático de `1px` para leitura nítida sobre qualquer fundo.
- **Estados Visuais & Humor Conectado às Pendências:**
  - `IDLE_CHILL`: Respiração suave de `1px` e piscadas periódicas quando os prazos estão em dia.
  - `IDLE_STRESSED_P1`: Olhinhos tensos e gotinha de suor pixelada animada sempre que houver algum ticket `[P1]` aberto vencendo hoje ou atrasado no Markdown.
  - `LISTENING`: Boca abre e fecha em tempo real proporcionalmente à amplitude RMS da voz capturada pelo microfone.
  - `THINKING`: Olhos voltados para cima com balão `...` animado e badge numérico enquanto a fila processa no `whisper.cpp` ou `llama.cpp`.
  - `CELEBRATING`: Pulinho de comemoração com olhos `^ ^` assim que novos tickets são aplicados no Markdown.

### 3.2. Captura Global de Fricção Zero (`FloatingBubbleService`)
Implementado em `com.aragao.vab.overlay`:
- Roda em um `ForegroundService` com `SYSTEM_ALERT_WINDOW` e renderização *pixel-perfect* (`isFilterBitmap = false`).
- **Gravação Direta em WAV 16kHz (`WavAudioRecorder`):** Captura áudio via `AudioRecord` diretamente em **PCM 16kHz, 16-bit, Mono**, gravando o cabeçalho RIFF/WAV de 44 bytes sem necessidade de transcodificação posterior e sem o corte precoce de pausas do `SpeechRecognizer` do Android.

### 3.3. Motor On-Device AI (`whisper.cpp` + `llama.cpp` via JNI)
Dividido em dois módulos nativos C++17 independentes compilados via Android NDK (`arm64-v8a`):
- **`:ai-whisper` (`libvab_whisper.so`):** Binding JNI direto sobre `whisper.cpp` (`whisper_init_from_file_with_params`, `whisper_full`), com filtro de silêncio por RMS para evitar alucinações em áudios vazios.
- **`:ai-llama` (`libvab_llama.so`):** Binding JNI direto sobre `llama.cpp` (`llama_model_load_from_file`, `llama_chat_apply_template`, `llama_sampler_init_grammar` e `llama_process`), aplicando formatação ChatML e amostragem restrita por gramática.

### 3.4. Constrained Decoding com Gramática GBNF Dinâmica
Implementado em `com.aragao.vab.core.ai.GbnfGrammarBuilder`:
- Modelos pequenos costumam ser prolixos ou errar chaves JSON em prompts livres. Com **Constrained Decoding (GBNF)** direto no sampler do `llama.cpp`, qualquer token que viole a gramática recebe probabilidade zero durante a decodificação.
- Sempre que o usuário altera suas **Seções** nas Configurações (ou quando a lista de tickets abertos muda), o VAB recompila a gramática GBNF em tempo real:
  - O campo `"section"` só aceita os nomes exatos das seções configuradas pelo usuário.
  - O campo `"priority"` só aceita `"P1"`, `"P2"` ou `"P3"`.
  - O campo `"deadline"` só aceita `"null"` ou datas ISO `"YYYY-MM-DD"`.
  - As operações `"update"` e `"complete"` só ficam habilitadas na gramática quando existem tickets abertos, e o campo `"target_id"` fica restrito exclusivamente aos IDs reais existentes (eliminando 100% de IDs inventados).

Exemplo de payload JSON garantido pela gramática:
```json
{
  "operations": [
    {
      "op": "create",
      "section": "Faculdade",
      "priority": "P1",
      "title": "Entregar relatório do experimento 3 de Física",
      "deadline": "2026-11-20",
      "notes": "Focar nos gráficos do experimento 3; vale 2 pontos na média."
    },
    {
      "op": "complete",
      "target_id": "t_04"
    }
  ]
}
```

### 3.5. Quadro Markdown Vivo (`vab_board.md`) & Visão Dupla Sincronizada
Implementado em `com.aragao.vab.core.markdown`:
- O arquivo `vab_board.md` armazena as notas e os tickets do quadro em sintaxe Markdown e compatível com editores como o **Obsidian**:

```markdown
## Urgente

- [ ] **[P1]** Entregar relatório do experimento 3 de Física 📅 2026-11-20 <!-- id:t_09 -->
  > Focar nos gráficos do experimento 3; vale 2 pontos na média.

## Faculdade

- [ ] **[P2]** Estudar para prova de Cálculo 📅 2026-11-23 <!-- id:t_02 -->
  > Prova adiada pelo professor para segunda-feira.
- [x] **[P3]** Enviar lista 3 de Estrutura de Dados <!-- id:t_04 -->
```

- **Ordenação Automática:** Dentro de cada seção, tickets abertos ficam no topo ordenados por **Prioridade (`P1` → `P2` → `P3`) + Prazo mais próximo**, enquanto tickets concluídos (`[x]`) descem automaticamente para o final da seção.
- **Visão Dupla Sincronizada (`BoardScreen`):**
  1. **Modo Cards & Seções:** Interface visual rápida para marcar checkboxes com 1 toque, visualizar chips coloridos de prioridade/prazo e recolher seções.
  2. **Modo Editor `.md` Cru:** Editor monoespaçado sobre o mesmo arquivo `vab_board.md`. Enquanto o editor cru está aberto, a fila entra automaticamente em estado `WAITING_EDITOR` para nunca sobrescrever uma edição manual em andamento.
- **Sincronização Externa (SAF):** Permite vincular qualquer pasta do celular (ex: cofre do **Obsidian** ou pasta `Documentos`) via *Android Storage Access Framework* para espelhar o `vab_board.md`.

### 3.6. Fila Resiliente com Snapshots de Desfazer (Undo) & Lazy RAM
Implementado em `com.aragao.vab.data.queue` e `com.aragao.vab.core.ai.ModelManager`:
- **Snapshots para Undo de 1 Toque:** Antes de cada decisão da IA ser aplicada ao `vab_board.md`, o estado anterior do Markdown é salvo na linha do item no banco Room. Na aba **Fila & Undo**, um toque em **Desfazer (Undo)** restaura instantaneamente o documento.
- **Gestão Lazy de RAM:**
  - Com a fila vazia, o serviço do Buddy flutuante consome **< 30 MB de RAM** (os modelos pesados não ficam alocados à toa).
  - Quando entram itens na fila: o `ModelManager` carrega o Whisper, transcreve todos os áudios em lote, **descarrega o Whisper da RAM**, carrega o Qwen para processar as decisões JSON e libera o Qwen automaticamente após **2 minutos de ociosidade** (ou imediatamente pelo botão *Liberar RAM*).

---

## 4. Estrutura do Repositório

```text
VAB/
├── ai-whisper/                       # Módulo Android Library JNI C++ para whisper.cpp
│   └── src/main/
│       ├── cpp/                      # CMakeLists.txt + whisper-jni.cpp
│       └── java/com/aragao/vab/whisper/WhisperEngine.kt
├── ai-llama/                         # Módulo Android Library JNI C++ para llama.cpp + GBNF
│   └── src/main/
│       ├── cpp/                      # CMakeLists.txt + llama-jni.cpp
│       └── java/com/aragao/vab/llama/LlamaEngine.kt
├── app/                              # Aplicação principal Android (Jetpack Compose)
│   └── src/
│       ├── main/java/com/aragao/vab/
│       │   ├── core/buddy/           # SplitMix64, BuddyGenerator 16x16, estados e humor
│       │   ├── core/markdown/        # MarkdownParser, BoardPatchEngine, BoardRepository + SAF
│       │   ├── core/ai/              # GbnfGrammarBuilder, PromptBuilder, ModelManager (Lazy RAM)
│       │   ├── data/queue/           # Room DB (QueueDatabase) + QueueOrchestrator (Undo/Retry)
│       │   ├── data/settings/        # DataStore (SettingsRepository)
│       │   ├── overlay/              # FloatingBubbleService + WavAudioRecorder (PCM 16kHz)
│       │   └── ui/                   # Telas Compose: BoardScreen, QueueScreen, SettingsScreen
│       └── test/java/com/aragao/vab/ # Testes unitários JVM (VabCoreTest)
└── scripts/
    ├── setup_android_env.sh          # Provisionamento automatizado de JDK 17, Android SDK/NDK e Gradle
    └── download_models.sh            # Download oficial + verificação SHA-256 dos modelos Qwen e Whisper
```

---

## 5. Metodologia STDD (Specification & Test-Driven Development)

O desenvolvimento do **VAB** segue **STDD (Specification & Test-Driven Development)**: toda regra de negócio, formato de serialização Markdown, compilação de gramática GBNF e geração procedural do Buddy nasce como uma **especificação formal (`SPEC-01` a `SPEC-05`)** verificada continuamente por testes automatizados antes de qualquer alteração no código de produção.

| ID da Spec | Domínio | Contrato Verificado em `VabCoreTest.kt` |
| :--- | :--- | :--- |
| **`SPEC-01`** | **Markdown Vivo (`MarkdownParser`)** | *Lossless round-trip* entre `vab_board.md` e `MarkdownBoard`, preservando seções `##`, prioridades `**[P1..P3]**`, datas `📅 YYYY-MM-DD`, notas `>`, comentários `<!-- id -->` e linhas livres do usuário. |
| **`SPEC-02`** | **Motor de Decisões (`BoardPatchEngine`)** | Operações `create`, `update` e `complete`, bloqueio total quando `status = "INVALIDO"`, sanitização de datas inválidas, fallback de seções e ordenação (`P1` → `P2` → `P3` → Prazo). |
| **`SPEC-03`** | **Constrained Decoding (`GbnfGrammarBuilder`)** | Geração dinâmica da gramática GBNF com `"reasoning"` antes da decisão, gate `"VALIDO"`/`"INVALIDO"` (travando `operations: []` se inválido), `enums` estritos de seções e IDs abertos reais. |
| **`SPEC-04`** | **Contexto Temporal (`PromptBuilder`)** | Injeção do calendário relativo de 7 dias em PT-BR, instruções Chain-of-Thought de validação (`VALIDO`/`INVALIDO`) com exemplos few-shot e índice compacto apenas de tickets abertos. |
| **`SPEC-05`** | **Tamagotchi Procedural (`BuddyGenerator`)** | Determinismo bit a bit do `SplitMix64` via `ANDROID_ID`, simetria em `IDLE_CHILL`, caderno + lápis animado (`NOTING`/`LISTENING`), papéis organizando (`ORGANIZING`) e múltiplos estados idle. |
| **`SPEC-06`** | **Pré-processamento Whisper (`AudioPreProcessor`)** | Remoção de DC offset, descarte de silêncio puro, recorte de bordas com margem e normalização suave de ganho antes do `whisper.cpp` (Beam Search + prompt PT-BR). |
| **`SPEC-31`** | **Agenda Classroom** | Prazos em horário local, separação de entregas e pendências, notas isoladas por conta e atividade e sugestões locais revisadas pelo aluno. |
| **`SPEC-32`** | **Memória e inferência de tarefas** | Busca contextual com IDs de tarefas abertas, preservação do fim de notas longas e autocorreção de horário com escopo por tarefa. |

### Fluxo STDD para Novas Features
1. **Definir/Atualizar a Especificação (`SPEC-XX`)** no documento de arquitetura e criar o teste correspondente em `app/src/test/java/com/aragao/vab/VabCoreTest.kt`.
2. **Rodar a suíte JVM (`./gradlew testDevSlimDebugUnitTest`)** garantindo falha inicial (*Red*) para o novo comportamento.
3. **Implementar o código mínimo** até que todas as especificações passem (*Green*) e refatorar mantendo 100% da suíte verde.

---

## 6. Como Compilar, Testar e Instalar

### 5.1. Pré-requisitos e Submódulos C++
Clone os motores oficiais `whisper.cpp` e `llama.cpp` na pasta `third_party/` (ou execute o script de setup):

```bash
mkdir -p third_party
git clone --depth 1 https://github.com/ggml-org/whisper.cpp.git third_party/whisper.cpp
git clone --depth 1 https://github.com/ggml-org/llama.cpp.git third_party/llama.cpp
```

Se precisar provisionar o OpenJDK 17, Android SDK 35, NDK 27 e CMake em uma máquina Linux limpa:

```bash
./scripts/setup_android_env.sh
```

### 5.2. Baixar e Verificar os Modelos Padrão (`SHA-256`)
O script abaixo baixa os pesos oficiais (`Qwen2.5-0.5B-Instruct-Q4_K_M.gguf` e `ggml-small-q5_1.bin` para PT-BR) do HuggingFace e valida seus hashes `SHA-256`.

```bash
./scripts/download_models.sh
```

### 5.3. Executar os Testes Unitários
```bash
./gradlew testDevSlimDebugUnitTest
```

### 5.4. Perfis de Build (Flavors)
O projeto possui dois *Product Flavors* a partir do mesmo código-fonte:
- **`demoBundled`** empacota o Qwen2.5 0.5B Instruct dentro do APK. A captura por voz usa o reconhecedor do Android por padrão.
  ```bash
  ./gradlew assembleDemoBundledDebug
  ```
- **`devSlim` (Iteração Rápida de UI):** Gera um APK leve (~23 MB) sem re-empacotar os 526 MB de modelos a cada compilação, lendo os modelos de `/sdcard/Download/vab-models/`:
  ```bash
  ./gradlew assembleDevSlimDebug
  ```


## Google Classroom

Na tela **Notas**, abra **Classroom** e conecte sua conta de estudante. A agenda agrupa os prazos das turmas ativas e permite filtrar por turma e situação de entrega. Cada atividade mostra as instruções, os materiais e o link original. O botão **Atualizar atividades** sincroniza com o Google. A última sincronização, as notas e as listas pessoais ficam disponíveis no aparelho sem internet.

Em **Minhas notas**, registre o que já fez e o que falta. **Sugerir passos com o Buddy** usa apenas suas notas como entrada do modelo local. Revise e selecione os passos que deseja adicionar. Marcar um passo pessoal como concluído não altera a entrega no Classroom.

### Configuração do OAuth para builds Android

1. No [Google Cloud Console](https://console.cloud.google.com/), habilite a Google Classroom API e configure a tela de consentimento do projeto. Se o app estiver em modo de teste, inclua as contas usadas para testar.
2. Crie um cliente OAuth do tipo **Android** com o pacote `com.aragao.vab` e o SHA-1 do certificado que assina o APK instalado. Para obter o SHA-1 local, rode `./gradlew :app:signingReport`. Cadastre também o certificado de release ou do Play App Signing para os builds distribuídos. O cliente Android é identificado pelo pacote e pelo certificado.
3. Configure o consentimento para os escopos `https://www.googleapis.com/auth/classroom.courses.readonly`, `https://www.googleapis.com/auth/classroom.coursework.me.readonly` e `https://www.googleapis.com/auth/classroom.profile.emails`. O e-mail da própria conta identifica a sessão e permite atualizar o token pelo Google Play Services. O VAB não armazena o token de acesso.
4. Instale o APK em um aparelho com Google Play Services, conecte uma conta matriculada em uma turma ativa e sincronize. Contas escolares podem depender de aprovação do administrador do Google Workspace.

[Autorização no Android](https://developer.android.com/identity/authorization) · [Certificado de assinatura Android](https://developers.google.com/android/guides/client-auth)

## Memória de tarefas e benchmark

O VAB adapta a busca hierárquica do [UniiChat de Victor Taelin](https://github.com/VictorTaelin/uniichat) ao quadro de tarefas. Para cada captura por voz ou texto, busca tarefas abertas e referências nas últimas 64 capturas. O modelo recebe até três trechos relevantes e oito tarefas abertas. A criação manual também busca duplicatas e salva o texto digitado sem chamar o modelo. Ao encontrar várias tarefas compatíveis com uma edição, o VAB pede para escolher antes de salvar a captura. Se uma nova tarefa parecer duplicada, você pode usar a existente ou criar outra. Desfazer uma captura ou limpar a fila também a retira dessa busca. A análise e a busca são locais.

A inferência reserva espaço para o pedido inteiro e para as duas fases de geração. O limite de entrada é de 4.096 tokens, incluindo instruções e memória. Quando a nota ultrapassa esse limite, ela continua na fila com uma mensagem para dividir o texto. O cálculo usa lotes menores durante a leitura do prompt.

Para repetir a comparação em macOS ou Linux, primeiro rode os testes Gradle para baixar as dependências. Use um JDK 17, o GGUF padrão e os binários de host do llama.cpp `b12530`. `LLAMA_DIR` aponta para a pasta com `libllama`, e o código-fonte da versão correspondente deve estar em `third_party/llama.cpp`.

```sh
scripts/benchmarks/run-task-memory.sh baseline "$MODEL_PATH" "$LLAMA_DIR" "$RESULTS_DIR"
scripts/benchmarks/run-task-memory.sh candidate "$MODEL_PATH" "$LLAMA_DIR" "$RESULTS_DIR"
python3 scripts/benchmarks/summarize-task-memory.py "$RESULTS_DIR"
```

A comparação usa o mesmo modelo, casos, calendário e critérios nos dois builds. Cada caso só passa se o quadro final contiver as mudanças esperadas e nenhuma mudança extra. Os valores em MiB vêm dos buffers de KV cache e de computação informados pelo llama.cpp no host.

Use `VAB_BENCH_FIXTURE=scripts/benchmarks/task-lookup-cases.json` para testar remarcações coloquiais, apelidos e duplicatas. Quando a resposta esperada é uma escolha, o benchmark verifica os IDs oferecidos e exige que o quadro fique igual até o usuário escolher.

Use `VAB_BENCH_FIXTURE=scripts/benchmarks/compact-model-cases.json` para rodar o conjunto de 20 casos em PT-BR com o Qwen2.5 0.5B. Ele também verifica os requisitos salvos nas notas e permite ajustar o horário da captura em cada caso.
