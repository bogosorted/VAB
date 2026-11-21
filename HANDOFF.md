# VAB (Voice AI Buddy) — Documento de Handoff Técnico

## 1. Visão Geral & Estado Atual
O **VAB (Voice AI Buddy)** é um app Android 100% offline-first (Kotlin + Jetpack Compose + JNI C++ `llama.cpp`) que transforma comandos de voz/texto bagunçados em tarefas estruturadas num fichário Markdown (`- [ ]`) com personalidade Tamagotchi/Terminal (**Buddy**).

- **Status da Suite de Testes (`STDD`):** **27 testes JUnit aprovados (`0` falhas)** em `app/src/test/java/com/aragao/vab/VabCoreTest.kt`, incluindo:
  - **SPEC-29:** Bateria de **150 chamadas reais** no `Qwen3-1.7B-Q4_K_M.gguf` -> **150/150 (`100.00% PASS`)**.
  - **SPEC-30:** Bateria de **10 chamadas com mudança de ideia no meio do áudio** (`"na real não"`, `"pensando bem"`, `"mudei de ideia"`, `"aliás"`, `"pera não"`, `"corrigindo"`, `"errei"`) com quadro já populado -> **10/10 (`100.00% PASS`)**.
  - **CSVs de Validação Gerados:** `vab_150_validacao.csv` (160 linhas completas) e `vab_10_mudanca_ideia.csv` (10 linhas).

---

## 2. Arquitetura Principal
1. **Captura de Voz Nativa + Modo Teclado:**
   - `app/src/main/java/com/aragao/vab/overlay/AndroidNativeSpeechRecognizer.kt`: Usa o `SpeechRecognizer` nativo do Android (`pt-BR`, baixa latência, suporte a **toque curto** com som único `"plun, plan"` e **segurar para falar / Hold-to-Talk** estilo WhatsApp até soltar o dedo, mais arrastar para a esquerda para cancelar).
   - `app/src/main/java/com/aragao/vab/overlay/FloatingBubbleService.kt`: Bolha flutuante com geometria procedural do Buddy (`MonoBuddyRenderer.kt`, contorno duplo laranja `#FFE07A4B` + branco e cursor terminal interno), pílula de gravação/progresso com botões `+ Falar` e `+ Digitar` sempre disponíveis para empilhar tarefas na fila, e mini-lista flutuante com raciocínio ao vivo.
2. **Engine de IA Local (`Qwen3-1.7B-Q4_K_M` em 2 Fases via JNI `llama.cpp`):**
   - `ai-llama/src/main/cpp/llama-jni.cpp`:
     - **Fase 1 (`THINK`):** Pré-semeia `<think>\nRaciocínio: ` em português (até 260 tokens, sem trava GBNF) e emite marcadores de estágio em tempo real (`__VAB_STAGE__:PREFILL`, `__VAB_STAGE__:THINK`, `__VAB_STAGE__:JSON`).
     - **Fase 2 (`JSON`):** Fecha `</think>` e ativa o sampler com gramática GBNF estrita (`GbnfGrammarBuilder.kt`) no mesmo KV cache.
   - `app/src/main/java/com/aragao/vab/core/ai/PromptBuilder.kt`: Monta o prompt com folha de cola do calendário dos próximos 7 dias, regras de prioridade (`P1`/`P2`/`P3`), kaomojis ASCII do Buddy e memórias locais duradouras. Só inclui tickets abertos do quadro quando a fala tem intenção explícita de concluir/editar item existente (`isExistingTicketEditOrCompleteIntent`), evitando contaminação de tarefas antigas em criações novas.
3. **Pós-Processamento Determinístico & Blindagem (`BoardPatchEngine.kt`):**
   - `app/src/main/java/com/aragao/vab/core/markdown/BoardPatchEngine.kt`:
     - **Autocorreção no meio da fala (`stripCancelledSelfCorrection`):** Detecta `"na real não"`, `"na verdade"`, `"deixa pra lá"`, `"esquece"`, `"cancela"`, `"melhor não"`, `"quer dizer"`, `"mudei de ideia"`, `"pensando bem"`, `"aliás"`, `"pera não"`, `"corrigindo"`, `"errei"` — mesmo quando o usuário só corrige o horário ou o dia no final da frase.
     - **Divisão de frases compostas (`splitCompoundClauses` & `resolveClauseForOperation`):** Isola data, horário, seção (`Geral` vs `Faculdade`), prioridade, aviso e nota do Buddy para cada subtarefa individual.
     - **Prioridade e Avisos (`resolveGroundedPriority` & `sanitizeNotifyBeforeMinutes`):** `P1` para prazos de hoje/urgentes, `P2` para compromissos agendados na semana, `P3` (com `aviso = 0m`) para itens de backlog sem data/hora; suporta avisos customizados (`15m`, `30m`, `1h`/`60m`, `2h`/`120m`, `1 dia`/`1440m` ou `sem aviso`).
     - **Memória Local Duradoura (`mergeDurableMemory`):** Salva fatos permanentes de perfil (esportes, curso/faculdade, profissão, alergias, dieta, pets, cidade), substitui memórias contraditórias do mesmo tópico pela mais recente (ex.: `"Você saiu da faculdade"`) e bloqueia rotinas banais.
4. **UI & Bastidores (`BoardScreen.kt`, `QueueScreen.kt`, `SettingsScreen.kt`):**
   - Barra única de progresso estilo terminal nos Bastidores (`1.Modelo -> 2.Lendo -> 3.Pensando -> 4.JSON`) com animação ASCII cadenciada (`420ms`) e stream único do raciocínio `<think>` sem repetição.
   - Notificações no horário exato (`X`) e aviso prévio (`X - Y min`) gerenciadas por `ReminderScheduleEvaluator` em `FloatingBubbleService.kt`.

---

## 3. Como Compilar, Testar e Gerar os APKs

### Pré-requisitos de Ambiente (já instalados em `/home/aragao/Android`)
- `JAVA_HOME=/home/aragao/Android/jdk-17`
- `ANDROID_HOME=/home/aragao/Android/Sdk`
- `GRADLE_USER_HOME=/home/aragao/Android/gradle-home`
- Gradle: `/home/aragao/Android/gradle-8.10.2/bin/gradle`
- Modelo GGUF do Qwen3-1.7B:
  - No projeto (para o flavor `demoBundled`): `app/src/demoBundled/assets/models/qwen-default.gguf` (`1,1 GB`, `Qwen3-1.7B-Q4_K_M.gguf`)

### Comandos Principais
```bash
# 1. Rodar todos os testes unitários (SPEC-01 a SPEC-30)
JAVA_HOME=/home/aragao/Android/jdk-17 \
ANDROID_HOME=/home/aragao/Android/Sdk \
GRADLE_USER_HOME=/home/aragao/Android/gradle-home \
/home/aragao/Android/gradle-8.10.2/bin/gradle -p /home/aragao/VAB :app:testDemoBundledDebugUnitTest --console=plain

# 2. Compilar os dois APKs (devSlim de 36MB e demoBundled completo de 1.1GB com Qwen3 embutido)
JAVA_HOME=/home/aragao/Android/jdk-17 \
ANDROID_HOME=/home/aragao/Android/Sdk \
GRADLE_USER_HOME=/home/aragao/Android/gradle-home \
/home/aragao/Android/gradle-8.10.2/bin/gradle -p /home/aragao/VAB :app:assembleDevSlimDebug :app:assembleDemoBundledDebug --console=plain

# 3. Subir a VM Android 14 (KVM) e instalar o app + modelo Qwen3-1.7B
bash /home/aragao/VAB/scripts/launch_android_vm.sh
bash /home/aragao/VAB/scripts/install_vab_on_vm.sh
```

---

## 4. Próximos Passos Sugeridos para quem Assumir
1. **Revisão Humana do CSV (`vab_150_validacao.csv` e `vab_10_mudanca_ideia.csv`):** Caso queiram ajustar o tom das frases do Buddy (`notes`) ou adicionar novas seções padrão além de `Geral` e `Faculdade`.
2. **Testes de Campo em Dispositivo Físico (Galaxy A54 / Android 14):** Validar uso contínuo do Hold-to-Talk na bolha flutuante com tela bloqueada/outros apps abertos e consumo de bateria.
3. **Operações de Edição/Conclusão por Voz (`update` / `complete`):** Expandir a bateria de testes para comandos como `"já terminei o trabalho de Redes"` ou `"adia a consulta do dentista para sexta às 16h"`.
