#!/usr/bin/env python3
"""
Testador 1-Clique Completo do VAB no PC:
  1) 🎤 Whisper small-q8_0 (4 núcleos A54 + normalizador coloquial PT-BR "7,5"/"7,6" -> "7h30")
  2) 🧠 Qwen2.5-1.5B-Instruct-Q4_K_M + GBNF (Reasoning real, autocorreção "esquece",
        múltiplos tickets limpos, detalhamento `notes` com horário do pedido e Memória Local!)
  3) 🛡️ Anti-alucinação determinístico (impede data/hora inventada se não foi falada)
"""
import argparse
import datetime
import http.server
import json
import math
import os
import re
import shutil
import signal
import socketserver
import struct
import subprocess
import tempfile
import threading
import time
import unicodedata
import wave
import webbrowser

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = "/home/aragao/VAB" if os.path.exists("/home/aragao/VAB") else os.path.dirname(SCRIPT_DIR)
DEFAULT_WHISPER_MODEL = os.path.join(REPO_ROOT, "app/src/demoBundled/assets/models/whisper-default.bin")
LIVE_PREVIEW_MODEL = "/tmp/bench-models/ggml-tiny-q5_1.bin"
QWEN_MODEL_CANDIDATES = [
    "/tmp/bench-models/qwen2.5-1.5b-instruct-q4_k_m.gguf",
    os.path.join(REPO_ROOT, "app/src/demoBundled/assets/models/qwen-1.5b.gguf"),
    os.path.join(REPO_ROOT, "app/src/demoBundled/assets/models/qwen-default.gguf"),
]
WHISPER_CLI_CANDIDATES = [
    "/tmp/whisper-build/bin/whisper-cli",
    os.path.join(REPO_ROOT, "third_party/whisper.cpp/build/bin/whisper-cli"),
]
LLAMA_CLI_CANDIDATES = [
    "/tmp/llama-build/bin/llama-completion",
    os.path.join(REPO_ROOT, "third_party/llama.cpp/build/bin/llama-completion"),
]

MEMORY_FILE = os.path.expanduser("~/.local/share/vab/buddy_memory.json")

GBNF_GRAMMAR = r'''root ::= "{" ws "\"reasoning\"" ws ":" ws reasoning-str ws "," ws "\"memory_update\"" ws ":" ws memory-val ws "," ws decision-body ws "}" ws
decision-body ::= valid-body | invalid-body
valid-body ::= "\"status\"" ws ":" ws "\"VALIDO\"" ws "," ws "\"invalid_reason\"" ws ":" ws "null" ws "," ws "\"operations\"" ws ":" ws "[" ws op-list ws "]"
invalid-body ::= "\"status\"" ws ":" ws "\"INVALIDO\"" ws "," ws "\"invalid_reason\"" ws ":" ws reason-str ws "," ws "\"operations\"" ws ":" ws "[]"
op-list ::= create-op (ws "," ws create-op){0,4}
create-op ::= "{" ws "\"op\"" ws ":" ws "\"create\"" ws "," ws "\"section\"" ws ":" ws section-enum ws "," ws "\"priority\"" ws ":" ws priority-enum ws "," ws "\"title\"" ws ":" ws title-str ws "," ws "\"deadline\"" ws ":" ws deadline-val ws "," ws "\"time\"" ws ":" ws time-val ws "," ws "\"reminder_hours\"" ws ":" ws reminder-val ws "," ws "\"notes\"" ws ":" ws note-str ws "}"
section-enum ::= "\"Geral\""
priority-enum ::= "\"P1\"" | "\"P2\"" | "\"P3\""
deadline-val ::= "null" | ("\"20" [2-9] [0-9] "-" ("0" [1-9] | "1" [0-2]) "-" ("0" [1-9] | [1-2] [0-9] | "3" [0-1]) "\"")
time-val ::= "null" | ("\"" ([0-1] [0-9] | "2" [0-3]) ":" [0-5] [0-9] "\"")
reminder-val ::= "0" | "15" | "30" | "60" | "1440"
memory-val ::= "null" | ("\"" safe-char{8,120} "\"")
reasoning-str ::= "\"" safe-char{15,340} "\""
reason-str ::= "\"" safe-char{8,120} "\""
title-str ::= "\"" safe-char{2,65} "\""
note-str ::= "\"" safe-char{0,220} "\""
safe-char ::= [^"\\\x7F\x00-\x1F] | "\\" (["\\] | "u" [0-9a-fA-F]{4})
ws ::= | " " | "\n" [ \t]{0,4}
'''

NUM_WORDS = {
    "uma": "1", "um": "1", "duas": "2", "dois": "2",
    "tres": "3", "três": "3", "quatro": "4", "cinco": "5",
    "seis": "6", "sete": "7", "oito": "8", "nove": "9",
    "dez": "10", "onze": "11", "doze": "12",
}

WEEKDAYS_PT_SHORT = ["seg", "ter", "qua", "qui", "sex", "sáb", "dom"]


def load_memories():
    if os.path.exists(MEMORY_FILE):
        try:
            with open(MEMORY_FILE, "r", encoding="utf-8") as f:
                data = json.load(f)
                if isinstance(data, list):
                    return [str(x).strip() for x in data if str(x).strip()]
        except Exception:
            pass
    return []


def save_memories(memories):
    os.makedirs(os.path.dirname(MEMORY_FILE), exist_ok=True)
    with open(MEMORY_FILE, "w", encoding="utf-8") as f:
        json.dump(memories, f, ensure_ascii=False, indent=2)


TEMPORAL_OR_EVENT_RE = re.compile(
    r"(?iu)\b(hoje|amanh[aã]|depois\s+de\s+amanh[aã]|s[aá]bado|domingo|segunda|ter[cç]a|quarta|quinta|sexta|semana\s+que\s+vem|pr[oó]xim[ao]|vai\s+(?:ir|para|ao|[aà]|fazer|comprar|entregar)|precisa\s+|tem\s+que\s+|lembrar\s+|programar[aá]|fazer\s+exames|ir\s+ao\s+m[eé]dico|[aà]s\s+\d{1,2}|\d{1,2}[:h]\d{2}|20\d{2}-\d{2}-\d{2})\b"
)


def is_durable_profile_memory(fact: str) -> bool:
    """Aceita APENAS fatos duradouros de perfil/projetos/estudos/relacionamentos — nunca tarefas ou horários."""
    if not fact or len(fact.strip()) < 8 or len(fact.strip()) > 100:
        return False
    if TEMPORAL_OR_EVENT_RE.search(fact):
        return False
    return True


def add_memory_if_new(fact: str):
    if not fact or not fact.strip():
        return None, load_memories()
    clean = fact.strip().rstrip(".")
    if not is_durable_profile_memory(clean):
        return None, load_memories()
    memories = load_memories()
    norm_new = strip_accents(clean)
    new_words = {w for w in re.split(r"[^a-z0-9]+", norm_new) if len(w) >= 4 and w not in {"voce", "esta", "para", "como", "sobre", "fazer"}}

    for idx, existing in enumerate(memories):
        norm_ex = strip_accents(existing)
        if norm_new == norm_ex or norm_new in norm_ex:
            return None, memories
        # Se a nova memória detalha/atualiza um fato existente (ex: "Você está programando o jogo RodaVort" substitui "Você está programando um jogo")
        ex_words = {w for w in re.split(r"[^a-z0-9]+", norm_ex) if len(w) >= 4 and w not in {"voce", "esta", "para", "como", "sobre", "fazer"}}
        overlap = new_words & ex_words
        if len(overlap) >= 2 and len(clean) > len(existing):
            memories[idx] = clean
            save_memories(memories)
            return f"Atualizado: {clean}", memories
        if len(overlap) >= 2 or (overlap and len(ex_words) == 1):
            return None, memories

    memories.append(clean)
    save_memories(memories)
    return clean, memories


def strip_accents(s: str) -> str:
    norm = unicodedata.normalize("NFD", s.lower())
    return re.sub(r"[\u0300-\u036f]+", "", norm)


def normalize_colloquial_pt_times(raw: str) -> str:
    if not raw or not raw.strip():
        return raw
    slash_days = {
        "2": "segunda-feira", "3": "terça-feira", "4": "quarta-feira",
        "5": "quinta-feira", "6": "sexta-feira",
    }
    s = re.sub(
        r"\b([2-6])\s*/\s*(?=\d{1,2}(?:[:h,.]\d{1,2}|\s*h|\s+e\s+))",
        lambda m: f"{slash_days[m.group(1)]} às ",
        raw,
    )
    for word, digit in NUM_WORDS.items():
        s = re.sub(
            rf"(?iu)\b{word}\s+(e\s+(?:meia|6|quinze|trinta|quarenta\s+e\s+cinco)|horas?\b|da\s+(?:manh[aã]|tarde|noite))",
            rf"{digit} \1",
            s,
        )
    s = re.sub(r"(?iu)\bmeio[- ]?dia\s+e\s+(?:meia|6)\b", "12h30", s)
    s = re.sub(r"(?iu)\bmeio[- ]?dia\b", "12h00", s)
    s = re.sub(r"(?iu)\bmeia[- ]?noite\s+e\s+(?:meia|6)\b", "00h30", s)
    s = re.sub(r"(?iu)\bmeia[- ]?noite\b", "00h00", s)
    s = re.sub(r"\b([01]?\d|2[0-3])[,.](15|20|30|40|45|50)\b", lambda m: f"{int(m.group(1))}h{m.group(2)}", s)
    s = re.sub(r"\b([01]?\d|2[0-3])[,.][56]\b", lambda m: f"{int(m.group(1))}h30", s)
    s = re.sub(r"(?iu)\b([01]?\d|2[0-3])\s+e\s+(?:meia|6|trinta|30)\b", lambda m: f"{int(m.group(1))}h30", s)
    s = re.sub(r"(?iu)\b([01]?\d|2[0-3])\s+e\s+(?:quinze|15)\b", lambda m: f"{int(m.group(1))}h15", s)
    s = re.sub(r"(?iu)\b([01]?\d|2[0-3])\s+e\s+(?:quarenta\s+e\s+cinco|45)\b", lambda m: f"{int(m.group(1))}h45", s)
    return s


def has_spoken_date(text: str) -> bool:
    norm = strip_accents(text)
    return bool(re.search(r"\b(hoje|amanha|depois|segunda|terca|quarta|quinta|sexta|sabado|domingo|semana|mes|dia|20\d{2}-\d{2}-\d{2}|\d{1,2}/\d{1,2})\b", norm))


def has_spoken_time(text: str) -> bool:
    norm = strip_accents(normalize_colloquial_pt_times(text))
    return bool(re.search(r"\b([01]?\d|2[0-3])[:h][0-5]\d\b|\b(?:as|de|das|pras)\s+\d{1,2}\b|\b\d{1,2}\s*h(?:oras?)?\b", norm))


def find_bin(candidates):
    for c in candidates:
        if os.path.exists(c) and os.access(c, os.X_OK):
            return c
    return None


def find_qwen_model():
    for c in QWEN_MODEL_CANDIDATES:
        if os.path.exists(c) and os.path.getsize(c) > 100_000_000:
            return c
    return None


def build_system_prompt(memories):
    now = datetime.datetime.now()
    today = now.date()
    now_hhmm = now.strftime("%H:%M")
    cal_items = []
    for off in range(7):
        d = today + datetime.timedelta(days=off)
        dow = WEEKDAYS_PT_SHORT[d.weekday()]
        cal_items.append(f"{dow}={d.isoformat()}")
    calendar_str = " | ".join(cal_items)
    mem_str = "\n".join(f"- {m}" for m in memories) if memories else "(vazia)"

    return f"""Você é o Buddy (VAB), assistente pessoal que organiza falas bagunçadas em listinhas limpas no fichário Markdown. Você NÃO executa tarefas no mundo real — apenas cria notas e lembretes.

Calendário (Hoje={WEEKDAYS_PT_SHORT[today.weekday()]} {today.isoformat()}, hora atual={now_hhmm}):
{calendar_str}

Memória local atual sobre o usuário:
{mem_str}

REGRAS:
- "status": Use "VALIDO" sempre que houver QUALQUER tarefa, compromisso ou lembrete (mesmo sem dia ou hora, ou se o usuário disse "esquece" antes de dar o pedido real!). Use "INVALIDO" APENAS para ruído puro sem ação ("alô 1 2").
- "reasoning": Explique em português o que o usuário pediu, se pediu algo que você não pode fazer mas depois se corrigiu ("esquece"), e quantas tarefas separadas existem.
- "memory_update": Use APENAS para fatos PERMANENTES e CERTEIROS sobre quem o usuário é, projetos em andamento, estudos ou relacionamentos (ex: "Você faz faculdade", "Você está programando um jogo", "Você está criando o projeto RodaVort", "Você namora Ana"). PROIBIDO guardar tarefas pontuais, datas, dias da semana ou horários (NUNCA escreva "Você vai à faculdade amanhã às 8h45" ou "Você tem médico sábado"). PROIBIDO inventar ou inferir sem certeza. Se não houver fato permanente novo (ou se já estiver na Memória local acima), use null.
- "title": Curto e limpo (2 a 5 palavras, ex: "Programar o jogo", "Ir ao médico fazer exames"). NUNCA copie "eu quero que...", "lembrar de..." ou a parte descartada com "esquece".
- "notes": Detalhamento natural para ficar dentro do card, começando com "Pedido feito às {now_hhmm}" e explicando o contexto ou o que faltou detalhar.
- "operations": Crie 1 objeto para cada tarefa distinta (2 tarefas = 2 objetos).
- "deadline"/"time": Use o calendário acima ou null se não falado. Com data ou hora -> "reminder_hours":30 (30min antes); sem data/hora -> 0.

EXEMPLOS (formato apenas):
1) Ruído ("Alô teste 1 2"):
{{"reasoning":"Apenas teste de som sem tarefa.","memory_update":null,"status":"INVALIDO","invalid_reason":"Teste de microfone.","operations":[]}}
2) Autocorreção ("Faça comida pra mim, deixa pra lá. Me lembra às 15h de treinar violão."):
{{"reasoning":"O usuário pediu para eu fazer comida, mas só crio lembretes; ele descartou com 'deixa pra lá' e pediu lembrete às 15:00 para treinar violão.","memory_update":"Você treina violão","status":"VALIDO","invalid_reason":null,"operations":[{{"op":"create","section":"Geral","priority":"P2","title":"Treinar violão","deadline":null,"time":"15:00","reminder_hours":30,"notes":"Pedido feito às {now_hhmm}, sem detalhamento sobre qual música treinar."}}]}}
3) Duas tarefas ("Na terça comprar ração e também quinta levar o carro na oficina."):
{{"reasoning":"O usuário pediu duas tarefas separadas: comprar ração na terça e levar o carro na oficina na quinta.","memory_update":"Você tem um carro","status":"VALIDO","invalid_reason":null,"operations":[{{"op":"create","section":"Geral","priority":"P2","title":"Comprar ração","deadline":"{(today + datetime.timedelta(days=4)).isoformat()}","time":null,"reminder_hours":30,"notes":"Pedido feito às {now_hhmm}, sem marca especificada."}},{{"op":"create","section":"Geral","priority":"P2","title":"Levar carro na oficina","deadline":"{(today + datetime.timedelta(days=6)).isoformat()}","time":null,"reminder_hours":30,"notes":"Pedido feito às {now_hhmm}, sem oficina ou horário especificado."}}]}}

Responda APENAS o JSON."""


def anchor_title_to_spoken(slm_title: str, transcript: str) -> str:
    """Impede o Qwen de inventar palavras/nomes que não existem na fala (ex: 'Falar com Chico')."""
    stop = {"para", "com", "sobre", "fazer", "falar", "lembrar", "quero", "hoje", "amanha"}
    slm_words = [w for w in re.split(r"[^a-z0-9]+", strip_accents(slm_title)) if len(w) >= 4 and w not in stop]
    in_words = {w for w in re.split(r"[^a-z0-9]+", strip_accents(transcript)) if len(w) >= 4}
    if slm_words and any(w in in_words for w in slm_words):
        return slm_title
    # Fallback limpo baseado no que foi realmente falado
    clean = re.sub(r"(?iu)^(?:(?:oi|ol[aá]|tudo\s+bem|ent[aã]o|[eé]\s+o\s+seguinte)[,?!.\s]+)+", "", transcript).strip(" ,.-;:")
    return (clean[:1].upper() + clean[1:]) if clean else slm_title


def run_qwen_decision(llama_bin: str, qwen_model: str, transcript: str):
    if not transcript or not transcript.strip():
        return {
            "reasoning": "Áudio silencioso ou nenhuma fala detectada.",
            "memory_added": None,
            "memories": load_memories(),
            "tickets_md": "(Nenhum ticket gerado)",
            "qwen_ms": 0,
            "model_name": os.path.basename(qwen_model),
        }

    memories = load_memories()
    sys_prompt = build_system_prompt(memories)
    full_prompt = (
        f"<|im_start|>system\n{sys_prompt}<|im_end|>\n"
        f"<|im_start|>user\nFala do usuário:\n\"{transcript}\"<|im_end|>\n"
        f"<|im_start|>assistant\n"
    )

    with tempfile.NamedTemporaryFile("w", suffix=".gbnf", delete=False, encoding="utf-8") as gf:
        gf.write(GBNF_GRAMMAR)
        gbnf_path = gf.name
    with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as pf:
        pf.write(full_prompt)
        prompt_path = pf.name

    try:
        cmd = [
            "taskset", "-c", "0-3",
            llama_bin,
            "-m", qwen_model,
            "-f", prompt_path,
            "--grammar-file", gbnf_path,
            "-n", "380",
            "-c", "1536",
            "-t", "4",
            "--temp", "0.10",
            "--no-display-prompt",
            "--simple-io",
            "-no-cnv",
        ]
        t0 = time.perf_counter()
        proc = subprocess.run(cmd, stdin=subprocess.DEVNULL, capture_output=True, text=True)
        qwen_ms = (time.perf_counter() - t0) * 1000.0
    finally:
        for p in (gbnf_path, prompt_path):
            if os.path.exists(p):
                os.remove(p)

    out = proc.stdout.strip()
    s_i = out.find("{")
    e_i = out.rfind("}")
    json_str = out[s_i : e_i + 1] if s_i >= 0 and e_i >= s_i else "{}"
    try:
        parsed = json.loads(json_str)
    except Exception:
        parsed = {"reasoning": f"Erro ao ler JSON: {out[:200]}", "status": "INVALIDO", "operations": []}

    reasoning = parsed.get("reasoning", "")
    mem_update = parsed.get("memory_update")
    added_mem, all_mems = add_memory_if_new(mem_update)

    spoken_date = has_spoken_date(transcript)
    spoken_time = has_spoken_time(transcript)

    if parsed.get("status") == "INVALIDO" or not parsed.get("operations"):
        tickets_md = f"⚠️ Ignorado ({parsed.get('invalid_reason') or 'sem tarefa'})"
    else:
        lines = []
        for op in parsed.get("operations", []):
            raw_title = (op.get("title") or "").strip()
            title = anchor_title_to_spoken(raw_title, transcript)
            prio = op.get("priority") or "P2"
            deadline = op.get("deadline") if spoken_date else None
            t_val = op.get("time") if spoken_time else None
            rem = op.get("reminder_hours", 30) if (deadline or t_val) else 0
            notes = (op.get("notes") or "").strip()

            tags = []
            if deadline:
                tags.append(f"📅 {deadline}")
            if t_val:
                tags.append(f"⏰ {t_val}")
            if rem and int(rem) > 0:
                tags.append(f"🔔 -{rem}m")
            suffix = (" " + " ".join(tags)) if tags else ""
            lines.append(f"- [ ] **[{prio}]** {title}{suffix}")
            if notes:
                lines.append(f"  > {notes}")
        tickets_md = "\n".join(lines)

    return {
        "reasoning": reasoning,
        "memory_added": added_mem,
        "memories": all_mems,
        "tickets_md": tickets_md,
        "qwen_ms": round(qwen_ms),
        "model_name": os.path.basename(qwen_model),
    }


def preprocess_wav_vab(in_wav: str, out_wav: str, sample_rate: int = 16000) -> bool:
    if not os.path.exists(in_wav) or os.path.getsize(in_wav) <= 44:
        return False
    with wave.open(in_wav, "rb") as wf:
        n_frames = wf.getnframes()
        raw_bytes = wf.readframes(n_frames)
    if n_frames <= 0:
        return False
    shorts = struct.unpack(f"<{n_frames}h", raw_bytes)
    samples = [s / 32768.0 for s in shorts[: sample_rate * 60]]
    if len(samples) < int(sample_rate * 0.18):
        return False

    mean = sum(samples) / len(samples)
    centered = [max(-1.0, min(1.0, s - mean)) for s in samples]
    if max(abs(s) for s in centered) < 0.006:
        return False

    frame_len = max(160, sample_rate // 50)
    total_frames = (len(centered) + frame_len - 1) // frame_len
    frame_rms = [
        math.sqrt(sum(v * v for v in centered[f * frame_len : min(len(centered), (f + 1) * frame_len)]) / max(1, min(len(centered), (f + 1) * frame_len) - f * frame_len))
        for f in range(total_frames)
    ]
    sorted_rms = sorted(frame_rms)
    p95_rms = sorted_rms[min(len(sorted_rms) - 1, int(len(sorted_rms) * 0.95))]
    if p95_rms < 0.003:
        return False

    active_th = max(0.0028, min(0.018, p95_rms * 0.14))
    first_active = next((i for i, r in enumerate(frame_rms) if r >= active_th), -1)
    last_active = next((i for i in range(len(frame_rms) - 1, -1, -1) if frame_rms[i] >= active_th), -1)
    if first_active == -1 or last_active < first_active:
        return False

    pad = int(sample_rate * 0.22)
    trimmed = centered[max(0, first_active * frame_len - pad) : min(len(centered), (last_active + 1) * frame_len + pad)]
    t_peak = max(abs(s) for s in trimmed)
    if t_peak > 0.003:
        gain = max(1.0, min(14.0, 0.85 / t_peak))
        if gain > 1.02:
            trimmed = [max(-0.98, min(0.98, s * gain)) for s in trimmed]

    out_shorts = [int(max(-32767, min(32767, round(s * 32767.0)))) for s in trimmed]
    with wave.open(out_wav, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(struct.pack(f"<{len(out_shorts)}h", *out_shorts))
    return True


def start_recording_process(raw_wav: str) -> subprocess.Popen:
    if os.path.exists(raw_wav):
        os.remove(raw_wav)
    if shutil.which("ffmpeg"):
        return subprocess.Popen(
            ["ffmpeg", "-y", "-loglevel", "error", "-f", "pulse", "-i", "default", "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", "-flush_packets", "1", raw_wav],
            stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
    if shutil.which("arecord"):
        return subprocess.Popen(
            ["arecord", "-q", "-f", "S16_LE", "-c", "1", "-r", "16000", raw_wav],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
    raise RuntimeError("Instale ffmpeg ou arecord para gravar do microfone.")


def stop_recording_process(proc: subprocess.Popen):
    if proc and proc.poll() is None:
        try:
            proc.send_signal(signal.SIGINT)
            proc.wait(timeout=2.0)
        except Exception:
            proc.terminate()


def transcribe_wav(whisper_bin: str, model_path: str, raw_wav: str):
    pre_wav = raw_wav + ".pre.wav"
    if not preprocess_wav_vab(raw_wav, pre_wav):
        return "", 0
    cmd = [
        "taskset", "-c", "0-3",
        whisper_bin, "-m", model_path, "-f", pre_wav,
        "-l", "pt", "-t", "4", "-bs", "1", "-bo", "1", "-nt", "-np",
    ]
    t0 = time.perf_counter()
    p = subprocess.run(cmd, capture_output=True, text=True)
    ms = round((time.perf_counter() - t0) * 1000.0)
    raw_text = " ".join(line.strip() for line in p.stdout.splitlines() if line.strip())
    return normalize_colloquial_pt_times(raw_text), ms


def transcribe_live_snapshot(whisper_bin: str, raw_wav: str, fallback_model: str) -> str:
    """Transcreve uma cópia instantânea do WAV que ainda está sendo gravado para mostrar palavras ao vivo."""
    if not os.path.exists(raw_wav) or os.path.getsize(raw_wav) < 8000:
        return ""
    snap = raw_wav + ".snap.wav"
    try:
        # Lê os bytes PCM crus gravados até agora (pulando cabeçalho de 44 bytes) e monta um WAV válido
        with open(raw_wav, "rb") as f:
            data = f.read()
        pcm = data[44:]
        pcm = pcm[: len(pcm) - (len(pcm) % 2)]
        if len(pcm) < 6400:
            return ""
        with wave.open(snap, "wb") as wf:
            wf.setnchannels(1)
            wf.setsampwidth(2)
            wf.setframerate(16000)
            wf.writeframes(pcm)
        preview_model = LIVE_PREVIEW_MODEL if os.path.exists(LIVE_PREVIEW_MODEL) else fallback_model
        text, _ = transcribe_wav(whisper_bin, preview_model, snap)
        return text
    except Exception:
        return ""


HTML_UI = r"""<!DOCTYPE html>
<html lang="pt-BR">
<head>
<meta charset="utf-8">
<title>VAB • Testador Completo (Whisper small-q8_0 + Qwen2.5-1.5B + Memória)</title>
<style>
  body { background: #F7F5F0; color: #1F1E1D; font-family: system-ui, sans-serif; display: flex; justify-content: center; padding: 24px; margin: 0; }
  .card { background: #FFFFFF; border: 1px solid #E2E0D8; border-radius: 16px; padding: 24px; width: 640px; box-shadow: 0 4px 20px rgba(0,0,0,0.05); }
  h2 { margin: 0 0 4px 0; font-size: 20px; text-align: center; }
  .sub { color: #5E6C84; font-size: 13px; margin-bottom: 18px; text-align: center; }
  .controls { display: flex; gap: 10px; justify-content: center; align-items: center; flex-wrap: wrap; margin-bottom: 12px; }
  select { border: 1px solid #E2E0D8; background: #FAF8F5; border-radius: 10px; padding: 10px 12px; font-size: 13.5px; font-weight: 600; color: #1F1E1D; }
  button.primary { background: #C96442; color: #FFF; border: none; border-radius: 12px; padding: 13px 24px; font-size: 15px; font-weight: 700; cursor: pointer; }
  button.rec { background: #D93F3C; animation: pulse 1.2s infinite; }
  button.secondary { background: #EFEDE7; color: #1F1E1D; border: 1px solid #E2E0D8; border-radius: 10px; padding: 8px 14px; font-size: 13px; font-weight: 600; cursor: pointer; }
  button:disabled { opacity: 0.6; cursor: wait; }
  @keyframes pulse { 0% { transform: scale(1); } 50% { transform: scale(1.03); } 100% { transform: scale(1); } }
  .text-row { display: flex; gap: 8px; margin-bottom: 14px; }
  input[type=text] { flex: 1; border: 1px solid #E2E0D8; background: #FAF8F5; border-radius: 10px; padding: 10px 12px; font-size: 14px; }
  .box { background: #FAF8F5; border: 1px solid #E2E0D8; border-radius: 12px; padding: 15px; font-family: monospace; font-size: 13.5px; white-space: pre-wrap; line-height: 1.55; min-height: 160px; }
  .mem-box { margin-top: 14px; background: #E9F2FF; border: 1px solid #B8D4FA; border-radius: 12px; padding: 12px 14px; font-size: 13px; }
  .mem-head { display: flex; justify-content: space-between; align-items: center; font-weight: 700; color: #0052CC; margin-bottom: 6px; }
  .mem-list { margin: 0; padding-left: 18px; color: #1F1E1D; }
  .toast { background: #E3FCEF; border: 1px solid #8CE0B4; color: #006644; border-radius: 10px; padding: 9px 12px; margin-bottom: 12px; font-size: 13px; font-weight: 600; display: none; }
</style>
</head>
<body>
  <div class="card">
    <h2>🎙️ Seu Buddy • Teste Real (Voz + Qwen 1.5B + Memória Filtrada)</h2>
    <div class="sub" id="status">Compare Voz Nativa (padrão Android/Google) vs Whisper Offline + Qwen2.5-1.5B</div>
    <div class="controls">
      <select id="sttMode">
        <option value="native">⚡ Voz Nativa (Padrão Android / Google Speech)</option>
        <option value="whisper">🔒 Whisper Offline (small-q8_0)</option>
      </select>
      <button id="btn" class="primary" onclick="toggle()">🎤 Clique para Falar</button>
    </div>
    <div class="text-row">
      <input id="txt" type="text" placeholder="Ou digite uma frase pra testar o Qwen 1.5B + Memória direto..." onkeydown="if(event.key==='Enter') sendText()">
      <button id="sendBtn" class="secondary" onclick="sendText()">Enviar texto</button>
    </div>
    <div id="memToast" class="toast"></div>
    <div class="box" id="out">Clique em "🎤 Clique para Falar" ou digite acima para ver a transcrição, o Reasoning do Qwen 1.5B, os tickets limpos com detalhamento e a Memória local filtrada.</div>
    <div class="mem-box">
      <div class="mem-head">
        <span>🧠 Memória Local do Buddy (apenas perfil duradouro — nunca notas/horários)</span>
        <button class="secondary" onclick="clearMem()">Limpar memória</button>
      </div>
      <ul id="memList" class="mem-list"><li>(vazia ainda)</li></ul>
    </div>
  </div>
<script>
let recording = false;
let webRec = null;
let nativeStartMs = 0;
let livePollTimer = null;

function stopLivePolling() {
  if (livePollTimer) {
    clearInterval(livePollTimer);
    livePollTimer = null;
  }
}

function renderMems(mems, added) {
  const ul = document.getElementById('memList');
  ul.innerHTML = (mems && mems.length) ? mems.map(m => `<li>${m}</li>`).join('') : '<li>(vazia ainda)</li>';
  const toast = document.getElementById('memToast');
  if (added) {
    toast.style.display = 'block';
    toast.textContent = `✨ Memória local atualizada: "${added}"`;
  } else {
    toast.style.display = 'none';
  }
}
function renderResult(data, engineLabel) {
  document.getElementById('out').textContent =
    `👂 O que o ${engineLabel} ouviu:\n"${data.transcript}"\n\n` +
    `🧠 Reasoning do Buddy (${data.model_name}):\n${data.reasoning}\n\n` +
    `📋 Como fica no Fichário:\n${data.tickets_md}\n\n` +
    `⏱️ Tempo (4 núcleos A54): Voz ${data.whisper_ms} ms + Qwen ${data.qwen_ms} ms`;
  renderMems(data.memories, data.memory_added);
}
async function toggle() {
  const mode = document.getElementById('sttMode').value;
  const SpeechRec = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (mode === 'native' && SpeechRec) {
    toggleNativeWebSpeech(SpeechRec);
    return;
  }
  const btn = document.getElementById('btn');
  const st = document.getElementById('status');
  if (!recording) {
    if (mode === 'native' && !SpeechRec) {
      st.textContent = '⚠️ Navegador sem WebSpeech — usando microfone local com legenda ao vivo!';
    }
    await fetch('/start', {method: 'POST'});
    recording = true;
    btn.className = 'primary rec';
    btn.textContent = '⏹ Parar e Analisar';
    st.textContent = '🔴 Gravando do seu microfone... fale agora!';
    document.getElementById('out').textContent = '🎙️ Ouvindo ao vivo...\n""';
    stopLivePolling();
    let busy = false;
    livePollTimer = setInterval(async () => {
      if (!recording || busy) return;
      busy = true;
      try {
        const r = await fetch('/partial');
        const d = await r.json();
        if (recording && d.partial) {
          document.getElementById('out').textContent = `🎙️ Ouvindo ao vivo:\n"${d.partial}..."`;
        }
      } catch (e) {}
      busy = false;
    }, 950);
  } else {
    recording = false;
    stopLivePolling();
    btn.className = 'primary';
    btn.disabled = true;
    btn.textContent = '⏳ Whisper + Qwen 1.5B pensando...';
    st.textContent = 'Transcrevendo final e organizando com GBNF + Memória filtrada...';
    const res = await fetch('/stop', {method: 'POST'});
    const data = await res.json();
    btn.disabled = false;
    btn.textContent = '🎤 Clique para Falar';
    st.textContent = 'Pronto! Clique quando quiser testar outra frase.';
    renderResult(data, 'Whisper');
  }
}
function toggleNativeWebSpeech(SpeechRec) {
  const btn = document.getElementById('btn');
  const st = document.getElementById('status');
  const out = document.getElementById('out');
  if (!recording) {
    webRec = new SpeechRec();
    webRec.lang = 'pt-BR';
    webRec.interimResults = true;
    webRec.continuous = false;
    nativeStartMs = performance.now();
    recording = true;
    btn.className = 'primary rec';
    btn.textContent = '⏹ Parar';
    st.textContent = '🔴 Ouvindo ao vivo (Google Speech PT-BR)... fale agora!';
    out.textContent = '🎙️ Ouvindo ao vivo...\n""';
    webRec.onresult = async (ev) => {
      let interim = '';
      let finalText = '';
      for (let i = 0; i < ev.results.length; i++) {
        if (ev.results[i].isFinal) {
          finalText += ev.results[i][0].transcript;
        } else {
          interim += ev.results[i][0].transcript;
        }
      }
      if (!finalText) {
        out.textContent = `🎙️ Ouvindo ao vivo:\n"${interim}..."`;
        return;
      }
      const spoken = finalText.trim();
      const sttMs = Math.round(performance.now() - nativeStartMs);
      recording = false;
      btn.className = 'primary';
      btn.disabled = true;
      btn.textContent = '⏳ Qwen 1.5B pensando...';
      st.textContent = `Ouviu "${spoken}" — organizando com Qwen 1.5B...`;
      out.textContent = `👂 Google Speech ouviu:\n"${spoken}"\n\n⏳ Qwen 1.5B organizando no fichário...`;
      const res = await fetch('/text', {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify({text: spoken, stt_ms: sttMs})
      });
      const data = await res.json();
      btn.disabled = false;
      btn.textContent = '🎤 Clique para Falar';
      st.textContent = 'Pronto!';
      renderResult(data, 'Google Speech (Android)');
    };
    webRec.onerror = (ev) => {
      const errCode = ev && ev.error ? ev.error : 'desconhecido';
      recording = false;
      btn.className = 'primary';
      btn.disabled = false;
      btn.textContent = '🎤 Clique para Falar';
      if (errCode === 'network' || errCode === 'service-not-allowed' || errCode === 'not-allowed') {
        document.getElementById('sttMode').value = 'whisper';
        st.textContent = `⚠️ Navegador Linux bloqueou WebSpeech (${errCode}) — troquei automático para Whisper Offline, clique de novo!`;
      } else {
        st.textContent = `⚠️ Erro na voz do navegador (${errCode}) — tente novamente ou use Whisper Offline.`;
      }
    };
    webRec.start();
  } else {
    recording = false;
    if (webRec) webRec.stop();
  }
}
async function sendText() {
  const inp = document.getElementById('txt');
  const text = inp.value.trim();
  if (!text) return;
  const sbtn = document.getElementById('sendBtn');
  sbtn.disabled = true;
  document.getElementById('status').textContent = '⏳ Qwen 1.5B pensando...';
  const res = await fetch('/text', {method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({text, stt_ms: 0})});
  const data = await res.json();
  inp.value = '';
  sbtn.disabled = false;
  document.getElementById('status').textContent = 'Pronto!';
  renderResult(data, 'Texto');
}
async function clearMem() {
  const res = await fetch('/clear_memory', {method: 'POST'});
  const data = await res.json();
  renderMems(data.memories, null);
}
fetch('/memories').then(r => r.json()).then(d => renderMems(d.memories, null));
</script>
</body>
</html>
"""


def run_web_ui(whisper_bin: str, whisper_model: str, llama_bin: str, qwen_model: str):
    state = {"proc": None, "wav": os.path.join(tempfile.gettempdir(), "vab_pc_web.wav")}

    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            pass

        def _send_json(self, obj):
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.end_headers()
            self.wfile.write(json.dumps(obj, ensure_ascii=False).encode("utf-8"))

        def do_GET(self):
            if self.path == "/memories":
                self._send_json({"memories": load_memories()})
                return
            if self.path == "/partial":
                txt = transcribe_live_snapshot(whisper_bin, state["wav"], whisper_model) if state["proc"] else ""
                self._send_json({"partial": txt})
                return
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(HTML_UI.encode("utf-8"))

        def do_POST(self):
            if self.path == "/start":
                stop_recording_process(state["proc"])
                state["proc"] = start_recording_process(state["wav"])
                self._send_json({"ok": True})
            elif self.path == "/stop":
                proc = state["proc"]
                state["proc"] = None
                stop_recording_process(proc)
                transcript, w_ms = transcribe_wav(whisper_bin, whisper_model, state["wav"])
                res = run_qwen_decision(llama_bin, qwen_model, transcript)
                res["transcript"] = transcript
                res["whisper_ms"] = w_ms
                self._send_json(res)
            elif self.path == "/text":
                length = int(self.headers.get("Content-Length", "0"))
                body = json.loads(self.rfile.read(length).decode("utf-8"))
                norm_t = normalize_colloquial_pt_times(body.get("text", ""))
                res = run_qwen_decision(llama_bin, qwen_model, norm_t)
                res["transcript"] = norm_t
                res["whisper_ms"] = int(body.get("stt_ms", 0))
                self._send_json(res)
            elif self.path == "/clear_memory":
                save_memories([])
                self._send_json({"memories": []})

    socketserver.TCPServer.allow_reuse_address = True
    port = 18765
    httpd = None
    for p in range(18765, 18790):
        try:
            httpd = socketserver.TCPServer(("127.0.0.1", p), Handler)
            port = p
            break
        except OSError:
            continue
    url = f"http://127.0.0.1:{port}"
    print(f"🌐 Painel VAB aberto em: {url}")
    threading.Timer(0.4, lambda: webbrowser.open(url)).start()
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass


def main():
    parser = argparse.ArgumentParser(description="Testador Completo VAB (Whisper + Qwen 1.5B + Memória Local)")
    parser.add_argument("--whisper-model", type=str, default=DEFAULT_WHISPER_MODEL)
    parser.add_argument("--qwen-model", type=str, default=None)
    args = parser.parse_args()

    whisper_bin = find_bin(WHISPER_CLI_CANDIDATES)
    llama_bin = find_bin(LLAMA_CLI_CANDIDATES)
    qwen_model = args.qwen_model or find_qwen_model()
    if not whisper_bin or not llama_bin or not qwen_model:
        print(f"❌ Binário/modelo ausente: whisper={whisper_bin}, llama={llama_bin}, qwen={qwen_model}")
        return
    run_web_ui(whisper_bin, args.whisper_model, llama_bin, qwen_model)


if __name__ == "__main__":
    main()
