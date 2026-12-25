#!/usr/bin/env python3
"""Check spectator-mode ownership and direct Bukkit visibility calls. CI uses --strict."""

from __future__ import annotations

import argparse
import re
from pathlib import Path


SPECTATOR_CALL = re.compile(r"\bGameMode\s*\.\s*SPECTATOR\b")
VISIBILITY_CALL = re.compile(
    r"(?:\b(?:hidePlayer|showPlayer|hideEntity|showEntity)\s*\("
    r"|::\s*(?:hidePlayer|showPlayer|hideEntity|showEntity)\b)"
)
STATE_SERVICE = Path(
    "shared/platform-bukkit/src/main/java/ink/ziip/championshipscore/platform/bukkit/player/SpectatorStateService.java"
)
MODE_OWNERS = {
    Path(
        "core/core-runtime/src/main/java/ink/ziip/championshipscore/core/game/spectate/SpectatorManager.java"
    ),
    STATE_SERVICE,
}


def find_violations(root: Path) -> list[tuple[Path, int, str]]:
    source_roots = [
        root / "core/core-spi/src/main/java",
        root / "core/core-plugin/src/main/java",
        root / "core/core-runtime/src/main/java",
        root / "core/core-games/src/main/java",
        root / "shared/platform-bukkit/src/main/java",
        root / "world/world-worker/src/main/java",
    ]
    violations: list[tuple[Path, int, str]] = []
    for source_root in source_roots:
        if not source_root.exists():
            continue
        for path in sorted(source_root.rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            relative = path.relative_to(root)
            if relative not in MODE_OWNERS:
                for match in SPECTATOR_CALL.finditer(text):
                    number = text.count("\n", 0, match.start()) + 1
                    violations.append((relative, number, "GameMode.SPECTATOR"))
            for match in VISIBILITY_CALL.finditer(text):
                # Only the shared Display adapter may toggle non-player displays.
                if relative == STATE_SERVICE and re.match(
                    r"(?:show|hide)Entity\s*\(\s*plugin\s*,\s*display\s*\)", text[match.start() :]
                ):
                    continue
                call = " ".join(match[0].split())
                number = text.count("\n", 0, match.start()) + 1
                violations.append((relative, number, call))
    return violations


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--strict", action="store_true")
    args = parser.parse_args()

    root = Path(__file__).resolve().parents[1]
    violations = find_violations(root)
    print(f"Spectator ownership violations: {len(violations)}")
    for path, number, line in violations:
        print(f"{path}:{number}: {line}")
    if violations and args.strict:
        return 1
    if violations:
        print("Advisory mode: migrate callers before enabling --strict.")
    else:
        print("Spectator contract check passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
