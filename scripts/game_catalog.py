"""Read the canonical game names and bundled resource directories from Core SPI."""

import re
from pathlib import Path

SPI = Path("core/core-spi/src/main/java/ink/ziip/championshipscore/spi")


def configuration_names(root: Path) -> set[str]:
    source = (root / SPI / "game/GameTypeEnum.java").read_text(encoding="utf-8")
    constants = source.partition("enum GameTypeEnum {")[2].partition(";")[0]
    # configurationName() returns name(), including the original acronym capitalization.
    return set(re.findall(r"^\s*([A-Z]\w*)\s*(?=\(|,|$)", constants, re.MULTILINE))


def bundled_maps(root: Path) -> set[Path]:
    source = (root / SPI / "world/MapTemplateId.java").read_text(encoding="utf-8")
    overrides = dict(re.findall(r'case (\w+) -> "([a-z0-9-]+)"', source))
    system = re.findall(r'system\(GameTypeEnum\.(\w+), "(_[a-z0-9_-]+)"\)', source)
    # Keep in sync with TemplateConsumptionMode.isTemplateManaged.
    return {
        Path(overrides.get(game, game.lower()), "map.yml")
        for game in configuration_names(root) - {"Bingo", "MineHunt"}
    } | {Path(overrides.get(game, game.lower()), name, "map.yml") for game, name in system}
