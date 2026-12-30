#!/usr/bin/env python3
"""Check Maven source ownership and package layout without generated build outputs."""

import os
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from graphlib import CycleError, TopologicalSorter
from pathlib import Path

import yaml

from game_catalog import bundled_maps, configuration_names

# Unicode Script=Han, including radicals, compatibility forms and supplementary ideographs.
HAN = re.compile(
    r"[\u2e80-\u2e99\u2e9b-\u2ef3\u2f00-\u2fd5\u3005\u3007\u3021-\u3029"
    r"\u3038-\u303b\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff"
    r"\U00016fe2\U00016fe3\U00016ff0-\U00016ff6\U00020000-\U0002fa1f\U00030000-\U0003347f]"
)
SINGLETON = re.compile(r"\bChampionshipsCore\s*(?:\.\s*getInstance\s*\(|::\s*getInstance\b)")
CORE_MODULES = {"core/core-spi", "core/core-runtime", "core/core-games", "core/core-plugin"}
IGNORED = {"target", "node_modules"}

# Keep entry points and contracts at the root. Implementations live in domain packages.
DOMAIN_ROOTS = {
    "worker": {"WorldWorkerPlugin"},
    "worker.runtime": {"WorkerGameRuntime"},
    "protocol": {
        "ProtocolVersion",
        "GameType",
        "ClockPolicy",
        "MatchRunMode",
        "MatchState",
        "MatchStateMachine",
        "MatchManifest",
        "ManifestPayload",
        "MatchCommand",
        "MatchCommandType",
        "MatchEvent",
        "MatchEventType",
    },
    "core.daily": {
        "DailyManager",
        "DailyGameAdapter",
        "DailyGameRegistry",
        "DailyRules",
        "DailySession",
        "DailySessionRegistry",
    },
    "platform.bukkit.bingo": set(),
    "platform.bukkit.minehunt": {"MineHuntMatch", "MineHuntScatter"},
    "platform.bukkit.world": {
        "WorldTriad",
        "ManagedWorldService",
        "ManagedWorldSlot",
        "ChunkyGenerationScheduler",
    },
    "minehunt.rules": {"MineHuntRole", "MineHuntPreference", "MineHuntWinReason", "MineHuntRules"},
    "loadtest": {"WorldLoadTestPlugin", "StressSettings"},
    "games.world": set(),
    "games.world.execution": {
        "RemoteWorldManager",
        "RemoteWorldMatch",
        "RemoteWorldSlot",
        "RemoteWorldSeats",
        "RemoteWorldSpectators",
    },
}
RETIRED_GAME_TYPES = re.compile(
    r"\b(?:BaseGameInstance(?:Manager)?|BaseMultiTeamGameInstance|BasePairedGameInstance"
    r"|GameInstanceHandler|PrepareModeInventory|ConfirmWorldStep|RiptideIntroductionArenaStep)\b"
)
RETIRED_GAME_SUFFIXES = ("Area.java", "Handler.java", "IntroductionArena.java")
DIRECT_TASK = re.compile(r"(?:\.\s*runTask\w*\s*\(|::\s*runTask\w*\b)")

TEST_ANNOTATION = re.compile(
    r"^\s*@(?:org\.junit\.jupiter\.(?:api|params)\.)?"
    r"(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b",
    re.MULTILINE,
)


HEADER = "dont-edit-this:\n  version: 2\n"
MANAGED = {
    "config.yml",
    "games.yml",
    "gui.yml",
    "message.yml",
    "rules.yml",
    "scoreboards.yml",
    "map.yml",
    "manifest.yml",
    "draft-meta.yml",
    "revision.yml",
    "material-manifest.yml",
}
# Each exception is local to the one section which actually owns it.
GAME_SECTIONS = {
    "games.yml": {"games": set()},
    "rules.yml": {"games": set()},
    "scoreboards.yml": {"boards.games": set()},
    "message.yml": {
        "catalog.games": set(),
        "games": {"common"},
        "studio.games": set(),
        "logs.games": {"common"},
    },
    "gui.yml": {
        "map-editor.games": {"FourArena"},
        "map-editor.menus.step-list.games": set(),
        "games": set(),
        "buttons.daily-record.states": set(),
        "laser.equipment": {"guns", "ammo", "melee"},
        "daily.menus.game-selection-screen.items.games": set(),
        "voting.menus.ballot.items.games": set(),
        "spectator.styles.games": set(),
    },
}
COMPLETE = {
    ("games.yml", "games"),
    ("rules.yml", "games"),
    ("scoreboards.yml", "boards.games"),
    ("message.yml", "catalog.games"),
    ("message.yml", "games"),
}
NUMBER = r"[-+]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][-+]?\d+)?"
LEGACY_POINT = re.compile(rf"{NUMBER}(?::{NUMBER}){{4}}")
LEGACY_COLOR = re.compile(r"§|&(?:#[0-9a-f]{6}|[0-9a-fk-orx])", re.I)
JAVA_COLOR = re.compile(r"§[0-9a-fk-orx]|&(?:#[0-9a-f]{6}|[0-9a-fk-or])", re.I)
SERIALIZER_ROOT = Path(
    "shared/platform-bukkit/src/main/java/ink/ziip/championshipscore/platform/bukkit"
)
SERIALIZERS = {
    SERIALIZER_ROOT / "text" / name for name in ("LegacyText.java", "RichMessageFormat.java")
}


def java_color_errors(path: Path, text: str) -> list[str]:
    if path in SERIALIZERS:
        return []
    # Inspect literals, including text blocks. Query parameters are URI data.
    tokens = re.compile(
        r'//[^\n]*|/\*.*?\*/|(""".*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\')', re.S
    )
    errors = []
    for token in tokens.finditer(text):
        if not token[1]:
            continue
        literal = re.sub(r"\\u+([0-9a-fA-F]{4})", lambda m: chr(int(m[1], 16)), token[1])
        if JAVA_COLOR.search(re.sub(r"&[a-zA-Z_]\w+=", "", literal)):
            line = text.count("\n", 0, token.start()) + 1
            errors.append(f"line {line}: use MiniMessage, not a legacy color literal")
    return errors


def resource_errors(relative: Path, text: str, game_resource: bool, games: set[str]) -> list[str]:
    name = relative.name
    errors = []
    managed = name in MANAGED
    if relative.parts[-2:] in {("bingo", "map.yml"), ("minehunt", "map.yml")} or relative.parts[
        -3:-1
    ] == ("bingo", "lang"):
        errors.append("retired world-game resource, use games.yml and message.yml")
    if managed and not text.startswith(HEADER):
        errors.append("expected exact v2 header at the top")
    if name == "schedule-message.yml" or relative.parts[-2:] == ("bingo", "config.yml"):
        errors.append("retired resource, use games.yml or rules.yml")
    if game_resource and name in {"area.yml", "template.yml"}:
        errors.append("bundled game defaults must use <game_slug>/map.yml")
    for number, line in enumerate(text.splitlines(), 1):
        if LEGACY_COLOR.search(line):
            errors.append(f"line {number}: use MiniMessage instead of legacy color codes")
        if "world_key" in line:
            errors.append(f"line {number}: retired world key")
        if name == "message.yml" and re.search(r"\{\d+(?:,[^}]*)?}", line):
            errors.append(f"line {number}: use named message placeholders")

    sections = GAME_SECTIONS.get(name, {})
    found = set()
    local = (
        game_resource
        and name in {"map.yml", "material-manifest.yml"}
        and "bingo" not in relative.parts
    )

    def visit(node, path):
        line = node.start_mark.line + 1
        if path in sections and not isinstance(node, yaml.MappingNode):
            errors.append(f"line {line}: {path} must be a game mapping")
        if isinstance(node, yaml.SequenceNode):
            if (
                name == "gui.yml"
                and node.value
                and not node.flow_style
                and all(
                    isinstance(item, yaml.ScalarNode) and item.value.isdigit()
                    for item in node.value
                )
            ):
                errors.append(f"line {line}: use a compact flow array for slots")
            for item in node.value:
                visit(item, path + "[]")
        elif isinstance(node, yaml.ScalarNode):
            if LEGACY_POINT.search(node.value):
                errors.append(f"line {line}: use a coordinate mapping")
        elif isinstance(node, yaml.MappingNode):
            keys = set()
            for key, value in node.value:
                location = f"line {key.start_mark.line + 1}"
                if not isinstance(key, yaml.ScalarNode):
                    errors.append(f"{location}: expected a scalar key")
                    continue
                field = key.value
                child = f"{path}.{field}" if path else field
                if field in keys:
                    errors.append(f"{location}: duplicate key {child}")
                if relative.parts[-3:-1] == ("test", "events") and field == "map":
                    errors.append(
                        f"{location}: keep specific event maps in the server data directory"
                    )
                if field == "pitch" and "yaw" not in keys:
                    errors.append(f"{location}: yaw must precede pitch in the same mapping")
                if local and field in {"world", "world-name"}:
                    errors.append(f"{location}: template coordinates must omit world keys")
                if (
                    field == "=="
                    and isinstance(value, yaml.ScalarNode)
                    and value.value
                    in {"Vector", "org.bukkit.util.Vector", "org.bukkit.Location", "Location"}
                ):
                    errors.append(f"{location}: use a raw coordinate mapping")
                if name == "message.yml":
                    if re.search(r"\d+(?:\.|$)", field):
                        errors.append(f"{location}: message key ends in digits: {child}")
                    elif path not in sections and (
                        not re.fullmatch(r"[a-z][a-z0-9]*(?:-[a-z0-9]+)*", field)
                        or field in {"constructor", "on-command", "on-click", "lambda"}
                    ):
                        errors.append(f"{location}: use a semantic message key: {child}")
                if path in sections and (
                    field not in games | sections[path] or not isinstance(value, yaml.MappingNode)
                ):
                    errors.append(f"{location}: expected canonical game section at {child}")
                keys.add(field)
                visit(value, child)
            if game_resource and name == "map.yml" and path != "replication.step":
                if {"x", "y", "z"} <= keys:
                    errors.append(f"line {line}: venue coordinates belong in an external map")
                if path == "prepare":
                    for key, value in node.value:
                        if key.value in {"published", "world-built"} and value.value != "false":
                            errors.append(f"line {line}: bundled maps must be blank drafts")
            if path in sections:
                found.add(path)
                if (name, path) in COMPLETE and (missing := games - keys):
                    errors.append(f"{path}: missing games {sorted(missing)}")

    # Compose nodes (no constructors) to keep quoted keys, duplicates, order and source lines.
    try:
        document = yaml.compose(text, Loader=yaml.BaseLoader)
        if document is not None:
            visit(document, "")
    except (yaml.YAMLError, RecursionError) as error:
        errors.append(
            f"invalid YAML: {type(error).__name__} at {getattr(error, 'problem_mark', None)}"
        )
    for resource, path in sorted(COMPLETE):
        if name == resource and path not in found:
            errors.append(f"missing {path}")
    return errors


def test_resource_errors() -> None:
    def check(name, body, header=HEADER):
        return resource_errors(Path(name), header + body, True, {"Bingo"})

    java = Path("Example.java")
    for marker in ("§x", "§a", "&F", "&l", "&r", "&#12abCD"):
        assert java_color_errors(java, f'String s = "a{marker}b";')
        assert not java_color_errors(SERIALIZER_ROOT / "text/LegacyText.java", f'"{marker}"')
        assert check("map.yml", f'label: "{marker}"')
    assert not java_color_errors(java, '"&limit=100" + "<accent>" /* "&a" */')
    assert java_color_errors(java, r'"\u00a7c"')
    assert java_color_errors(java, '"""\n&l\n"""')
    assert java_color_errors(Path("other/LegacyText.java"), '"&c"')
    assert check("gui.yml", "layout:\n  content:\n    - 1\n    - 2")
    assert not check("gui.yml", "layout: {content: [1, 2]}")
    assert check("gui.yml", "buttons: {}", "dont-edit-this: { version: 2 }\n")
    assert check("bingo/lang/fr.yml", "message: text", "")
    assert not check("gui.yml", 'title: "<primary>GUI"')
    base = "catalog: {games: {Bingo: {}}}\ngames: {Bingo: {}, common: {}}\n"
    assert not check("message.yml", base + 'track-1-spawn: "x, point-2: %arg1%"')
    for key in (
        "onCommand",
        "GameManager",
        "on-click",
        "constructor-3",
        "'audit-12'",
        '"msg1"',
        "step_2",
        "group-1.child",
    ):
        assert check("message.yml", base + f"root: {{nested: [{{{key}: value}}]}}")
    assert check("message.yml", base + 'label: "{0}"')

    def sample(name, path, key):
        body = "{" + key + ": {}}"
        for segment in reversed(path.split(".")):
            body = "{" + segment + ": " + body + "}"
        return check(name, body[1:-1])

    for name, sections in GAME_SECTIONS.items():
        for path in sections:
            assert any("canonical" in e for e in sample(name, path, "bingo"))
            assert not any("canonical" in e for e in sample(name, path, "Bingo"))
    assert not check("gui.yml", "map-editor: {games: {FourArena: {}}}")
    assert check("gui.yml", "games: {FourArena: {}}")
    for bad in (
        "p: {pitch: 0, yaw: 0}",
        "a: {yaw: 0}\nb: {pitch: 1}",
        "p: 'w:-1.1:2:3:4:5e-2'",
        "p: {'==': 'Vector'}",
        "- ==: org.bukkit.util.Vector",
        "p: {==: org.bukkit.Location}",
        "world_key: old",
        "p: {world: arena}",
    ):
        assert check("map.yml", bad)
    assert check("map.yml", "spawns: [{x: 1, y: 2, z: 3}]")
    assert check("map.yml", "prepare: {published: true}")
    assert check("test/events/smoke.yml", "rounds: [{game: tntrun, map: sample}]", "")
    assert not check("map.yml", "replication: {step: {x: 64, y: 0, z: 0}}")
    assert check("bingo/map.yml", "p: {world: a, x: 1, y: 2, z: 3, yaw: 0, pitch: 0}")
    for retired in (
        "minehunt/map.yml",
        "bingo/lang/zh_CN.yml",
        "schedule-message.yml",
        "bingo/config.yml",
        "area.yml",
        "template.yml",
    ):
        assert check(retired, "")


def java_files(module: Path):
    for directory, children, files in os.walk(module):
        children[:] = sorted(set(children) - IGNORED)
        for name in sorted(files):
            if name.endswith(".java"):
                yield Path(directory) / name


def reactor_errors(root: Path, modules: list[Path]) -> list[str]:
    """Check declared internal edges, including unused reverse dependencies."""
    parent = ET.parse(root / "pom.xml")
    declared = {root / node.text.strip() for node in parent.findall("./{*}modules/{*}module")}
    errors = [
        f"{module.relative_to(root)}: reactor and module directories disagree"
        for module in sorted(declared ^ set(modules))
    ]
    projects = {module: ET.parse(module / "pom.xml") for module in modules}
    artifacts = {pom.findtext("./{*}artifactId"): module for module, pom in projects.items()}
    layers = ["core-spi", "core-runtime", "core-games", "core-plugin"]
    graph = TopologicalSorter()
    for module, pom in projects.items():
        for dependency in pom.findall("./{*}dependencies/{*}dependency"):
            target = artifacts.get(dependency.findtext("./{*}artifactId"))
            if target is None:
                continue
            graph.add(module, target)
            if target.name in layers and (
                (module.name in layers and layers.index(target.name) >= layers.index(module.name))
                or module.parent.name in {"shared", "world"}
            ):
                errors.append(f"{module.name}: forbidden dependency on {target.name}")
    try:
        graph.prepare()
    except CycleError as cycle:
        errors.append("reactor cycle: " + " -> ".join(p.name for p in cycle.args[1]))
    return errors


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
    errors.extend(reactor_errors(root, modules))
    client = root / "harness/protocol-client/src"
    for source in [client, *(module / "src" for module in modules)]:
        for file in source.rglob("*"):
            if file.suffix.lower() in {
                ".mca",
                ".mcr",
                ".nbt",
                ".schem",
                ".schematic",
                ".zip",
            } or file.name in {"level.dat", "revision.yml"}:
                errors.append(
                    f"{file.relative_to(root)}: keep venue assets outside this repository"
                )
            if (
                file.is_relative_to(client)
                and "__tests__" not in file.parts
                and file.suffix in {".json", ".yml", ".yaml"}
            ):
                data = yaml.safe_load(file.read_text(encoding="utf-8"))
                if isinstance(data, dict) and data.keys() & {
                    "bounds",
                    "replication",
                    "course",
                    "works",
                }:
                    errors.append(
                        f"{file.relative_to(root)}: load venue geometry from external map.yml"
                    )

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
                domain = match[1].removeprefix("ink.ziip.championshipscore.")
                if (
                    kind == "main"
                    and domain in DOMAIN_ROOTS
                    and file.stem not in DOMAIN_ROOTS[domain]
                ):
                    errors.append(
                        f"{relative}: move implementation to a domain subpackage of {domain}"
                    )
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
                and name == "world/world-worker"
                and re.search(
                    r"\bnew\s+NativeTeamService\s*\(|\bNativeTeamService\s*\.\s*mainScoreboard\b"
                    r"|\.\s*(?:registerNewTeam|getMainScoreboard)\s*\(",
                    text,
                )
            ):
                errors.append(f"{relative}: Folia teams belong in WorkerTeamProjection")
            if kind == "main":
                for problem in java_color_errors(relative, text):
                    errors.append(f"{relative}: {problem}")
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
    names = configuration_names(root)
    expected = bundled_maps(root)
    actual = {file.relative_to(resources) for file in resources.rglob("map.yml")}
    for missing in sorted(expected - actual):
        errors.append(f"{missing}: missing bundled game map")
    for extra in sorted(actual - expected):
        errors.append(f"{extra}: unknown game directory, expected <game_slug>/map.yml")
    for file in sorted(
        file
        for module in modules
        for file in module.glob("src/main/resources/**/*")
        if file.suffix in {".yml", ".yaml"}
    ):
        text = file.read_text(encoding="utf-8")
        for problem in resource_errors(
            file.relative_to(root), text, file.is_relative_to(resources), names
        ):
            errors.append(f"{file.relative_to(root)}: {problem}")
        if (
            file.is_relative_to(resources)
            and file.name == "map.yml"
            and re.search(r"""^['"]?rules['"]?\s*:""", text, re.MULTILINE)
        ):
            errors.append(f"{file.relative_to(root)}: game introductions belong in rules.yml")
    return count, errors


def main() -> int:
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
