# Presentation resources

Games supply facts and numbers. YAML defines text and appearance. Renderers build components for each viewer. Keep eligibility and actions in game logic. A button icon cannot identify its action and a sidebar cannot maintain a second score. Remote matches freeze presentation at startup and reuse that snapshot through reconnects and recovery.

## Load a complete snapshot

Managed YAML begins with `dont-edit-this.version`. Each module bundles its defaults. Resolve runtime files through `PluginPaths`. At startup, `PluginLayoutMigrator` tests writable locations and `ConfigUpgrade` applies incremental changes in order while retaining administrator values. See the [configuration reference](../03-operations/01-configuration-reference.md).

| Loader | File | Validation |
| --- | --- | --- |
| `MessageConfig` | `config/message.yml` | Declare groups with `@ConfigSections`. `ConfigurationFields` tests duplicate paths, field types and assignability for theme, catalog, messages and styles. |
| `GuiConfig` | `config/gui.yml` | Merge overrides onto layouts, shared buttons, states and hotbars. Resolve `use:`, slots, materials and lore lists in rendering order. |
| `SidebarConfiguration` | `config/scoreboards.yml` | Validate structure, the 15-line limit, native fields and map overrides. Resolve values by viewer and session. |
| `GameIntroductions` | `config/rules.yml` | Once the palette loads, validate four plain text sections, announcement `<accent>` markup, a 30-code-point line limit, countdowns and voting. |

Build a complete candidate on startup and reload. Publish the main configuration atomically as `CoreConfigSnapshot` only after every field passes. Keep the entire previous snapshot on failure.

Distinguish missing keys, explicit nulls and wrong types. Missing keys inherit defaults. Use `[]` to clear lore. Report type errors with their paths. Newly opened windows use the new snapshot. Clicks in older windows still require the original owner and context.

## Theme and text substitution

Use `ThemePalette` labels in menus, introductions and messages. The nine labels are `<primary>`, `<muted>`, `<subtle>`, `<highlight>`, `<accent>`, `<success>`, `<info>`, `<danger>` and `<special>`. Explicit color values belong in the palette, brand gradient, game catalog and world text backgrounds.

`ThemeRenderer` registers standard and semantic tags, then `<brand>`, then prefixes. Prefixes can use the brand and styles. The built-in `<prefix:cc>`, `<prefix:admin>`, `<prefix:daily>`, `<prefix:team>`, `<prefix:spectator>`, `<prefix:event>` and `<prefix:studio>` include spacing. Close `<bold>` at the end of the intended span.

`RichMessageFormat` parses trusted configuration templates into Adventure components. Use `LegacyText` only at old string interfaces, historical data and protocol boundaries. Keep legacy color codes out of YAML and production Java. Never parse logs, player names, chat or anvil input as templates.

Use `ComponentTemplates` for components or `MessageTemplate` for strings. Replace each parameter once in the original template nodes. Wrap external text with `Component.text`. Pass existing components directly to preserve translation arguments, clicks and hover content.

```java
var line = ComponentTemplates.render(
        "<prefix:team><primary>%player% <muted>%message%",
        Map.of("%player%", Component.text(playerName), "%message%", message));
```

A player name containing markup or `%message%` stays literal. Never parse the completed result again. `GuiItemLore` identifies standalone line markers in the original template before inserting dynamic rows and expanding parameters once. A team name containing `%teams%` cannot insert extra rows.

## Message ownership

Before adding text to `config/message.yml`, identify its reader, snapshot time and parameter sources.

| Top-level keys | Owner and use |
| --- | --- |
| `dont-edit-this` | Structure header for `ConfigUpgrade` |
| `palette`, `brand`, `prefixes` | Shared theme |
| `catalog` | `GameDisplayCatalog` for all 23 games |
| `presentation` | Identity, chat, duration, world text and material signs |
| `server`, `admin` | Player notices and administrator feedback |
| `event`, `team`, `daily`, `spectator` | Competition, teams, free play and viewing |
| `studio`, `games` | Editing prompts in `studio.games.<PascalCase>`, match text in `games.<PascalCase>` and shared text in `games.common` |
| `logs` | Diagnostics, `logs.games.<PascalCase>` and `logs.games.common` |

Use `GameTypeEnum.configurationName()` for `catalog.games.<PascalCase>`. Require nonempty `name` and `english-name`, valid `material`, `category` and `summary`, and a semantic `color` or `#RRGGBB` override. Missing individual overrides inherit defaults. Publish the catalog through `MessageConfig.gameCatalog()`. Enums, menus and adapters read `MessageConfig.gameDisplay(game)`. Resolve map registrations, command aliases and template directory names independently of display names.

### Name and migrate keys

Organize keys by domain, situation and outcome. Except for canonical game names, use lowercase words with hyphens as in `studio.session.start-failure.unpublished` and `games.common.start-validation.team-busy`. Avoid numeric endings, serial numbers and Java class or method names. Give distinct meanings separate keys even when the current wording matches.

Use `description` for command summaries and `usage` for syntax. Use named placeholders such as `%player%` and `%arg1%`, starting at one. Avoid positional MessageFormat arguments. `MessageConfig.codeText` accepts full paths and `logText` reads only `logs.*`. Keep stack traces, keys and internal paths out of player feedback.

When renaming keys, update declarations, dynamic paths, defaults and tests together. Document where existing overrides move during upgrade. Run `LanguageResourcesTest` for leaf keys and Java references and enumerate every dynamic value. Run `PresentationUnificationGuardTest` for catalog, header, naming, theme and template rules.

## Declarative menus

`MenuId` declares the configuration path, paging and item family. `MenuLayout` computes window size, content slots, borders, fixed buttons and empty states. `GuiMenu` binds inventory views to actions. Retain the layout and target snapshot at render time. Never derive clicks from titles, material, names or enum position.

### Inherit buttons and assign slots

Apply default item values, shared `buttons.*`, applicable `teams.buttons.*` and local fields in that order. At each layer, `states.*` replaces only explicitly defined fields. Resolve shared `use:` references at load time and reject missing ones.

```yaml
buttons:
  daily-record:
    title: "<primary>%name%"
items:
  map: {use: daily-record, lore: ["%records%"]}
```

Read compact arrays such as `[0, 1, 2]` in order. Reserve fixed controls before paging so empty states cannot cover navigation. To center a page by item count, set entries such as `"2": [21, 23]` under `layout.content`. `MenuLayout.pageSlots` computes the last page and falls back to all available slots on conflict. Each refresh must clamp the page, discard previous targets and rebuild slot mappings. Hidden buttons cannot remain active.

### Lobby, teams and rankings

Statistics detail titles use `daily.menus.statistics-screen.items.game.states.detail.title` with `%game%`. Leaderboards use `daily.menus.leaderboard-screen.items.category.states.detail.title` with `%board%`. Reuse catalog names from entry cards. Collaboration prompts live in `message.yml` at `studio.visit`. Insert `%map%` as plain text.

| Consumer | Catalog data and local behavior |
| --- | --- |
| `DailyGameMenu` | Use catalog icon, name, category and summary. Select `available`, `waiting`, `selected` or `selected-waiting` under `buttons.daily-game-card`. |
| `VoteMenu` | Use the same fields with `available`, `selected` and `leading` under `buttons.voting-game-card` by vote count and share. |
| `DailyRecordItem` | Combine icon and name color with `buttons.daily-record.states.<PascalCase>`. Keep map names and use statistics from the service. |
| `SpectateMenu` | Override default arena icon and color through `spectator.styles.games.<PascalCase>`. Read phase and target separately. |
| `GameStudioHubGui` | Use registered names and icons. Read editing locks, map lists and validation results from Studio. |

Game cards inherit shared buttons by path. Add only changes under `daily.menus.game-selection-screen.items.games.<PascalCase>` and `voting.menus.ballot.items.games.<PascalCase>`. Supply category and summary as trusted components. Use `FourArena` only under `map-editor.games` for the shared four-zone layout.

`DailyMenuPage` and team lists use actual window capacity. Bind member actions to the selected UUID and original team object. Before handling a click, confirm permission, connection and target state. After the database write, return to the entity thread and compare the latest request and open inventory. Discard stale feedback without reversing an accepted [team write](08-data-and-delivery.md#teams-and-identity).

### Player and spectator menus

Core and Worker share `PlayerListPresentation`, `PlayerListMenu` and `InventoryMenuLayout`. Refresh rosters when paging and confirm eligibility on click. After closing, compare connection, session, role and window ownership before forwarding an action. Leave arena changes and teleports to `SpectatorManager` or the Worker session. See [spectator visibility](03-spectator-visibility-contract.md).

The top row filters all players, active competitors, sidelined competitors and spectators. Default to active competitors. Reset to page one on filter changes. Group by status, then list teammates first and sort by team and player names. Pages default to 36. A head click must confirm UUID, role and zone. If the target changed, refresh the list only. Keep the Bingo teammate layout.

Render the identity prefix with the match theme and append the literal player name. Use online profile skins. On Folia, read the profile on the target entity thread and confirm the window and slot on the viewer thread. Following another player updates the sidebar without showing the target’s name in the action bar.

The zone selector counts teams, assigned players and active players from this round. Use current gameplay eligibility for presence. List split teams separately per zone. Sort teams by active count and show active members first. Use `spectator.menus.sub-arena-selector.items.destination.roster` in `gui.yml`.

| Condition | Display |
| --- | --- |
| At most two teams of up to three each | Append absence status to names. |
| One or two teams | Show up to two lines of names per team. |
| More than two teams | Show one line per team. Expand at most four teams per zone. Count remaining players and teams. |

The audience toggle prefers zero-based `spectator.hotbar.audience.slot`, default 3. Core avoids arena tools and role controls. Worker avoids cards, compass, speed and exit controls. Restore the saved slot on departure. Glass shows other spectators dimly by default. Gray dye hides them. Save the preference across matches in the local player persistent data key `championshipscore:spectator_view`. Read `DIM` and `FULL` as `VISIBLE` and preserve `HIDDEN`.

Both remote games reuse `spectator.hotbar.leave` and prefer zero-based slot 5. At manifest creation, Core selects a free slot if cards, teleport or speed controls occupy it. Worker assigns the audience toggle last. When reading legacy hotbars with an older or absent header, preserve controls and add the default exit button.

Override [shared defaults](../../shared/common/src/main/resources/presentation/spectator-view.yml) by relative path under `spectator.view` in `gui.yml`. Roles and categories use plain text. Buttons, hints and sidebar lines use theme templates. Prefer a divider for the viewer’s identity. Sidelined players retain their original team. Viewing another team changes only focus and data. Keep `{viewer.status}`, rankings and footer within 15 lines.

### Map editing and anvil input

Open Studio from `map-editor.menus.studio-hub`. Use `step-list` for the four-page inspector and `prepare-toolbar.items` for compass and brush appearance. Bind the window to its original draft and configuration snapshot. When a draft changes, request copy, deletion and input again.

`AnvilInputMenu` manages the container, placeholder items and callbacks. `AnvilInputGui` handles business rules. The protocol fixes input at slot 0 and result at slot 2. Keep the actual prefilled name and take hints and lore from `buttons.editor-input`.

Confirm connection, permissions and draft before and after validation and after closing. Esc schedules a return on the next entity tick. Cancel it if a new window opens first. On reconnect, rejected scheduling, draft release or unload, clear placeholders and invalidate pending callbacks.

### Voting and packet volume

At 64 simultaneous voters, avoid rebuilding every inventory on each click. `VoteManager.requestBallotRefresh` combines changes within a tick and binds work to the ballot generation. `VoteMenu` redraws only windows still open for their original holder. Discard stale tasks on generation changes, stop, sealing and reveal. Clients deduplicate by window ID and `window.revision`.

Use the same `VoteManager` counts and seal state for menus, sidebars and placeholders. While sealed, hide candidate counts, shares, bars and lead markers everywhere. Reveal only the closing snapshot.

## Focus, notifications and sidebars

### Spectator focus

Keep one `SpectatorFocusResolver` per local session. Prefer a valid choice from the current round. Eliminated players default to their team. External spectators focus by zone, workstation or competitors within 12 blocks. Focus affects only sidebar data. Gameplay status takes priority over focus hints. Only team scores and personal awards of at least 15 points trigger those hints.

Slot 2 in `spectator.hotbar` lets external spectators switch zones or eliminated players follow teammates. Slot 4 reuses the virtual map channel for FrostbiteConquest and BuildMart. Update markers per viewer. FrostbiteConquest cycles through teams and overview. In BuildMart, left-click switches between base and resource center and right-click opens locations. Clear projections and channel records on exit. Both Bingo servers highlight rankings and task counts for the viewed team card.

### Notifications and sound

Use `CoreMessages.sendActionBar` or `ChampionshipPlayer.sendActionBar` for ongoing state and `CoreMessages.pushToast` for brief messages. `ActionBarCompositor` places notices beside state from the last 1.5 seconds. Notices default to 2.2 seconds. Combine similar scores within one second. Formal games show weighted and raw scores. Clear UUID state on disconnect or match change.

Within 250 milliseconds, `SoundCueProfile` permits only higher-priority interruptions. Priority descends from kills to team awards or at least 60 points, personal awards of at least 10 points and small rewards. Space small cues by 800 milliseconds. Suppressed attempts do not extend the interval.

Use `GameAudience.arenaSound` for shared arena sounds at 55% volume for spectators. Use `GameAudience.participantSound` for active competitors only. For individual playback, test `isGameplayParticipant` first. Worker Bingo combines task and line completion into one delivery. Play only the line sound for a line and send text alone during settlement.

### Identity and status

Configure `prefix`, `game-label`, `inactive-name-color`, `identity`, `chat` and `daily-chat` under `presentation.player`. Use `%player%` for role color, `%player_name%` for plain names and `server.player-identity` for neutral notices. `DurationText` switches to minutes and seconds only above 60 seconds.

`CoreSidebarManager` builds a `SidebarContribution` per viewer. `ArenaSlot` delegates through the active `MatchSession` to `<Game>Sidebar` for native `{...}` fields. Lobby templates read `{lobby.*}`. Custom templates can enable `settings.papi-fallback`. Native fields do not register PAPI extensions automatically.

| Surface | Fields |
| --- | --- |
| Sidelined players | `SidelineLabels` uses `spectator.sideline.*` and `spectator.status-tag`. Place `{viewer.status}` after arena status and leave it empty for active players. Use `spectator.tab-status` and `spectator.sideline-badge` for Tab and teleport menus. |
| External spectators | `game.role-spectator`, `spectator.viewer-badge` and frozen `sidebar.viewer-status` |
| Studio | `MapSidebarPresentation` uses `presentation.map-status`, `presentation.map-edit` and publication prompts. |
| Remote Bingo | `SidebarConfiguration.bingoWorkerFields()` exports shared fields. `WorkerSidebar` supplies live data. |

## World text and items

`WorldTextStyles` reads `presentation.world-text` per field in this order. Try the runtime profile, built-in profile, runtime defaults and built-in defaults. `TextDisplayStyle` validates orientation, alignment, width, shadow, background, opacity and light. Use `native` or `#AARRGGBB` for background. Both light channels at `-1` use ambient light. Otherwise both must be 0 through 15. Style cannot change position, culling, visibility permissions, owner or lifetime.

| Object | Rendering contract |
| --- | --- |
| Race labels, RiptideRush lessons, CraftingFeast stations and signs, IAmNotARobot hints | Apply profiles on creation or existing updates. Preserve distance, sprint and spectator policies and translated components. |
| BuildMart signs | `MaterialDisplayFormat` reads `columns`, `style`, `entry` and `separator` from `presentation.material-display`. Wrap at a positive column count. Use vanilla translated `%material%` and game-provided `%count%`. |
| Pickups | `GamePickup` renders static or rotating items. Arenas own eligibility, rewards, cooldown and removal. Compose held descriptions with `games.common.game-pickup.held-name`. |
| FrostbiteShowdown | `FrostbiteItemPresentation` reads names, descriptions and lore from `games.FrostbiteShowdown`. Preserve material, persistent data, unbreakable state and individual UUIDs. |
| Laser gear | `LaserGunMenu` pages `laser.menus.gun-selection` by actual slots. `LaserEquipmentItems` reads `laser.equipment` and `buttons.laser-gun`. Validate gun materials. `LaserGunItems` fixes bullet and sword materials. Bind callbacks to round, role and current life. |

Keep mode projection, entity visibility and Tab profiles independent. Blink-Cut rebuilds tracked entities without changing online profiles or skin signatures. Apply respawn equipment at the destination and timed glow after reveal. Compute invisibility bits per viewer without changing competitor effects. See the [visibility contract](03-spectator-visibility-contract.md).

## Remote tasks and cards

At remote match creation, `BingoManifestFactory` and `MineHuntManifestFactory` freeze messages, sidebars and menus in `protocol.model.WorldMatchPresentation`. `PresentationBundle` computes a SHA-256 digest over length-prefixed UTF-8 data sorted by key. Worker validates the digest before parsing and reads only the frozen bundle during play.

On Core, `DailyMineHuntMenu` displays `games.MineHunt.factions` and binds choices to player, connection and preference window. After start, Worker consumes only the frozen roster and text.

Include all seven status fields in addition to the theme and game text.

| Destination | Required fields |
| --- | --- |
| Tab | `tab.waiting-status`, `tab.eliminated-status` |
| Sidebar | `sidebar.waiting-status`, `sidebar.eliminated-status` |
| Spectators | `spectator.waiting-badge`, `spectator.eliminated-badge`, `spectator.viewer-badge` |

Reject preparation at admission for missing required fields or invalid templates. Before upgrading shared fields, drain old matches and replay queues. Generate replacement manifests with the new Core.

| Frozen data | Worker behavior |
| --- | --- |
| `presentation.theme.*`, `presentation.player.*` | Rebuild colors, brand and prefixes with `ThemePalette.from`. Render identity, chat and time per session. Preserve original full-line `renderedJson` components. |
| Task text and win conditions | Core’s `BingoRuleText` generates mode-specific hints. Include `display.text-version`, name, description line count and every line on each task. `WorkerTaskDisplay` parses once for maps, menus and completion messages. |
| `gui.card.*`, `gui.card-task.*` | `BingoCardMenuConfig` freezes layout and task states. `BingoCardMenu` chooses a 3, 4 or 5 square layout via `CardSize`. Hidden and locked cells must conceal task details. |
| `spectator.view.*` | Freeze role names, preference buttons, categories, sidebar templates and slot preferences. Preserve older sidebars and fill optional gaps from shared resources. |
| `gui.spectator-controls.*` | `SpectatorControlsPresentation` freezes distinct card, teleport, speed and exit slots from 0 through 8 and keeps runtime speed parameters. |
| Teammates and spectators | Freeze titles, layouts, buttons and lore. Resolve live lists and eligibility from the match registry and confirm on the target entity thread. |

Core’s `MessageService` reads text and lore from `MessageConfig`. For shared changes, consult [Bingo development](10-bingo-development.md).

## Authentication and tests

AuthBridge and AuthProxy read `messages` in their own `config.yml`. They share `BanPresentation` and the built-in theme independently of match snapshots. Configure default reasons, unknown expiry, date format and time zone under `ban-presentation`. Use `expiry-format: raw` for the original value and `expiry-zone: system` for system time. Substitute reason and expiry once.

1. Test defaults, partial overrides, explicit empty lists, invalid types and fallback after removing overrides.
2. Put MiniMessage tags and placeholders in player names, team names and chat. Make sure they remain literal after one substitution.
3. Page, close and reopen menus before triggering delayed callbacks. The old window must leave the new one intact.
4. On both Core and Worker, test admission, reconnect, snapshot reuse and rejection of missing fields. Record JUnit results separately from live server tests.
