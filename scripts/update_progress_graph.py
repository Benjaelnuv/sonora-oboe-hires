#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Manage the live DAG progress graph (docs/progress-graph.json and docs/PROGRESS_GRAPH.md)."""

import argparse
import datetime
import json
import pathlib
import sys
from typing import Any, Dict, List

ROOT = pathlib.Path(__file__).resolve().parent.parent
GRAPH_JSON = ROOT / "docs" / "progress-graph.json"
GRAPH_MD = ROOT / "docs" / "PROGRESS_GRAPH.md"


def now_iso() -> str:
    return datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat()


def default_graph() -> Dict[str, Any]:
    ts = now_iso()
    return {
        "project": "SonoraOboe",
        "license": "MIT",
        "mode": "100% Local-First",
        "updated_at": ts,
        "nodes": [
            {
                "id": "N0_INIT",
                "label": "N0: Init MIT, Gradle y Grafo",
                "phase": "Bootstrap",
                "owner": "Agent",
                "model_tier": "executor",
                "age_range": "N/A",
                "status": "in_progress",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "LICENSE MIT, docs open-source, Gradle + Prefab Oboe, scripts offline.",
                "updated_at": ts,
            },
            {
                "id": "N1_OBOE_CPP",
                "label": "N1: Motor C++17 Google Oboe",
                "phase": "Native",
                "owner": "Agent",
                "model_tier": "executor",
                "age_range": "N/A",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "OboeAudioEngine, LockFreeRingBuffer, HiResDspProcessor, SpectrogramAnalyzer, JNI.",
                "updated_at": ts,
            },
            {
                "id": "N2_KOTLIN_CORE",
                "label": "N2: Nucleo Kotlin Puro",
                "phase": "Core",
                "owner": "Agent",
                "model_tier": "executor",
                "age_range": "N/A",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "0 imports android.*; FLAC/WAV/MP3, LRC/ELRC, FFT/STFT, YT Music, Player, M3U8, MIT.",
                "updated_at": ts,
            },
            {
                "id": "N3_ANDROID_UI",
                "label": "N3: UI Nativa Android SDK 35",
                "phase": "Android UI",
                "owner": "Agent",
                "model_tier": "executor",
                "age_range": "N/A",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "MainActivity, SyncedLyricsView, SpectrogramCanvasView, Service, AudioPlaybackCapture.",
                "updated_at": ts,
            },
            {
                "id": "N4_BUILD_VERIFY",
                "label": "N4: Compilacion Offline y Base",
                "phase": "Build",
                "owner": "Agent",
                "model_tier": "executor",
                "age_range": "N/A",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "aapt2 + K2JVMCompiler + CoreBaselineTest + CTest C++17.",
                "updated_at": ts,
            },
            {
                "id": "N5_NEON_ORCHESTRATOR",
                "label": "N5: Agente Neon QA Lead",
                "phase": "QA Orchestration",
                "owner": "neon-qa-lead",
                "model_tier": "Neon (pro)",
                "age_range": "18-45",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Orquesta 5 subagentes Helium en paralelo cubriendo usuarios de 18 a 45 anos.",
                "updated_at": ts,
            },
            {
                "id": "N6_HELIUM_1",
                "label": "N6.1: Helium 1 (Mateo, 19a)",
                "phase": "QA Persona",
                "owner": "helium-persona-tester-1",
                "model_tier": "Helium (flash)",
                "age_range": "18-22",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "UX movil, letras desplazables LRC/ELRC, tap-to-seek, cola y shuffle.",
                "updated_at": ts,
            },
            {
                "id": "N6_HELIUM_2",
                "label": "N6.2: Helium 2 (Valentina, 25a)",
                "phase": "QA Persona",
                "owner": "helium-persona-tester-2",
                "model_tier": "Helium (flash)",
                "age_range": "23-28",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Espectrogramas FFT/STFT, autenticidad vs fake Hi-Res y comparacion YouTube Music.",
                "updated_at": ts,
            },
            {
                "id": "N6_HELIUM_3",
                "label": "N6.3: Helium 3 (Diego, 31a)",
                "phase": "QA Persona",
                "owner": "helium-persona-tester-3",
                "model_tier": "Helium (flash)",
                "age_range": "29-34",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Audiofilo Hi-Res, DAC USB, Oboe Exclusive/Shared, Bit-Perfect, EQ y XRuns.",
                "updated_at": ts,
            },
            {
                "id": "N6_HELIUM_4",
                "label": "N6.4: Helium 4 (Camila, 38a)",
                "phase": "QA Persona",
                "owner": "helium-persona-tester-4",
                "model_tier": "Helium (flash)",
                "age_range": "35-40",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Estandares MIT, SPDX, privacidad local estricta, M3U8 seguro y resiliencia.",
                "updated_at": ts,
            },
            {
                "id": "N6_HELIUM_5",
                "label": "N6.5: Helium 5 (Roberto, 44a)",
                "phase": "QA Persona",
                "owner": "helium-persona-tester-5",
                "model_tier": "Helium (flash)",
                "age_range": "41-45",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Accesibilidad (14-32sp, alto contraste), offset letras, sleep timer y Loop A-B.",
                "updated_at": ts,
            },
            {
                "id": "N7_NEON_CONSOLIDATION",
                "label": "N7: Consolidacion Neon",
                "phase": "QA Merge",
                "owner": "neon-qa-lead",
                "model_tier": "Neon (pro)",
                "age_range": "18-45",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Correccion de bugs, fusion de pruebas, UNIT_TEST_REPORT.md y corrida verde.",
                "updated_at": ts,
            },
            {
                "id": "N8_FINAL_VERIFICATION",
                "label": "N8: Verificacion Final y Artefactos",
                "phase": "Release",
                "owner": "Agent",
                "model_tier": "executor",
                "age_range": "18-45",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Corrida limpia final, progress_graph.md y dashboard HTML interactivo.",
                "updated_at": ts,
            },
            {
                "id": "N9_RELEASE_APK",
                "label": "N9: Compilacion APK Release beta 1.0",
                "phase": "Release APK",
                "owner": "Agent",
                "model_tier": "executor",
                "age_range": "18-45",
                "status": "pending",
                "tests_passed": 0,
                "tests_failed": 0,
                "notes": "Empaquetado, zipalign, firma release v1/v2/v3 y verificacion de releases/beta 1.0.apk.",
                "updated_at": ts,
            },
        ],
        "edges": [
            ["N0_INIT", "N1_OBOE_CPP"],
            ["N0_INIT", "N2_KOTLIN_CORE"],
            ["N1_OBOE_CPP", "N3_ANDROID_UI"],
            ["N2_KOTLIN_CORE", "N3_ANDROID_UI"],
            ["N3_ANDROID_UI", "N4_BUILD_VERIFY"],
            ["N4_BUILD_VERIFY", "N5_NEON_ORCHESTRATOR"],
            ["N5_NEON_ORCHESTRATOR", "N6_HELIUM_1"],
            ["N5_NEON_ORCHESTRATOR", "N6_HELIUM_2"],
            ["N5_NEON_ORCHESTRATOR", "N6_HELIUM_3"],
            ["N5_NEON_ORCHESTRATOR", "N6_HELIUM_4"],
            ["N5_NEON_ORCHESTRATOR", "N6_HELIUM_5"],
            ["N6_HELIUM_1", "N7_NEON_CONSOLIDATION"],
            ["N6_HELIUM_2", "N7_NEON_CONSOLIDATION"],
            ["N6_HELIUM_3", "N7_NEON_CONSOLIDATION"],
            ["N6_HELIUM_4", "N7_NEON_CONSOLIDATION"],
            ["N6_HELIUM_5", "N7_NEON_CONSOLIDATION"],
            ["N7_NEON_CONSOLIDATION", "N8_FINAL_VERIFICATION"],
            ["N8_FINAL_VERIFICATION", "N9_RELEASE_APK"],
        ],
    }


def load_graph() -> Dict[str, Any]:
    if not GRAPH_JSON.exists():
        return default_graph()
    with GRAPH_JSON.open("r", encoding="utf-8") as f:
        return json.load(f)


def save_graph(data: Dict[str, Any]) -> None:
    data["updated_at"] = now_iso()
    GRAPH_JSON.parent.mkdir(parents=True, exist_ok=True)
    with GRAPH_JSON.open("w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
    render_markdown(data)


def status_emoji(status: str) -> str:
    return {
        "done": "DONE",
        "in_progress": "IN_PROGRESS",
        "pending": "PENDING",
        "failed": "FAILED",
        "blocked": "BLOCKED",
    }.get(status, status.upper())


def sanitize_label(text: str) -> str:
    return text.replace('"', "'").replace("<", "").replace(">", "")


def render_markdown(data: Dict[str, Any]) -> None:
    nodes: List[Dict[str, Any]] = data.get("nodes", [])
    edges: List[List[str]] = data.get("edges", [])

    done_count = sum(1 for n in nodes if n.get("status") == "done")
    total_count = len(nodes)
    total_passed = sum(int(n.get("tests_passed", 0)) for n in nodes)
    total_failed = sum(int(n.get("tests_failed", 0)) for n in nodes)

    lines: List[str] = [
        "# Grafo de Progreso — SonoraOboe",
        "",
        f"- **Actualizado (UTC):** `{data.get('updated_at', '')}`",
        f"- **Licencia:** `{data.get('license', 'MIT')}` · **Modo:** `{data.get('mode', '100% Local-First')}`",
        f"- **Nodos completados:** `{done_count} / {total_count}`",
        f"- **Pruebas unitarias acumuladas (por nodo):** `{total_passed}` aprobadas · `{total_failed}` fallidas",
        "",
        "```mermaid",
        "flowchart TD",
    ]

    for n in nodes:
        nid = n["id"]
        label = sanitize_label(n["label"])
        st = status_emoji(n.get("status", "pending"))
        age = sanitize_label(str(n.get("age_range", "N/A")))
        tp = int(n.get("tests_passed", 0))
        tf = int(n.get("tests_failed", 0))
        extra = f" | {tp} OK / {tf} ERR" if (tp > 0 or tf > 0) else ""
        if age != "N/A":
            node_text = f"{label} ({age}a) [{st}{extra}]"
        else:
            node_text = f"{label} [{st}{extra}]"
        lines.append(f'    {nid}["{node_text}"]')

    lines.append("")
    for src, dst in edges:
        lines.append(f"    {src} --> {dst}")

    lines.extend([
        "",
        "    classDef done fill:#14532d,stroke:#22c55e,color:#f0fdf4,stroke-width:2px;",
        "    classDef in_progress fill:#1e3a8a,stroke:#60a5fa,color:#eff6ff,stroke-width:2px;",
        "    classDef pending fill:#1f2937,stroke:#6b7280,color:#e5e7eb,stroke-width:1px;",
        "    classDef failed fill:#7f1d1d,stroke:#ef4444,color:#fef2f2,stroke-width:2px;",
        "    classDef blocked fill:#78350f,stroke:#f59e0b,color:#fffbeb,stroke-width:2px;",
    ])

    for n in nodes:
        st = n.get("status", "pending")
        if st not in ("done", "in_progress", "pending", "failed", "blocked"):
            st = "pending"
        lines.append(f"    class {n['id']} {st};")

    lines.extend([
        "```",
        "",
        "## Detalle de Nodos",
        "",
        "| Nodo | Fase | Responsable | Tier | Edad | Estado | Pruebas OK | Fallos | Notas |",
        "| --- | --- | --- | --- | --- | --- | ---: | ---: | --- |",
    ])

    for n in nodes:
        notes = str(n.get("notes", "")).replace("|", "/")
        lines.append(
            f"| `{n['id']}` | {n.get('phase','')} | `{n.get('owner','')}` | "
            f"{n.get('model_tier','')} | {n.get('age_range','N/A')} | "
            f"`{n.get('status','pending')}` | {int(n.get('tests_passed', 0))} | "
            f"{int(n.get('tests_failed', 0))} | {notes} |"
        )

    lines.append("")
    GRAPH_MD.parent.mkdir(parents=True, exist_ok=True)
    GRAPH_MD.write_text("\n".join(lines), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description="Update SonoraOboe progress graph.")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("init", help="Initialize progress-graph.json and PROGRESS_GRAPH.md")
    sub.add_parser("render", help="Regenerate PROGRESS_GRAPH.md from progress-graph.json")

    upd = sub.add_parser("update", help="Update a single node")
    upd.add_argument("--node", required=True)
    upd.add_argument("--status", choices=["pending", "in_progress", "done", "failed", "blocked"])
    upd.add_argument("--passed", type=int)
    upd.add_argument("--failed", type=int)
    upd.add_argument("--notes")
    upd.add_argument("--owner")

    merge = sub.add_parser("merge", help="Merge node fragment JSON files into graph")
    merge.add_argument("files", nargs="+")

    args = parser.parse_args()

    if args.cmd == "init":
        save_graph(default_graph())
        print(f"Initialized {GRAPH_JSON} and {GRAPH_MD}")
        return 0

    data = load_graph()
    by_id = {n["id"]: n for n in data["nodes"]}

    if args.cmd == "render":
        save_graph(data)
        print(f"Rendered {GRAPH_MD}")
        return 0

    if args.cmd == "update":
        if args.node not in by_id:
            print(f"Unknown node: {args.node}", file=sys.stderr)
            return 1
        node = by_id[args.node]
        if args.status is not None:
            node["status"] = args.status
        if args.passed is not None:
            node["tests_passed"] = args.passed
        if args.failed is not None:
            node["tests_failed"] = args.failed
        if args.notes is not None:
            node["notes"] = args.notes
        if args.owner is not None:
            node["owner"] = args.owner
        node["updated_at"] = now_iso()
        save_graph(data)
        print(f"Updated {args.node} -> {node['status']}")
        return 0

    if args.cmd == "merge":
        for fpath in args.files:
            p = pathlib.Path(fpath)
            if not p.exists():
                print(f"Warning: fragment not found: {p}", file=sys.stderr)
                continue
            frag = json.loads(p.read_text(encoding="utf-8"))
            nid = frag.get("id")
            if nid not in by_id:
                print(f"Warning: unknown node id in {p}: {nid}", file=sys.stderr)
                continue
            target = by_id[nid]
            for k in ("status", "tests_passed", "tests_failed", "notes", "owner", "duration_ms", "defects_found", "report_path", "test_file"):
                if k in frag:
                    target[k] = frag[k]
            target["updated_at"] = now_iso()
            print(f"Merged {p.name} into {nid} ({target['status']})")
        save_graph(data)
        return 0

    return 1


if __name__ == "__main__":
    raise SystemExit(main())
