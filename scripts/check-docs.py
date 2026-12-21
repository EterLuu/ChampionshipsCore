#!/usr/bin/env python3
"""Check that project documentation stays in sync with the code base.

Verifies, using only the Python standard library:

* docs/README.md links to every guide under docs/;
* relative Markdown links resolve to files and local heading fragments;
* Markdown tables have consistent column counts;
* repo-relative file paths quoted in documentation exist;
* referenced Java types have source files and retired runtime types stay banned;
* dotted configuration keys quoted in documentation appear in code/resources;
* game display names in ``docs/02-games/01-games.md`` match ``message.yml``.

Run from the repository root:

    python3 scripts/check-docs.py
"""

from __future__ import annotations

import os
import re
import sys
import unicodedata
from pathlib import Path
from urllib.parse import unquote

from game_catalog import configuration_names

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS = os.path.join(ROOT, "docs")

SKIP_DIRS = {".git", "node_modules", "target", "versions", "libraries", ".paper"}

# Class-name suffixes that identify project types worth verifying.
TYPE_SUFFIXES = (
    "Manager",
    "Config",
    "Configuration",
    "Handler",
    "Command",
    "Enum",
    "Service",
    "Dao",
    "DaoImpl",
    "Gui",
    "Menu",
    "Area",
    "TeamArea",
    "Instance",
    "Listener",
    "Scheduler",
    "Controller",
    "Resolver",
    "Registry",
    "Session",
    "Slot",
    "Sidebar",
    "Scope",
    "Events",
    "IntroductionArena",
    "Planner",
    "Definition",
    "Provider",
    "Loader",
    "Task",
    "Token",
    "Event",
    "Rule",
    "Arguments",
    "Selection",
    "Context",
    "Policy",
    "Snapshot",
    "Codec",
    "Transport",
    "Cache",
    "Store",
    "Factory",
    "Adapter",
    "Parser",
    "Writer",
    "Reader",
    "Tracker",
    "Steps",
    "Flow",
    "Plan",
    "Model",
    "Variant",
    "Engine",
    "Pool",
    "Gun",
    "Presentation",
    "Layout",
    "Page",
    "Format",
    "Builder",
    "Support",
    "Gateway",
    "Router",
    "Authority",
    "Migrator",
    "Composer",
    "Lease",
    "Graph",
    "Trait",
    "Paths",
    "Journal",
    "Driver",
)

# Always forbidden, even if a stale source file or an external exception exists.
RETIRED_IDENTIFIERS = {
    "BaseGameInstance",
    "BaseMultiTeamGameInstance",
    "BasePairedGameInstance",
    "BaseGameInstanceManager",
    "GameInstanceHandler",
    "RemoteBingoInstance",
    "ScheduleMessageConfig",
    "SidebarTokenMigration",
    "MapTemplateMigrator",
    "PluginConfigLocationMigrator",
    "PrepareModeInventory",
    "ConfirmWorldStep",
    "RiptideIntroductionArenaStep",
}

# Identifiers that come from dependencies or other repositories.
EXTERNAL_IDENTIFIERS = {
    "AsyncChatEvent",
    "AuthBridge",
    "AuthProxy",
    "ChampionshipsAuthBridge",
    "ChampionshipsAuthProxy",
    "ChampionshipsWorldWorker",
    "FastBoard",
    "OfflinePlayer",
    "PhaseTracker",
    "PlayerMoveEvent",
    "Context",
}

# Runtime/config-relative paths that are not repository files.
RUNTIME_PREFIXES = (
    "plugins/",
    "config/",
    "games/",
    "templates/",
    "state/",
    "logs/",
    "test/",
)

FILE_EXTS = (
    ".java",
    ".json",
    ".yml",
    ".yaml",
    ".md",
    ".properties",
    ".sh",
    ".py",
    ".jsonl",
    ".schem",
)


def walk_files(predicate):
    for base, dirs, files in os.walk(ROOT):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        for name in files:
            if predicate(name):
                yield os.path.join(base, name)


def markdown_files():
    return list(walk_files(lambda n: n.endswith(".md")))


def load_text(paths):
    for path in paths:
        try:
            with open(path, encoding="utf-8") as source:
                yield path, source.read()
        except FileNotFoundError:
            continue


LINK_RE = re.compile(r"\]\(([^)\n]+)\)")
SPAN_RE = re.compile(r"`([^`]+)`")
KEY_RE = re.compile(r"^[a-z][a-z0-9-]*(?:\.[a-z0-9<>_*\-]+)+$")
# Also recognize qualified names, generic arguments and member references.
CAMEL_RE = re.compile(r"(?<![A-Za-z0-9_])[A-Z][A-Za-z0-9_]+")


def link_target(raw):
    parts = raw.strip().split()
    return parts[0] if parts else ""


def is_external(target):
    return target.startswith(("http://", "https://", "mailto:", "ftp://", "tel:"))


def resolve(base_file, target):
    path = unquote(target.partition("#")[0])
    if not path:
        return base_file
    if path.startswith("/"):
        return os.path.normpath(path)
    return os.path.normpath(os.path.join(os.path.dirname(base_file), path))


def prose_lines(text):
    """Yield numbered documentation lines outside fenced examples."""
    fence = ""
    for number, line in enumerate(text.splitlines(), 1):
        marker = re.match(r"^ {0,3}(`{3,}|~{3,})(.*)$", line)
        if marker:
            run, rest = marker.groups()
            if not fence:
                fence = run
            elif run.startswith(fence) and not rest.strip():
                fence = ""
        elif not fence:
            yield number, line


def check_tables(documents):
    """Check pipe-delimited rows, ignoring escaped pipes in command syntax."""
    problems = []
    for path, text in documents:
        expected = 0
        previous = 0
        for number, line in prose_lines(text):
            line = line.strip()
            if not line.startswith("|") or not line.endswith("|"):
                continue
            columns = len(re.findall(r"(?<!\\)\|", line)) - 1
            if previous != number - 1 or not expected:
                expected = columns
            elif columns != expected:
                problems.append(
                    f"{os.path.relpath(path, ROOT)}:{number}: expected {expected} table columns, "
                    f"found {columns}"
                )
            previous = number
    return problems


def heading_anchors(text):
    """Collect explicit anchors and generate ATX heading slugs, including duplicates."""
    anchors = set()
    for _, line in prose_lines(text):
        explicit = re.fullmatch(r'<a id="([^"<>\s]+)"></a>', line)
        if explicit:
            anchors.add(explicit[1])
        heading = re.match(r"^ {0,3}#{1,6}\s+(.+)$", line)
        if not heading:
            continue
        title = re.sub(r"\[([^]]+)\]\([^)]+\)", r"\1", heading[1])
        title = re.sub(r"\s+#+\s*$", "", title).strip().lower()
        slug = "".join(
            char for char in title if char in " _-" or unicodedata.category(char)[0] in "LNM"
        ).replace(" ", "-")
        anchor = slug
        suffix = 0
        while anchor in anchors:
            suffix += 1
            anchor = f"{slug}-{suffix}"
        anchors.add(anchor)
    return anchors


def check_index_coverage(documents):
    index = os.path.join(DOCS, "README.md")
    contents = next((text for path, text in documents if path == index), None)
    if contents is None:
        return ["docs/README.md: missing documentation index"]
    linked = {
        resolve(index, target)
        for _, line in prose_lines(contents)
        for match in LINK_RE.finditer(SPAN_RE.sub("", line))
        if (target := link_target(match.group(1))) and not is_external(target)
    }
    return [
        f"docs/README.md: missing link to {path.relative_to(DOCS)}"
        for path in sorted(Path(DOCS).rglob("*.md"))
        if path.is_file() and str(path) != index and str(path) not in linked
    ]


def check_links(documents):
    problems = []
    anchors = {path: heading_anchors(text) for path, text in documents}
    for path, text in documents:
        for number, line in prose_lines(text):
            for match in LINK_RE.finditer(SPAN_RE.sub("", line)):
                target = link_target(match.group(1))
                if not target or is_external(target):
                    continue
                dest = resolve(path, target)
                fragment = unquote(target.partition("#")[2])
                source = f"{os.path.relpath(path, ROOT)}:{number}"
                if not os.path.exists(dest):
                    problems.append(f"{source}: broken link -> {target}")
                elif fragment and dest in anchors and fragment not in anchors[dest]:
                    problems.append(f"{source}: missing heading -> {target}")
    return problems


def repo_path_of(span):
    if span.startswith(ROOT + os.sep):
        return span
    head = span.split("/", 1)[0]
    if span.startswith(RUNTIME_PREFIXES) or "<" in span or ">" in span:
        return None
    if os.path.isdir(os.path.join(ROOT, head)):
        return os.path.join(ROOT, span)
    return None


def inline_spans(documents):
    for path, text in documents:
        for number, line in prose_lines(text):
            for span in SPAN_RE.findall(line):
                yield f"{os.path.relpath(path, ROOT)}:{number}", span.strip()


def check_paths(documents):
    problems = []
    for source, span in inline_spans(documents):
        if " " in span or "/" not in span or not any(ext in span for ext in FILE_EXTS):
            continue
        candidate = repo_path_of(span)
        if candidate and not os.path.exists(candidate):
            problems.append(f"{source}: missing path -> {span}")
    return problems


def inline_identifiers(documents):
    for source, span in inline_spans(documents):
        for match in CAMEL_RE.finditer(span):
            name = match.group()
            # Suffix patterns such as *TeamArea and <Game>Sidebar are not concrete types.
            if name in TYPE_SUFFIXES and span[: match.start()].endswith(("*", "<Game>")):
                continue
            yield source, name


def check_retired_identifiers(documents):
    # Also reject plain prose, fenced examples and names adjacent to Chinese text.
    return [
        f"{os.path.relpath(path, ROOT)}:{number}: retired type -> {name}"
        for path, text in documents
        for number, line in enumerate(text.splitlines(), 1)
        for name in CAMEL_RE.findall(line)
        if name in RETIRED_IDENTIFIERS
    ]


def check_identifiers(documents, java_classes):
    problems = []
    for source, name in inline_identifiers(documents):
        if name in RETIRED_IDENTIFIERS or name in java_classes or name in EXTERNAL_IDENTIFIERS:
            continue
        if name.endswith(TYPE_SUFFIXES):
            problems.append(f"{source}: unknown type -> {name}")
    return problems


def check_config_keys(documents, blob):
    problems = []
    for source, key in inline_spans(documents):
        if not KEY_RE.match(key):
            continue
        if key.endswith(
            (".toml", ".md", ".yml", ".yaml", ".json", ".java", ".properties", ".sh", ".py")
        ):
            continue
        last = key.split(".")[-1]
        if key in blob or last in blob:
            continue
        problems.append(f"{source}: unknown config key -> {key}")
    return problems


def parse_game_names(message_yml):
    section = re.search(r"^catalog:\n  games:\n((?:    .*\n|\n)*)", message_yml, re.MULTILINE)
    if not section:
        return {}
    entries = re.findall(r'^    (\w+):\n      name: "([^"]+)"$', section[1], re.MULTILINE)
    if len(dict(entries)) != len(entries):
        raise ValueError("Duplicate message.yml catalog game")
    return dict(entries)


def check_catalog(name: str, text: str, version: int, expected: set[str]) -> list[str]:
    """Scan the bundled block mappings directly so duplicate keys cannot be overwritten."""
    problems = []
    sections = {}
    current = None
    for number, line in enumerate(text.splitlines(), 1):
        line = line.partition("#")[0].rstrip()
        if not line:
            continue
        if not line.startswith(" "):
            current = line.removesuffix(":").strip("'\"")
            if current in sections:
                problems.append(f"{name}:{number}: duplicate section {current}")
            sections[current] = []
        elif current and re.match(r"^  \S", line):
            sections[current].append(line.strip())
    if sections.get("dont-edit-this") != [f"version: {version}"]:
        problems.append(f"{name}: expected dont-edit-this.version {version}")
    seen = set()
    for entry in sections.get("games", []):
        key = entry.partition(":")[0].strip().strip("'\"")
        if key in seen:
            problems.append(f"{name}: duplicate game {key}")
        seen.add(key)
    if missing := expected - seen:
        problems.append(f"{name}: missing games {sorted(missing)}")
    if unknown := seen - expected:
        problems.append(f"{name}: unknown games {sorted(unknown)}")
    return problems


RETIRED_CONFIG = re.compile(
    r"config/schedule-message\.yml|games/bingo/config\.yml|world_key|database\.tls"
    r"|schema-version|chat\.(?:player|daily|refugee|spectator)(?![a-z0-9_-])"
    r"|code-text\.|game-en\.|ux-p[0-3]|map-editor-(?:daily-party|spectator|bingo-teleport)"
    r"|(?:config|games|gui|message|rules|scoreboards|map|introduction|manifest|draft-meta|revision"
    r"|material-manifest|zh_CN|en_US)\.yml[`*\s]*(?:[（(]\s*)?v(?!2(?!\d))\d+"
    r"|&#(?:[0-9a-f]{6}|RRGGBB)|x:y:z:yaw:pitch"
    r"|[-+]?(?:\d+(?:\.\d*)?|\.\d+)(?::[-+]?(?:\d+(?:\.\d*)?|\.\d+)){4}",
    re.I,
)


def check_retired_config(documents):
    return [
        f"{os.path.relpath(path, ROOT)}:{number}: retired configuration -> {match[0]}"
        for path, text in documents
        for number, line in enumerate(text.splitlines(), 1)
        for match in RETIRED_CONFIG.finditer(line)
    ]


def test_retired_config():
    examples = [
        "config/schedule-message.yml",
        "games/bingo/config.yml",
        "world_key",
        "database.tls",
        "schema-version",
        "chat.player",
        "chat.daily",
        "chat.refugee",
        "chat.spectator",
        "code-text.foo",
        "game-en.foo",
        "ux-p0",
        "ux-p1",
        "ux-p2",
        "ux-p3",
        "map-editor-daily-party",
        "map-editor-spectator",
        "map-editor-bingo-teleport",
        "`config.yml` v27",
        "config/games.yml v1",
        "gui.yml v65",
        "gui.yml（v65）",
        "message.yml v77",
        "map.yml v1",
        "&#RRGGBB",
        "&#Ed0012",
        "x:y:z:yaw:pitch",
        "world:-2:3:4.5:6:0",
    ]
    for example in examples:
        assert check_retired_config([("nested/README.md", f"```yaml\n示例{example}\n```")]), example
    for name in ("SidebarTokenMigration", "MapTemplateMigrator", "PluginConfigLocationMigrator"):
        assert check_retired_identifiers([("AGENTS.md", f"示例{name}.run()")])
    assert not check_retired_config([("README.md", "`games.yml` v2，票据 v1，<accent>，1:2:3:4")])


def check_game_names():
    games_doc = Path(DOCS, "02-games", "01-games.md")
    resources = Path(ROOT, "core/core-runtime/src/main/resources")
    names = parse_game_names((resources / "message.yml").read_text(encoding="utf-8"))
    games = configuration_names(Path(ROOT))
    row = re.compile(r"\| \[([^\]]+)\]\(#[^)]+\) \| `([^`]+)` \| `([^`]+)` \|")
    problems = []
    if difference := set(names) ^ set(games):
        problems.append(
            f"message.yml: catalog.games differs from GameTypeEnum {sorted(difference)}"
        )
    if len(games) != 22:
        problems.append(f"GameTypeEnum: expected 22 games, found {len(games)}")
    game_resources = Path(ROOT, "core/core-games/src/main/resources")
    server_files = (
        "config.yml",
        "games.yml",
        "gui.yml",
        "message.yml",
        "rules.yml",
        "scoreboards.yml",
    )
    companions = ("auth/auth-bridge", "auth/auth-proxy", "world/world-worker")
    schemas = [
        *(resources / name for name in server_files),
        *game_resources.glob("*/map.yml"),
        game_resources / "riptiderush/introduction.yml",
        *(Path(ROOT, module, "src/main/resources/config.yml") for module in companions),
    ]
    for schema in schemas:
        header = "dont-edit-this:\n  version: 2\n"
        if not schema.read_text(encoding="utf-8").startswith(header):
            problems.append(f"{schema.relative_to(ROOT)}: expected v2 header at the top")
    for name, version in (("games.yml", 2), ("rules.yml", 2)):
        problems.extend(
            check_catalog(name, (resources / name).read_text(encoding="utf-8"), version, games)
        )
    documented = set()
    tokens = set()
    for line in games_doc.read_text(encoding="utf-8").splitlines():
        match = row.fullmatch(line)
        if not match:
            continue
        display, token, config = match.groups()
        if token in tokens:
            problems.append(f"docs/02-games/01-games.md: duplicate game {token}")
        tokens.add(token)
        documented.add(config)
        expected = names.get(config)
        if expected is None:
            problems.append(f"docs/02-games/01-games.md: {config} has no game display name")
        elif expected.strip("\"'") != display:
            problems.append(
                f"docs/02-games/01-games.md: {config} display name '{display}' "
                f"!= message.yml '{expected}'"
            )
    if difference := set(games) ^ documented:
        problems.append(
            f"docs/02-games/01-games.md differs from GameTypeEnum: {sorted(difference)}"
        )
    readme = Path(ROOT, "README.md").read_text(encoding="utf-8")
    count = re.search(r"(\d+) 个游戏项目", readme)
    if not count or int(count[1]) != len(games):
        problems.append(f"README.md: expected {len(games)} games")
    return problems


def main():
    test_retired_config()
    documents = list(load_text(markdown_files()))
    java_classes = {os.path.basename(p)[:-5] for p in walk_files(lambda n: n.endswith(".java"))}
    blob = "\n".join(
        text
        for _, text in load_text(
            walk_files(lambda n: n.endswith((".java", ".yml", ".yaml", ".json", ".properties")))
        )
    )

    problems = []
    problems += check_index_coverage(documents)
    problems += check_links(documents)
    problems += check_tables(documents)
    problems += check_paths(documents)
    problems += check_retired_identifiers(documents)
    problems += check_retired_config(documents)
    problems += check_identifiers(documents, java_classes)
    problems += check_config_keys(documents, blob)
    problems += check_game_names()

    if problems:
        print(f"Documentation check failed ({len(problems)} problem(s)):")
        for problem in problems:
            print("  -", problem)
        return 1
    print(f"Documentation check passed ({len(documents)} files).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
