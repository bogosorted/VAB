#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 4 || ( $1 != baseline && $1 != candidate ) ]]; then
    echo "Usage: $0 baseline|candidate MODEL.gguf LLAMA_BINARY_DIR OUTPUT_DIR" >&2
    exit 2
fi

repo="$(cd "$(dirname "$0")/../.." && pwd)"
variant="$1"
model="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
llama="$(cd "$3" && pwd)"
mkdir -p "$4"
out="$(cd "$4" && pwd)/$variant"
mkdir -p "$out/src" "$out/jni/android"
cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
java="${JAVA_HOME:?Set JAVA_HOME to a JDK 17 installation}/bin/java"
kotlin=2.0.21
source_path=app/src/main/java/com/aragao/vab/core
native_path=ai-llama/src/main/cpp/llama-jni.cpp

jar() {
    find "$cache/$1/$2/$3" -name "$2-$3.jar" -print -quit
}

stdlib="$(jar org.jetbrains.kotlin kotlin-stdlib "$kotlin")"
coroutines="$(jar org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.9.0)"
annotations="$(jar org.jetbrains annotations 23.0.0)"
serialization_core="$(jar org.jetbrains.kotlinx kotlinx-serialization-core-jvm 1.7.3)"
serialization_json="$(jar org.jetbrains.kotlinx kotlinx-serialization-json-jvm 1.7.3)"
plugin="$(jar org.jetbrains.kotlin kotlin-serialization-compiler-plugin-embeddable "$kotlin")"
runtime="$stdlib:$coroutines:$serialization_core:$serialization_json:$annotations"
compiler="$runtime:$(jar org.jetbrains.kotlin kotlin-compiler-embeddable "$kotlin"):$(jar org.jetbrains.kotlin kotlin-script-runtime "$kotlin"):$(jar org.jetbrains.kotlin kotlin-reflect 1.6.10):$(jar org.jetbrains.intellij.deps trove4j 1.0.20200330)"

cd "$repo"
fixture="${VAB_BENCH_FIXTURE:-scripts/benchmarks/task-memory-cases.json}"
cp "$source_path/ai/TaskDecision.kt" "$out/src/TaskDecision.kt"
sources=(
    ai/PromptBuilder.kt
    ai/GbnfGrammarBuilder.kt
    markdown/MarkdownModels.kt
    markdown/MarkdownParser.kt
    markdown/BoardPatchEngine.kt
)
if [[ "$variant" == baseline ]]; then
    for file in "${sources[@]}"; do
        git show "${VAB_BENCH_BASE_REF:-25ccac0}:$source_path/$file" > "$out/src/${file##*/}"
    done
    git show "${VAB_BENCH_BASE_REF:-25ccac0}:$native_path" > "$out/src/llama-jni.cpp"
    cat > "$out/src/TaskInferenceInput.kt" <<'BASELINE'
package com.aragao.vab.core.ai

import com.aragao.vab.core.markdown.BoardPatchEngine
import com.aragao.vab.core.markdown.DecisionPayload
import com.aragao.vab.core.markdown.MarkdownBoard
import com.aragao.vab.core.markdown.PatchOutcome
import com.aragao.vab.core.markdown.SectionRuleConfig
import java.time.LocalDate
import java.time.LocalTime

internal data class TaskInferenceInput(val system: String, val user: String, val grammar: String) {
    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun resolveDecision(
            input: String, board: MarkdownBoard, sections: List<SectionRuleConfig>,
            today: LocalDate, payload: DecisionPayload, history: List<String>
        ): TaskDecision = TaskDecision(BoardPatchEngine.rescueFalseInvalidIfNeeded(input, payload, sections, today))

        fun applyDecision(
            board: MarkdownBoard, plan: TaskDecision, sections: List<SectionRuleConfig>,
            input: String, today: LocalDate, now: LocalTime
        ): PatchOutcome = BoardPatchEngine.applyDecision(board, plan.payload, sections, input, today, now)

        @Suppress("UNUSED_PARAMETER")
        fun prepare(
            input: String, board: MarkdownBoard, sections: List<SectionRuleConfig>,
            personal: String, memories: List<String>, history: List<String>, today: LocalDate, now: LocalTime
        ): TaskInferenceInput {
            val ids = if (PromptBuilder.isExistingTicketEditOrCompleteIntent(input)) {
                board.openTicketsWithSection().map { it.second.id }
            } else emptyList()
            return TaskInferenceInput(
                PromptBuilder.buildSystemPrompt(sections, personal, today, now, memories),
                PromptBuilder.buildUserPrompt(BoardPatchEngine.stripCancelledSelfCorrection(input), board),
                GbnfGrammarBuilder.build(sections.map { it.name }, ids)
            )
        }
    }
}
BASELINE
else
    for file in "${sources[@]}" ai/TaskInferenceInput.kt ai/TaskMemory.kt; do
        cp "$source_path/$file" "$out/src/${file##*/}"
    done
    cp "$native_path" "$out/src/llama-jni.cpp"
fi

cat > "$out/jni/android/log.h" <<'HEADER'
#pragma once
#include <cstdarg>
#include <cstdio>
#define ANDROID_LOG_INFO 4
#define ANDROID_LOG_ERROR 6
inline int __android_log_print(int, const char * tag, const char * fmt, ...) {
    va_list args;
    va_start(args, fmt);
    std::fprintf(stderr, "%s: ", tag);
    const int count = std::vfprintf(stderr, fmt, args);
    std::fputc('\n', stderr);
    va_end(args);
    return count;
}
HEADER

# Force the same CPU path as Android even when the host llama library includes Metal.
python3 - "$out/src/llama-jni.cpp" <<'PY'
import pathlib
import sys
path = pathlib.Path(sys.argv[1])
source = path.read_text()
anchor = 'mparams.n_gpu_layers = 0;'
assert source.count(anchor) == 1
path.write_text(source.replace(anchor, anchor + '\n    static ggml_backend_dev_t cpu_only[] = {nullptr};\n    mparams.devices = cpu_only;'))
PY
case "$(uname -s)" in
    Darwin) platform=darwin; library=libvab_llama.dylib; flags=(-dynamiclib) ;;
    Linux) platform=linux; library=libvab_llama.so; flags=(-shared -fPIC) ;;
    *) echo "Supported hosts are macOS and Linux." >&2; exit 2 ;;
esac
llama_src="${VAB_LLAMA_SOURCE:-$repo/third_party/llama.cpp}"
"${CXX:-c++}" -std=c++17 -O2 "${flags[@]}" -I"$out/jni" -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$platform" \
    -I"$llama_src/include" -I"$llama_src/ggml/include" "$out/src/llama-jni.cpp" \
    -L"$llama" -Wl,-rpath,"$llama" -lllama -o "$out/$library"

"$java" -cp "$compiler" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 17 -classpath "$runtime" -Xplugin="$plugin" -d "$out/bench.jar" \
    "$out"/src/*.kt ai-llama/src/main/java/com/aragao/vab/llama/LlamaEngine.kt scripts/benchmarks/TaskMemoryBenchmark.kt

"$java" -XX:ActiveProcessorCount=4 -Djava.library.path="$out" -cp "$out/bench.jar:$runtime" \
    com.aragao.vab.benchmark.TaskMemoryBenchmarkKt "$model" "$fixture" "$out/results.jsonl" \
    > "$out/stdout.log" 2> "$out/inference.log"

echo "Results: $out/results.jsonl"
