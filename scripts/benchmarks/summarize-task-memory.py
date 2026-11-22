#!/usr/bin/env python3
import argparse
import json
import re
from collections import Counter
from pathlib import Path
from statistics import median


def read_run(folder):
    scores = {}
    for line in (folder / "results.jsonl").read_text().splitlines():
        case = json.loads(line)
        if case["id"] in scores:
            raise ValueError(f"Duplicate benchmark case {case['id']}")
        scores[case["id"]] = case

    memory = {}
    log = (folder / "inference.log").read_text()
    for event in re.split(r"^VAB_BENCH_CASE ", log, flags=re.MULTILINE)[1:]:
        case_id = event.splitlines()[0]
        context = re.search(r"n_prompt=(\d+) \(raw=(\d+)\).*?n_ctx=(\d+)", event)
        kv = re.search(r"CPU KV buffer size\s*=\s*([\d.]+) MiB", event)
        compute = re.findall(r"sched_reserve:\s+CPU compute buffer size\s*=\s*([\d.]+) MiB", event)
        if context and kv and compute:
            memory[case_id] = (
                *map(int, context.groups()),
                float(kv[1]),
                max(map(float, compute))
            )
    return scores, memory


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("results", type=Path, help="Folder containing baseline/ and candidate/")
    args = parser.parse_args()
    before, before_memory = read_run(args.results / "baseline")
    after, after_memory = read_run(args.results / "candidate")
    if not before or before.keys() != after.keys():
        parser.error("Baseline and candidate must finish the same benchmark cases")

    print("VAB task-memory benchmark")
    print("Qwen3-1.7B-Q4_K_M, llama.cpp b12530, host CPU, 4 inference threads")
    print("Scores require all expected board changes and zero unexpected changes.")
    print("Memory is allocated KV + compute buffers reported by llama.cpp in MiB.")
    print("Whole-process and Android peak RAM were not measured.")
    print()
    categories = Counter(case["category"] for case in before.values())
    for category, count in (*categories.items(), ("all", len(before))):
        passes = [
            sum(case["passed"] for case in run.values() if category in ("all", case["category"]))
            for run in (before, after)
        ]
        print(f"{category:14} {passes[0]}/{count} -> {passes[1]}/{count} correct")

    paired = before_memory.keys() & after_memory.keys() & before.keys()
    old = [before_memory[case_id] for case_id in paired]
    new = [after_memory[case_id] for case_id in paired]
    if paired:
        old_total = [kv + compute for _, _, _, kv, compute in old]
        new_total = [kv + compute for _, _, _, kv, compute in new]
        print(f"\nAllocated buffer comparison on {len(paired)}/{len(before)} identical cases")
        print(f"Median prompt tokens: {median([r[0] for r in old]):g} -> {median([r[0] for r in new]):g}")
        print(f"Median KV + compute: {median(old_total):.1f} -> {median(new_total):.1f} MiB")
        print(f"Largest KV + compute: {max(old_total):.1f} -> {max(new_total):.1f} MiB")
        print(f"Prompts truncated: {sum(r[0] < r[1] for r in old)} -> {sum(r[0] < r[1] for r in new)}")

    print("\nCase               Baseline Candidate  Tokens         KV + compute (MiB)")
    for case_id, original in before.items():
        baseline = before_memory.get(case_id)
        candidate = after_memory.get(case_id)
        token_pair = f"{baseline[0]} -> {candidate[0]}" if baseline and candidate else "n/a"
        allocation = f"{sum(baseline[3:]):.1f} -> {sum(candidate[3:]):.1f}" if baseline and candidate else "n/a"
        updated = after[case_id]
        print(f"{case_id:18} {'PASS' if original['passed'] else 'FAIL':8} {'PASS' if updated['passed'] else 'FAIL':10} {token_pair:14} {allocation}")
        if not updated["passed"]:
            obtained = [
                f"{c['action']} {c['ticket']['title']} [{c['section']}] {c['ticket'].get('deadline', '')} {c['ticket'].get('time', '')}".strip()
                for c in updated["changes"]
            ]
            print("  Candidate result: " + (" | ".join(obtained) or "no board changes"))
            if updated.get("error"):
                print(f"  Error: {updated['error'][:180]}")


if __name__ == "__main__":
    main()
