"""Writes opcodes.json from the server's PacketOperations.java.

    python gen_opcodes.py [path to the WKEm project]

"handled" means that the server has a request class for the packet when a client sends it.
"""
import json
import re
import sys
from pathlib import Path


def generate(project: Path) -> dict:
    source = project / "src/main/java"
    operations = source / "com/izarooni/wkem/packet/magic/PacketOperations.java"
    names = {name: int(number) for name, number in re.findall(r"^\s*(\w+)\((\d+)\)[,;]", operations.read_text("utf-8"), re.M)}
    if not names:
        raise SystemExit(f"no opcodes found in {operations}")

    # features assign handlers in their own files
    handlers = {}
    for file in source.rglob("*.java"):
        text = file.read_text("utf-8")
        prefix = "" if file == operations else r"PacketOperations\."
        for name, handler in re.findall(rf"(?<![\w.]){prefix}(\w+)\.handler\s*=\s*(\w+)\.class", text):
            handlers[name] = handler

    opcodes = {}
    for name, number in sorted(names.items(), key=lambda e: e[1]):
        entry = {"name": name}
        if name in handlers:
            entry["handled"] = handlers[name]
        opcodes[str(number)] = entry
    return opcodes


if __name__ == "__main__":
    project = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[2]
    opcodes = generate(project)
    lines = ",\n".join(f"  {json.dumps(k)}: {json.dumps(v)}" for k, v in opcodes.items())
    Path(__file__).with_name("opcodes.json").write_text("{\n" + lines + "\n}\n", "utf-8", newline="\n")
    print(f"{len(opcodes)} opcodes, {sum('handled' in v for v in opcodes.values())} with a handler")
