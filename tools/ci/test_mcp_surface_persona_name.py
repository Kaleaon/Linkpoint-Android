"""MCP surface must stay persona-neutral.

Joe (2026-12-31): remove the persona name from the Linkpoint MCP
surface. No occurrence existed in MCP code, strings, or docs at the
time; this guardrail pins that state so a persona name cannot creep
back into tool descriptions, control-center copy, connection
blocks, or docs.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PERSONA = re.compile(r"\b" + "Py" + r"n\b")
TEXT_SUFFIXES = {".kt", ".kts", ".xml", ".md", ".json", ".txt", ".yaml", ".yml"}


def mcp_surface_files():
    for path in ROOT.rglob("*"):
        if not path.is_file() or path.suffix not in TEXT_SUFFIXES:
            continue
        if path.resolve() == Path(__file__).resolve():
            continue
        rel = path.relative_to(ROOT).as_posix()
        if "/snapshots/" in rel or rel.startswith(".git/"):
            continue
        if "mcp" in rel.lower() or "/docs/" in rel or rel.startswith("docs/"):
            yield path, rel


class McpSurfacePersonaNameTest(unittest.TestCase):
    def test_mcp_surface_has_no_persona_name(self):
        offenders = []
        for path, rel in mcp_surface_files():
            text = path.read_text(encoding="utf-8", errors="replace")
            for lineno, line in enumerate(text.splitlines(), 1):
                if PERSONA.search(line):
                    offenders.append(f"{rel}:{lineno}: {line.strip()[:160]}")
        self.assertEqual([], offenders)


if __name__ == "__main__":
    unittest.main()
