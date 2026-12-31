# Maintenance scripts

Run development commands from the repository root. Run the Folia supervisor in the world server's working directory. Keep one-time migrations, map batches, experiments, and reports under `/tmp` and out of Git.

## Development checks

Install PyYAML and Ruff in your Python environment. Use the dependency pins from CI. The layout and documentation scripts test their own rules at startup.

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts && ruff check scripts
git diff --check
```

| Script | What it tests and how to fix failures |
| --- | --- |
| [format-java.sh](format-java.sh) | Formats Java with Google Java Format in AOSP style with four spaces. The first run downloads the formatter and compares its SHA-256 digest before caching it. Use Bash, Git, curl, and a JDK. Omit `--check` to rewrite all Maven Java sources. |
| [check-source-layout.py](check-source-layout.py) | Inspects Maven dependencies, cycles, `DOMAIN_ROOTS`, package ownership, tests, empty packages, and game namespaces. Use the SPI to reach games from runtime. Move tests with their classes. |
| [check-docs.py](check-docs.py) | Examines Markdown links, anchors, tables, repository paths, local absolute paths, Java and JavaScript types, configuration keys, and obsolete syntax. Link each guide from the [index](../docs/README.md). |
| [check-spectator-contract.py](check-spectator-contract.py) | Detects unauthorized visibility calls and method references. Only `SpectatorManager` and `SpectatorStateService` own `GameMode.SPECTATOR`. Platform adapters toggle only non-player displays. Use `--strict` for a failing exit status. Run the [visibility tests](../docs/05-validation/02-spectator-visibility-validation.md) after repairs. |
| [game_catalog.py](game_catalog.py) | Reads canonical names and default game and system map paths from the SPI for both layout and documentation checks. |
| [test_host_deployment.py](test_host_deployment.py) | Uses Python and Node to test [tools/cc-bot](../tools/cc-bot) and its source manifest offline. |
| [world-reset-loop.sh](world-reset-loop.sh) | Supervises Folia, removes expired dimensions and stale Chunky jobs after exit, and handles [controlled restarts](../world/world-worker/README.md#world-reset). Requires Linux, Bash, coreutils with `mv -nT`, and hard links. |

The layout script also rejects Chinese text, legacy colors, internal singleton calls, retired types, and direct Bukkit scheduling in production session or arena code. Put messages and logs in YAML. Schedule work through lifecycle owners such as `PhaseGraph` and `RoundTasks`.

PyYAML preserves duplicate keys, order, and line numbers in the node tree. Fix headers, coordinates, palette tags, message keys, slots, and the 21 local templates in the [source configuration](../docs/03-operations/01-configuration-reference.md). Keep Worker and bot configuration with their owners. Exclude published maps, coordinates, and test schedule map names. Keep `target/`, `logs/`, `paper.pid`, and ZIP files out of the repository root.

### Tables that tests read

| Guide | Contract |
| --- | --- |
| [Game guide](../docs/02-games/01-games.md) | `GameTypeEnumTest` and the documentation script compare three columns with game names and commands. |
| [Game integration](../docs/04-development/06-game-integration.md#game-integration-table) | `FormalEventMapResolverTest` and the script read seven columns. Put other tables under separate level-two headings. |
| [Reconnection](../docs/04-development/11-engineering-constraints-and-standards.md#reconnection-by-game) | The script requires one three-column row for each of 23 games. |
| [Game test matrix](../docs/06-unattended-testing/02-game-test-matrix.md) | `harness/protocol-client/src/__tests__/matrix.test.js` looks for all 23 command tokens. |

See the [release checklist](../docs/04-development/11-engineering-constraints-and-standards.md#release-checklist) for Maven and protocol client tests.

## BuildMart review

Save the material area in Studio to refresh `assets/material-manifest.yml`. Set `BLUEPRINTS` to the blueprint file or directory and `MAP_DIR` to the map directory that contains `map.yml` and `assets/`. The [Python audit](buildmart_blueprint_audit.py) estimates material coverage and crafting difficulty without writing to blueprints, configuration, or worlds.

```bash
python3 scripts/buildmart_blueprint_audit.py "$BLUEPRINTS" \
  --manifest "$MAP_DIR/assets/material-manifest.yml" --area-config "$MAP_DIR/map.yml" \
  --markdown /tmp/buildmart-audit.md --csv /tmp/buildmart-audit.csv \
  --json /tmp/buildmart-audit.json
```

Test actual recipes and survival placement on Paper as described in [blueprint validation](../docs/05-validation/04-buildmart-blueprint-validation.md).
