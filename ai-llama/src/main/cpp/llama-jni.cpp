#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <clocale>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"

#define TAG "VAB_LlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
std::once_flag g_backend_once;
std::atomic<bool> g_cancel_requested{false};

struct JsonObjectBoundary {
    int depth = 0;
    bool quoted = false;
    bool escaped = false;

    size_t append(std::string &out, const char *piece, size_t length) {
        for (size_t i = 0; i < length; ++i) {
            const char ch = piece[i];
            if (quoted) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') quoted = false;
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == '{') {
                ++depth;
            } else if (ch == '}' && depth > 0 && --depth == 0) {
                out.append(piece, i + 1);
                return i + 1;
            }
        }
        out.append(piece, length);
        return 0;
    }
};

void ensure_backend_initialized() {
    std::call_once(g_backend_once, []() {
        std::setlocale(LC_NUMERIC, "C");
        llama_backend_init();
        LOGI("llama_backend_init completed");
    });
}

void batch_set_tokens(
        llama_batch_ext *batch,
        const llama_token *tokens,
        int32_t n_tokens,
        llama_pos pos_0,
        bool request_last_logits) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < n_tokens; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) {
            LOGE("llama_batch_ext_add_token overflow at i=%d (n_tokens=%d)", i, n_tokens);
            return;
        }
        const llama_pos pos = pos_0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    if (request_last_logits && n_tokens > 0) {
        llama_batch_ext_set_output_logits(batch, n_tokens - 1, true);
    }
}

std::string format_chat_prompt(
        const llama_model *model,
        const std::string &system_prompt,
        const std::string &user_prompt) {
    const char *tmpl = llama_model_chat_template(model, nullptr);
    llama_chat_message msgs[2] = {
        {"system", system_prompt.c_str()},
        {"user", user_prompt.c_str()}
    };

    if (tmpl != nullptr) {
        int32_t alloc_len = static_cast<int32_t>((system_prompt.size() + user_prompt.size()) * 2 + 256);
        std::vector<char> buf(static_cast<size_t>(alloc_len));
        int32_t res = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), alloc_len);
        if (res > alloc_len) {
            buf.resize(static_cast<size_t>(res + 32));
            res = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int32_t>(buf.size()));
        }
        if (res > 0) {
            return std::string(buf.data(), static_cast<size_t>(res));
        }
    }

    // Fallback ChatML padrão da família Qwen
    return "<|im_start|>system\n" + system_prompt + "<|im_end|>\n"
           "<|im_start|>user\n" + user_prompt + "<|im_end|>\n"
           "<|im_start|>assistant\n";
}

std::vector<llama_token> tokenize_str(
        const llama_vocab *vocab,
        const std::string &text,
        bool add_special,
        bool parse_special) {
    const int32_t n = -llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()), nullptr, 0, add_special, parse_special);
    if (n <= 0) {
        return {};
    }
    std::vector<llama_token> out(static_cast<size_t>(n));
    if (llama_tokenize(
            vocab, text.c_str(), static_cast<int32_t>(text.size()),
            out.data(), n, add_special, parse_special) < 0) {
        return {};
    }
    return out;
}

bool feed_tokens_kv(
        llama_context *ctx,
        llama_batch_ext *batch,
        const std::vector<llama_token> &tokens,
        int32_t &n_pos,
        int32_t n_ctx_limit,
        int32_t max_batch) {
    size_t i = 0;
    while (i < tokens.size()) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            return false;
        }
        const int32_t remaining_ctx = n_ctx_limit - n_pos;
        if (remaining_ctx <= 0) {
            return false;
        }
        const int32_t chunk = std::min<int32_t>(
            remaining_ctx,
            std::min<int32_t>(max_batch, static_cast<int32_t>(tokens.size() - i)));
        const bool is_last = (i + static_cast<size_t>(chunk) == tokens.size());
        batch_set_tokens(batch, tokens.data() + i, chunk, n_pos, is_last);
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            return false;
        }
        n_pos += chunk;
        i += static_cast<size_t>(chunk);
    }
    return true;
}

void emit_partial_callback(
        JNIEnv *env,
        jobject streamCallback,
        jmethodID onPartialMethod,
        const std::string &payload) {
    if (streamCallback == nullptr || onPartialMethod == nullptr || payload.empty()) {
        return;
    }
    const jsize outLen = static_cast<jsize>(payload.size());
    jbyteArray arr = env->NewByteArray(outLen);
    if (arr != nullptr) {
        env->SetByteArrayRegion(arr, 0, outLen, reinterpret_cast<const jbyte *>(payload.data()));
        env->CallVoidMethod(streamCallback, onPartialMethod, arr);
        env->DeleteLocalRef(arr);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }
}
} // namespace

extern "C"
JNIEXPORT jlong JNICALL
Java_com_aragao_vab_llama_LlamaJni_nativeLoadModel(
        JNIEnv *env,
        jobject /* thiz */,
        jstring jModelPath) {
    ensure_backend_initialized();

    const char *model_path = env->GetStringUTFChars(jModelPath, nullptr);
    if (!model_path) {
        return 0L;
    }

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    // Memory-mapped + leitura sob demanda: evita picos de RAM anônima e protege outros apps abertos
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    mparams.lazy_mode = LLAMA_LAZY_MODE_ON;

    LOGI("Loading GGUF model from %s", model_path);
    llama_model *model = llama_model_load_from_file(model_path, mparams);
    env->ReleaseStringUTFChars(jModelPath, model_path);

    if (!model) {
        LOGE("Failed to load GGUF model");
        return 0L;
    }
    return reinterpret_cast<jlong>(model);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_aragao_vab_llama_LlamaJni_nativeRequestCancel(
        JNIEnv * /* env */,
        jobject /* thiz */) {
    g_cancel_requested.store(true, std::memory_order_relaxed);
    LOGI("Cancellation requested for active SLM inference");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_aragao_vab_llama_LlamaJni_nativeGenerateConstrainedJson(
        JNIEnv *env,
        jobject /* thiz */,
        jlong modelPtr,
        jstring jSystemPrompt,
        jstring jUserPrompt,
        jstring jGrammar,
        jint maxTokens,
        jfloat temperature,
        jint nThreads,
        jobject streamCallback) {
    std::setlocale(LC_NUMERIC, "C");
    g_cancel_requested.store(false, std::memory_order_relaxed);
    auto *model = reinterpret_cast<llama_model *>(modelPtr);
    if (!model) {
        return env->NewStringUTF("");
    }

    const char *c_sys = env->GetStringUTFChars(jSystemPrompt, nullptr);
    const char *c_usr = env->GetStringUTFChars(jUserPrompt, nullptr);
    const char *c_gbnf = env->GetStringUTFChars(jGrammar, nullptr);

    std::string sys_str = c_sys ? c_sys : "";
    std::string usr_str = c_usr ? c_usr : "";
    std::string gbnf_str = c_gbnf ? c_gbnf : "";

    if (c_sys) env->ReleaseStringUTFChars(jSystemPrompt, c_sys);
    if (c_usr) env->ReleaseStringUTFChars(jUserPrompt, c_usr);
    if (c_gbnf) env->ReleaseStringUTFChars(jGrammar, c_gbnf);

    const char *tmpl = llama_model_chat_template(model, nullptr);
    const bool is_thinking_model = (tmpl != nullptr && std::strstr(tmpl, "<think>") != nullptr) && !gbnf_str.empty();
    std::string prompt = format_chat_prompt(model, sys_str, usr_str);
    if (is_thinking_model && prompt.find("<think>") == std::string::npos) {
        prompt += "<think>\nRaciocínio: ";
    } else if (is_thinking_model) {
        prompt += "Raciocínio: ";
    }
    const llama_vocab *vocab = llama_model_get_vocab(model);

    std::vector<llama_token> prompt_tokens = tokenize_str(vocab, prompt, true, true);
    if (prompt_tokens.empty()) {
        LOGE("Failed to tokenize prompt");
        return env->NewStringUTF("");
    }
    const int32_t n_prompt = static_cast<int32_t>(prompt_tokens.size());

    const int32_t n_predict = std::max(32, std::min(static_cast<int32_t>(maxTokens), 1024));
    const int32_t think_budget = is_thinking_model ? 260 : 0;
    // Modo gentil em segundo plano (2-3 threads) para rodar 3B devagar sem engasgar a UI nem matar outros apps
    const int32_t threads = std::max(1, std::min(static_cast<int32_t>(nThreads), 3));

    // Keep the whole current request and reserve space for both generation phases.
    constexpr int32_t max_prompt_tokens = 3072;
    if (n_prompt > max_prompt_tokens) {
        LOGE("Prompt exceeds inference budget: %d > %d tokens", n_prompt, max_prompt_tokens);
        return env->NewStringUTF("__VAB_ERROR__:PROMPT_TOO_LONG");
    }

    // Batch compacto + KV cache Q8_0 com Flash Attention reduzem pela metade o pico de RAM do modelo 3B
    const int32_t max_batch = std::min(128, n_prompt);
    const int32_t required_ctx = n_prompt + think_budget + n_predict + 32;
    const int32_t padded_ctx = ((required_ctx + 255) / 256) * 256;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(padded_ctx);
    cparams.abort_callback = [](void *) { return g_cancel_requested.load(std::memory_order_relaxed); };
    cparams.n_batch = static_cast<uint32_t>(max_batch);
    cparams.n_ubatch = static_cast<uint32_t>(std::min(64, max_batch));
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cparams.type_k = GGML_TYPE_Q8_0;
    cparams.type_v = GGML_TYPE_Q8_0;
    cparams.no_perf = true;

    LOGI("Context init: n_prompt=%d (raw=%d) think_budget=%d n_predict=%d n_ctx=%u threads=%d is_thinking=%d",
         n_prompt, n_prompt, think_budget, n_predict, cparams.n_ctx, threads, is_thinking_model ? 1 : 0);

    llama_context *ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        LOGE("Failed to init llama_context");
        return env->NewStringUTF("");
    }

    llama_batch_ext *batch = llama_batch_ext_init(ctx);
    const int32_t ctx_limit = static_cast<int32_t>(cparams.n_ctx);

    jmethodID onPartialMethod = nullptr;
    if (streamCallback != nullptr) {
        jclass cbCls = env->GetObjectClass(streamCallback);
        if (cbCls != nullptr) {
            onPartialMethod = env->GetMethodID(cbCls, "onPartialBytes", "([B)V");
            env->DeleteLocalRef(cbCls);
        }
    }

    int32_t n_pos = 0;
    emit_partial_callback(env, streamCallback, onPartialMethod, "__VAB_STAGE__:PREFILL");
    bool ok = feed_tokens_kv(ctx, batch, prompt_tokens, n_pos, ctx_limit, max_batch);
    bool was_cancelled = g_cancel_requested.load(std::memory_order_relaxed);

    std::string think_out;
    std::string json_out;
    think_out.reserve(512);
    json_out.reserve(512);

    // Fase 1: Thinking livre (<think>...</think>) sem trava GBNF para modelos reasoning (Qwen3)
    if (ok && !was_cancelled && is_thinking_model) {
        emit_partial_callback(env, streamCallback, onPartialMethod, "__VAB_STAGE__:THINK");
        const auto close_toks = tokenize_str(vocab, "</think>", false, true);
        const llama_token close_think_tok = close_toks.empty() ? LLAMA_TOKEN_NULL : close_toks[0];

        auto think_sp = llama_sampler_chain_default_params();
        llama_sampler *think_smpl = llama_sampler_chain_init(think_sp);
        llama_sampler_chain_add(think_smpl, llama_sampler_init_top_k(20));
        llama_sampler_chain_add(think_smpl, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(think_smpl, llama_sampler_init_temp(0.55f));
        llama_sampler_chain_add(think_smpl, llama_sampler_init_dist(42));

        bool closed_think = false;
        for (int32_t step = 0; step < think_budget; ++step) {
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                was_cancelled = true;
                break;
            }
            if (n_pos + 16 >= ctx_limit) {
                break;
            }
            const llama_token token_id = llama_sampler_sample(think_smpl, ctx, -1);
            if (llama_vocab_is_eog(vocab, token_id)) {
                break;
            }
            if (close_think_tok != LLAMA_TOKEN_NULL && token_id == close_think_tok) {
                closed_think = true;
                std::vector<llama_token> close_seq = {token_id};
                const auto nl_toks = tokenize_str(vocab, "\n\n", false, false);
                close_seq.insert(close_seq.end(), nl_toks.begin(), nl_toks.end());
                ok = feed_tokens_kv(ctx, batch, close_seq, n_pos, ctx_limit, max_batch);
                break;
            }

            char piece[256];
            const int32_t piece_len = llama_token_to_piece(vocab, token_id, piece, sizeof(piece), 0, false);
            if (piece_len > 0) {
                think_out.append(piece, static_cast<size_t>(piece_len));
                if (step % 2 == 0) {
                    emit_partial_callback(env, streamCallback, onPartialMethod, "<think>\n" + think_out);
                }
            }

            batch_set_tokens(batch, &token_id, 1, n_pos, true);
            if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                ok = false;
                break;
            }
            n_pos += 1;
        }

        if (ok && !was_cancelled && !closed_think) {
            const auto force_close = tokenize_str(vocab, "\n</think>\n\n", false, true);
            ok = feed_tokens_kv(ctx, batch, force_close, n_pos, ctx_limit, max_batch);
        }
        llama_sampler_free(think_smpl);
        was_cancelled = was_cancelled || g_cancel_requested.load(std::memory_order_relaxed);
    }

    // Fase 2: JSON estrito travado em GBNF usando o mesmo KV cache após </think>
    if (ok && !was_cancelled) {
        emit_partial_callback(env, streamCallback, onPartialMethod, "__VAB_STAGE__:JSON");
        auto sparams = llama_sampler_chain_default_params();
        llama_sampler *smpl = llama_sampler_chain_init(sparams);
        bool constrained = false;
        JsonObjectBoundary json_boundary;

        if (!gbnf_str.empty()) {
            llama_sampler *grammar_smpl = llama_sampler_init_grammar(vocab, gbnf_str.c_str(), "root");
            if (grammar_smpl != nullptr) {
                llama_sampler_chain_add(smpl, grammar_smpl);
                constrained = true;
            } else {
                LOGE("Failed to parse GBNF grammar! Falling back without grammar.");
            }
        }

        // Freio anti-repetição (mesmo padrão do Ollama) para evitar loops de tarefas repetidas em modelos 0.5B
        llama_sampler_chain_add(
            smpl,
            llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab),
                64,
                1.15f,
                0.0f,
                0.0f
            )
        );

        if (temperature <= 0.01f) {
            llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
            llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
            llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(smpl, llama_sampler_init_dist(42));
        }

        for (int32_t step = 0; step < n_predict; ++step) {
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                was_cancelled = true;
                break;
            }
            const llama_token token_id = llama_sampler_sample(smpl, ctx, -1);
            if (llama_vocab_is_eog(vocab, token_id)) {
                break;
            }

            char piece[256];
            const int32_t piece_len = llama_token_to_piece(vocab, token_id, piece, sizeof(piece), 0, false);
            if (piece_len > 0) {
                const auto length = static_cast<size_t>(piece_len);
                const bool complete = constrained && json_boundary.append(json_out, piece, length) > 0;
                if (!constrained) json_out.append(piece, length);
                if (step % 2 == 0 || complete) {
                    const std::string stream_payload = is_thinking_model
                        ? ("<think>\n" + think_out + "\n</think>\n" + json_out)
                        : json_out;
                    emit_partial_callback(env, streamCallback, onPartialMethod, stream_payload);
                }
                if (complete) break;
            }

            if (step + 1 >= n_predict || n_pos + 1 >= ctx_limit) {
                break;
            }

            batch_set_tokens(batch, &token_id, 1, n_pos, true);
            if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                break;
            }
            n_pos += 1;
        }
        llama_sampler_free(smpl);
    }

    std::string final_out;
    if (!was_cancelled && !json_out.empty()) {
        final_out = is_thinking_model && !think_out.empty()
            ? ("<think>\n" + think_out + "\n</think>\n" + json_out)
            : json_out;
    }

    LOGI("Generation finished: cancelled=%d think_bytes=%zu json_bytes=%zu",
         was_cancelled ? 1 : 0, think_out.size(), json_out.size());

    llama_batch_ext_free(batch);
    llama_free(ctx);

    return env->NewStringUTF(final_out.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_aragao_vab_llama_LlamaJni_nativeFreeModel(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong modelPtr) {
    auto *model = reinterpret_cast<llama_model *>(modelPtr);
    if (model) {
        LOGI("Freeing GGUF model");
        llama_model_free(model);
    }
}
