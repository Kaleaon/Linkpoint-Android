"""Regenerate the offline Kotlin conformance fixture from a local viewer template."""

import hashlib
from pathlib import Path
import re
import sys

SOURCE = "https://raw.githubusercontent.com/secondlife/viewer/cf5868712b8a6cad93f7bdca550206a318f6c7fa/scripts/messages/message_template.msg"
SHA256 = "14a49a248c9ca1347c75f7342f6a1e8ef85c4776aa10a5eceb0dec9121636cbf"
OUTPUT = Path(__file__).resolve().parents[2] / "core/src/test/resources/sl-message-ids.txt"


def generate(data: bytes) -> str:
    if hashlib.sha256(data).hexdigest() != SHA256:
        raise ValueError(f"Expected the pinned template from {SOURCE}")
    prefixes = {"High": 0, "Medium": 0xFF00, "Low": 0xFFFF0000, "Fixed": 0}
    ids = {}
    for name, frequency, number in re.findall(
        r"^\s*(\w+)\s+(High|Medium|Low|Fixed)\s+(\w+)", data.decode(), re.MULTILINE
    ):
        if name in ids:
            raise ValueError(f"Duplicate message {name}")
        width = {"High": 2, "Medium": 4, "Low": 8, "Fixed": 8}[frequency]
        ids[name] = f"{prefixes[frequency] | int(number, 0):0{width}X}"
    if len(ids) != 484 or len(set(ids.values())) != len(ids):
        raise ValueError("Incomplete or ambiguous message template")
    return f"# {SOURCE}\n" + "".join(f"{key} {ids[key]}\n" for key in sorted(ids))


if __name__ == "__main__":
    OUTPUT.write_text(generate(Path(sys.argv[1]).read_bytes()), encoding="utf-8")
