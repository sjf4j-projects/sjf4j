#!/usr/bin/env python3
"""Regenerate glance.svg from glance.json."""
import json
from pathlib import Path
from xml.sax.saxutils import escape

directory = Path(__file__).resolve().parent
items = json.loads((directory / "glance.json").read_text(encoding="utf-8"))
parts = ["<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"596\" height=\"429\" viewBox=\"0 0 596 429\" role=\"img\" aria-label=\"SJF4J performance highlights\"><style>text{font-family:Inter,-apple-system,BlinkMacSystemFont,Segoe UI,Arial,sans-serif}.card{fill:#fff;stroke:#e2e2e3}.label{fill:#67676c;font-size:13px;font-weight:600}.value{fill:#3451b2;font-size:32px;font-weight:650;letter-spacing:-.8px}.detail{fill:#909097;font-size:12px}@media(prefers-color-scheme:dark){.card{fill:#1b1b1f;stroke:#414145}.label{fill:#b6b6bd}.value{fill:#a8b1ff}.detail{fill:#92929c}}</style>"]
for i, item in enumerate(items):
    x, y = 1 + i % 3 * 202, 1 + i // 3 * 147
    parts.append(f'<rect class="card" x="{x}" y="{y}" width="190" height="133" rx="10"/>')
    for cls, offset, key in (("label", 26, "label"), ("value", 71, "speedup"),
                             ("detail", 101, "baseline"), ("detail", 118, "workload")):
        parts.append(f'<text class="{cls}" x="{x + 20}" y="{y + offset}">{escape(item[key])}</text>')
parts.append("</svg>")
(directory / "glance.svg").write_text("".join(parts), encoding="utf-8")
