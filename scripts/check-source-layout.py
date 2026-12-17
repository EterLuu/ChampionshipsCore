#!/usr/bin/env python3
"""Check Maven source ownership and package layout without generated build outputs."""

import os
import re
import sys
from collections import defaultdict
from pathlib import Path

from game_catalog import bundled_maps

# Unicode Script=Han, including radicals, compatibility forms and supplementary ideographs.
HAN = re.compile(
    r"[\u2e80-\u2e99\u2e9b-\u2ef3\u2f00-\u2fd5\u3005\u3007\u3021-\u3029"
    r"\u3038-\u303b\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff"
    r"\U00016fe2\U00016fe3\U00016ff0-\U00016ff6\U00020000-\U0002fa1f\U00030000-\U0003347f]"
)
SINGLETON = re.compile(r"\bChampionshipsCore\s*(?:\.\s*getInstance\s*\(|::\s*getInstance\b)")
CORE_MODULES = {"core/core-spi", "core/core-runtime", "core/core-games", "core/core-plugin"}
IGNORED = {"target", "node_modules"}
RETIRED_GAME_TYPES = re.compile(
    r"\b(?:BaseGameInstance(?:Manager)?|BaseMultiTeamGameInstance|BasePairedGameInstance"
    r"|GameInstanceHandler|PrepareModeInventory|ConfirmWorldStep|RiptideIntroductionArenaStep)\b"
)
RETIRED_GAME_SUFFIXES = ("Area.java", "Handler.java", "IntroductionArena.java")
DIRECT_TASK = re.compile(r"\.\s*runTask\w*\s*\(")

TEST_ANNOTATION = re.compile(
    r"^\s*@(?:org\.junit\.jupiter\.(?:api|params)\.)?"
    r"(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b",
    re.MULTILINE,
)


def template_world_keys(relative: Path, text: str) -> list[int]:
    if relative.parts[0] == "bingo" or (
        relative.name != "map.yml" and relative != Path("riptiderush/introduction.yml")
    ):
        return []
    # Include inline mappings and list entries, as well as ordinary block mappings.
    key = re.compile(r"""(?:^\s*(?:-\s+)?|[{,]\s*)['"]?(?:world-name|world_key|world)['"]?\s*:""")
    return [
        number
        for number, line in enumerate(text.splitlines(), 1)
        if key.search(line.partition("#")[0])
    ]


def test_template_world_keys() -> None:
    sample = "world-name: arena\n  world: x\n- 'world_key': y\nspawn: {x: 1, \"world\": z}"
    for path in (
        "laserbox/map.yml",
        "hotycodydusky/map.yml",
        "riptiderush/introduction.yml",
    ):
        assert template_world_keys(Path(path), sample) == [1, 2, 3, 4]
        assert not template_world_keys(Path(path), "# world: old\nworld-built: true\nx: 1")
    assert not template_world_keys(Path("bingo/map.yml"), sample)


VECTOR_MARKER = re.compile(
    r"""(?:^|[\s{,])['"]?==['"]?\s*:\s*['"]?(?:org\.bukkit\.util\.)?Vector\b"""
)


LEGACY_WORLD = re.compile(r"""\bworld_key['"]?\s*:""")
NUMBER = r"[-+]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][-+]?\d+)?"
LEGACY_POINT = re.compile(rf"{NUMBER}(?::{NUMBER}){{4}}")
ANGLE_KEY = re.compile(r"""(?:^|[,{\s])['"]?(yaw|pitch)['"]?\s*:""")


def coordinate_errors(text: str) -> list[str]:
    problems = []
    previous = None
    for number, line in enumerate(text.splitlines(), 1):
        code = line.partition("#")[0]
        if LEGACY_POINT.search(code):
            problems.append(f"line {number}: use a coordinate mapping")
        for angle in ANGLE_KEY.findall(code):
            if angle == "pitch" and previous != "yaw":
                problems.append(f"line {number}: yaw must precede pitch")
            previous = angle
    return problems


LEGACY_COLOR = re.compile(r"§|&(?:#[0-9a-f]{6}|[0-9a-fk-orx])", re.IGNORECASE)
# Match block and inline keys, skipping quoted message text and trailing comments.
MESSAGE_KEY = re.compile(
    r"""(?:^\s*(?:-\s+)?|[{,]\s*)['"]?([\w.-]+)['"]?\s*:"""
    r"""|"(?:\\.|[^"\\])*"|'(?:''|[^'])*'|#.*"""
)
NUMBERED_SEGMENT = re.compile(r"[0-9]+(?:\.|$)")
PRESENTATION_YAML = {
    "config.yml",
    "games.yml",
    "gui.yml",
    "message.yml",
    "rules.yml",
    "scoreboards.yml",
    "zh_CN.yml",
    "en_US.yml",
}


def resource_errors(relative: Path, text: str, game_resource: bool) -> list[str]:
    errors = []
    if relative.name in PRESENTATION_YAML:
        for number, line in enumerate(text.splitlines(), 1):
            if LEGACY_COLOR.search(line):
                errors.append(f"line {number}: use MiniMessage instead of legacy color codes")
            if relative.name == "message.yml":
                for key in MESSAGE_KEY.finditer(line):
                    if key[1] and NUMBERED_SEGMENT.search(key[1]):
                        errors.append(f"line {number}: message key ends in digits: {key[1]}")
    if relative.name == "schedule-message.yml" or relative.parts[-2:] == ("bingo", "config.yml"):
        errors.append("retired resource, use games.yml or rules.yml")
    if game_resource and relative.name in {"area.yml", "template.yml"}:
        errors.append("bundled game defaults must use <game_slug>/map.yml")
    if LEGACY_WORLD.search(text):
        errors.append("use world and a Bukkit world name")
    if relative.name in {"map.yml", "introduction.yml", "config.yml"}:
        errors.extend(coordinate_errors(text))
    if VECTOR_MARKER.search(text):
        errors.append("Vector must be a raw coordinate section")
    return errors


def test_resource_errors() -> None:
    for key in ("constructor-3", "'audit-12'", '"msg1"', "step_2", "group-1.child"):
        assert resource_errors(Path("message.yml"), f"root:\n  {key}: value", False)
        assert resource_errors(Path("message.yml"), f"root: {{nested: {{{key}: value}}}}", False)
    assert not resource_errors(Path("message.yml"), 'track-1-spawn: "x, point-2: %arg1%"', False)
    assert coordinate_errors("point: {x: 1, y: 2, z: 3, pitch: 0, yaw: 0}")
    assert coordinate_errors("  pitch: 0\n  yaw: 0")
    assert coordinate_errors("- 'custom:world:-1.1:2:3:4:5e-2'")
    assert not coordinate_errors("  yaw: 0\n  pitch: 0\n- 210:5:0:142")
    assert resource_errors(Path("bingo/map.yml"), "world_key: old", True)
    for marker in ("§a", "&F", "&#12abCD"):
        assert resource_errors(Path("gui.yml"), marker, False)
    assert not resource_errors(Path("gui.yml"), 'title: "<primary>GUI"', False)
    for retired in ("schedule-message.yml", "config/schedule-message.yml", "bingo/config.yml"):
        assert resource_errors(Path(retired), "", False)
    for legacy in ("area.yml", "template.yml"):
        assert resource_errors(Path("bingo", legacy), "", True)
    for marker in ("==: Vector", "p: {'==': 'Vector'}", "- ==: org.bukkit.util.Vector"):
        assert resource_errors(Path("config.yml"), marker, False)
    assert not resource_errors(Path("bingo/map.yml"), "pos: {x: 1, y: 2, z: 3}", True)


def java_files(module: Path):
    for directory, children, files in os.walk(module):
        children[:] = sorted(set(children) - IGNORED)
        for name in sorted(files):
            if name.endswith(".java"):
                yield Path(directory) / name


def check(root: Path) -> tuple[int, list[str]]:
    errors = []
    count = 0
    package = Path("ink/ziip/championshipscore")
    main_packages = defaultdict(set)
    test_packages = defaultdict(set)
    for entry in root.iterdir():
        if entry.name in {"target", "logs", "paper.pid"} or entry.suffix == ".zip":
            errors.append(f"{entry.name}: generated output at repository root")

    games = root / "core/core-games/src/main/java" / package / "games"
    runtime_types = {path.stem for path in games.glob("*/runtime/**/*.java")}
    runtime_types.add("RemoteBingoSlot")
    concrete_pattern = re.compile(
        r"\b(?:instanceof|case)\s+(?:" + "|".join(sorted(runtime_types)) + r")\b"
    )
    runtime_package = re.compile(
        r"\bink\.ziip\.championshipscore\.games\.\w+\.runtime\.|\bRemoteBingoSlot\b"
    )
    modules = [
        pom.parent
        for pom in sorted(root.glob("*/*/pom.xml"))
        if not IGNORED.intersection(pom.relative_to(root).parts)
    ]
    for module in modules:
        name = module.relative_to(root).as_posix()
        for kind in ("main", "test"):
            source = module / "src" / kind / "java"
            for directory in sorted(source.rglob("*")):
                if (
                    directory.is_dir()
                    and not IGNORED.intersection(directory.relative_to(source).parts)
                    and not any(directory.iterdir())
                ):
                    errors.append(f"{directory.relative_to(root)}: empty Java package")
        for file in java_files(module):
            count += 1
            relative = file.relative_to(module)
            if relative.parts[:3] not in (("src", "main", "java"), ("src", "test", "java")):
                errors.append(
                    f"{file.relative_to(root)}: Java belongs in src/main/java or src/test/java"
                )
                continue
            kind = relative.parts[1]
            source = module / "src" / kind / "java"
            text = file.read_text(encoding="utf-8")
            relative = file.relative_to(root)
            if file.name == "ScheduleMessageConfig.java":
                errors.append(f"{relative}: retired schedule configuration, use GameIntroductions")
            retired = RETIRED_GAME_TYPES.fullmatch(file.stem) or RETIRED_GAME_TYPES.search(text)
            if retired:
                errors.append(f"{relative}: retired game type {retired[0]}")
            if (
                kind == "main"
                and name == "core/core-games"
                and (
                    file.name.endswith(RETIRED_GAME_SUFFIXES)
                    or file.name == "RemoteBingoInstance.java"
                )
            ):
                errors.append(f"{relative}: use game sessions, scoped events and slots")
            if (
                kind == "main"
                and (
                    name == "core/core-games"
                    or (name == "core/core-runtime" and "/core/game/" in relative.as_posix())
                )
                and file.name.endswith(("Session.java", "Slot.java"))
                and DIRECT_TASK.search(text)
            ):
                errors.append(f"{relative}: sessions and slots must use lifecycle-owned tasks")
            match = re.search(r"^package ([\w.]+);", text, re.MULTILINE)
            if match is None or file.relative_to(source) != Path(*match[1].split(".")) / file.name:
                errors.append(f"{relative}: package must match its source directory")
            if match:
                owners = main_packages if kind == "main" else test_packages
                owners[match[1]].add(name)
                if (
                    kind == "main"
                    and name == "core/core-games"
                    and not (
                        match[1] == "ink.ziip.championshipscore.games"
                        or match[1].startswith("ink.ziip.championshipscore.games.")
                    )
                ):
                    errors.append(f"{relative}: game packages must use games.*, never api.*")
            if kind == "main" and (
                re.search(r"import (?:static )?(?:org\.junit|org\.mockito)\b", text)
                or TEST_ANNOTATION.search(text)
            ):
                errors.append(f"{relative}: test code belongs in src/test/java")
            if (
                kind == "test"
                and TEST_ANNOTATION.search(text)
                and not re.fullmatch(r"(?:Test.+|.+Tests?|.+TestCase)\.java", file.name)
            ):
                errors.append(f"{relative}: test name must match Surefire discovery (*Test.java)")
            if (
                kind == "main"
                and name == "bingo/bingo-worker"
                and re.search(
                    r"\bnew\s+NativeTeamService\s*\(|\bNativeTeamService\s*\.\s*mainScoreboard\b"
                    r"|\.\s*(?:registerNewTeam|getMainScoreboard)\s*\(",
                    text,
                )
            ):
                errors.append(f"{relative}: Folia teams belong in WorkerTeamProjection")
            if kind == "main":
                if HAN.search(text):
                    errors.append(f"{relative}: production Java must not contain Han characters")
                if SINGLETON.search(text) or re.search(
                    r"import\s+static\s+[\w.]+\.ChampionshipsCore\.(?:getInstance|\*)\s*;", text
                ):
                    errors.append(
                        f"{relative}: inject services instead of calling ChampionshipsCore.getInstance()"
                    )
            core = source / package
            if kind != "main" or name not in CORE_MODULES or not file.is_relative_to(core):
                continue
            owned = file.relative_to(core)
            game_owned = owned.parts[0] == "games"
            game_code = game_owned or owned.parts[:2] == ("core", "game")
            if not game_owned:
                # Include static and wildcard imports, qualified names split by the formatter,
                # and pattern switches in addition to ordinary instanceof expressions.
                normalized = re.sub(r"\s*\.\s*", ".", text)
                if name in {"core/core-spi", "core/core-runtime"} and re.search(
                    r"\bink\.ziip\.championshipscore\.games\.", normalized
                ):
                    errors.append(f"{relative}: game implementations belong behind the SPI")
                if runtime_package.search(normalized) or concrete_pattern.search(normalized):
                    errors.append(
                        f"{relative}: Core infrastructure must use game capabilities, "
                        "not concrete game runtimes"
                    )
            if "database" not in owned.parts and re.search(
                r"\b(?:java\.sql\.[\w*]+|javax\.sql\.|com\.zaxxer\.)", text
            ):
                errors.append(f"{relative}: JDBC implementation belongs in database")
            if re.search(
                r"\bLocation\.deserialize\s*\(|import ink\.ziip\.championshipscore\.(?:core\.)?util\.Utils;",
                text,
            ):
                errors.append(f"{relative}: use the shared configuration/presentation entry points")
            if (
                file.name.endswith("Manager.java")
                and game_code
                and owned.as_posix() != "core/game/slot/ArenaSlotManager.java"
                and re.search(r"instancesByMap\s*=\s*new", text)
            ):
                errors.append(f"{relative}: runtime-copy registry belongs in ArenaSlotManager")
            if owned.parts[:2] == ("api", "object"):
                errors.append(f"{relative}: models belong in their owning game or schedule domain")
            if (
                game_owned
                and len(owned.parts) == 3
                and owned.parts[1] not in {"prepare", "registry", "placeholder"}
                and not file.stem.endswith("Manager")
            ):
                errors.append(f"{relative}: game root contains only its registration Manager")
    for namespace, owners in sorted(main_packages.items()):
        if len(owners) > 1:
            errors.append(f"{namespace}: split package in {', '.join(sorted(owners))}")
        for module in sorted(test_packages[namespace]):
            if owners - {module}:
                errors.append(f"{namespace}: orphaned tests in {module}, owned by {sorted(owners)}")
    resources = root / "core/core-games/src/main/resources"
    expected = bundled_maps(root)
    actual = {file.relative_to(resources) for file in resources.rglob("map.yml")}
    for missing in sorted(expected - actual):
        errors.append(f"{missing}: missing bundled game map")
    for extra in sorted(actual - expected):
        errors.append(f"{extra}: unknown game directory, expected <game_slug>/map.yml")
    for file in sorted(
        file for module in modules for file in module.glob("src/main/resources/**/*.yml")
    ):
        text = file.read_text(encoding="utf-8")
        for problem in resource_errors(
            file.relative_to(root), text, file.is_relative_to(resources)
        ):
            errors.append(f"{file.relative_to(root)}: {problem}")
        if file.is_relative_to(resources):
            for line in template_world_keys(file.relative_to(resources), text):
                errors.append(
                    f"{file.relative_to(root)}:{line}: template coordinates must omit world keys"
                )
        if (
            file.is_relative_to(resources)
            and file.name == "map.yml"
            and re.search(r"""^['"]?rules['"]?\s*:""", text, re.MULTILINE)
        ):
            errors.append(f"{file.relative_to(root)}: game introductions belong in rules.yml")
        if re.search(r"^\s*==:\s*['\"]?org\.bukkit\.Location", text, re.MULTILINE):
            errors.append(f"{file.relative_to(root)}: Location must be a raw coordinate section")
    for file in [root / "README.md", *(root / "docs").rglob("*.md")]:
        if LEGACY_WORLD.search(file.read_text(encoding="utf-8")):
            errors.append(f"{file.relative_to(root)}: use world and a Bukkit world name")
    return count, errors


def main() -> int:
    test_template_world_keys()
    test_resource_errors()
    count, errors = check(Path(__file__).resolve().parents[1])
    for error in errors:
        print(error, file=sys.stderr)
    if errors:
        return 1
    print(
        f"Source ownership and package layout passed: {count} Java files, 0 split packages, 0 orphaned test packages"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
