# 地图模板、空间网格与世界虚拟化

ChampionshipsCore 把本地地图的“持久模板”与“运行世界”彻底分离：编辑走独立沙盒，发布生成不可变修订快照，开赛按需挂载只读共享世界或临时克隆世界，多轮赛程还可把多张消耗型地图拼进同一世界网格减少维度切换。

## 不可变发布修订

每个本地模板的发布目录 `templates/<game-slug>/<map>/revisions/rev_<N>/` 都是完整只读快照（包含 `revision.yml`、`map.yml`、`world/` 和 `assets/`）。运行时始终按同一修订号读取配置、世界和资产，严禁原地修改发布目录文件或经硬链接回写。

| 环节 | 要求 | 失败处理 |
| --- | --- | --- |
| 进入编辑 | `PrepareSessionManager` 抢占地图锁，核对基准修订和权限 | 拒绝冲突或过期请求 |
| 刷盘校验 | 完成副本同步、配置校验和世界卸载/刷盘，确认地形与 `world/entities/*.mca` 落盘 | 不以内存状态冒充磁盘状态 |
| 暂存发布 | `MapTemplateStore.stageRevision()` 打包已刷盘的世界、配置与同版资产 | 缺地形、机制实体或蓝图时直接中止 |
| 原子切换 | 切换 `manifest.yml` 并激活新修订（批量扩容任务通过 `sealUpgrade` 经 `flushEditor` 重挂复验后调 `publishSealed`） | 激活失败立即恢复原清单，保留旧租约 |

## 模板布局与目录标识

21 个模板游戏遵循一张地图对应一个 `MapTemplate`（`MapTemplateId` 由游戏枚举和注册名构成；`gameDirectory()` 通常为枚举名小写，例外为 `decarnival`、`frostbite-conquest`、`frostbite-showdown`；命令 `riptide` 对应目录 `riptiderush`）。下划线开头的系统模板（如 `riptiderush/_introduction`）不进入普通地图池。Bingo 读 `games.Bingo.presets`，速通猎人按代生成三维度，均不走本地模板目录。

`MapTemplateStore` 串行化 `publishRevision` 与 `rollbackRevision`：

- 发布时由 `nextRevision(id)` 分配递增版本号，写入 `revisions/rev_<N>/map.yml` 的 `prepare.revision` 并更新 `manifest.yml` 的 `current-revision`。
- 草稿目录 `draft/` 记录 `draft-meta.yml` 的 `based-on-revision`（首次发布前为 0），未发布草稿不可开赛。
- 回滚交换 `current-revision` 与 `previous-revision`，保留独立草稿，清理时保护仍被租约引用的修订。

## 模板版本与兼容性

`manifest.yml` 和 `revision.yml` 同时维护三个独立版本维度：YAML 结构版本（`dont-edit-this.version: 2`，由 `ConfigUpgrade` 管理）、内容修订号（`current-revision` / `previous-revision`）以及实测世界指纹（`world`）：

```yaml
dont-edit-this:
  version: 2
current-revision: 1
previous-revision: 0
world:
  format-version: 2
  min-data-version: 5023
  max-data-version: 5023
  server-data-version: 5023
  paper-world-version: 31
```

`TemplateWorldInspector` 扫描所有非空 Anvil 区块记录 `min-data-version` 和 `max-data-version`（布局 1 为旧嵌套/根 `level.dat`，布局 2 为 26.1+ 平铺 `region/` 与 `data/minecraft/`），读取 `paper-world.yml` 的 `_version`。只有当前服务器版本已知、布局匹配且最旧区块与 Paper 版本均未落后时，`TemplateWorldFormat.canLink` 才允许 COW 硬链接暂存；否则自动退回全量独立复制并告警。离线转换旧世界使用 `/cc map upgrade-world`（由 `TemplateWorldUpgrade` 串行分批加载旧区块并用 `retainOriginalSlots` 校验槽位，详见 [升级 Paper 世界](../03-operations/01-deployment-and-migration.md#升级-paper-世界)）。在测试环境中把 `CC_TEMPLATE_BASELINE_ROOT` 指向包含三服配置的只读基线副本即可启用 `TemplateBaselineTest` 做全量回归校验。

## 地图配置结构与模板局部坐标

本地模板使用 `<game_slug>/map.yml` v2，按需声明 `bounds.{min,max}`、`spawns.{spectator,introduction,introduction-game-mode}`、`replication.{count,origin,step,size}`（仅 TGTTOS 使用 `countdown-block-disappearance`）。展示资源归 `config/message.yml`、`config/gui.yml` 和 `config/rules.yml`，不写进地图快照。

所有模板草稿、发布版、激流教学点和 BuildMart 材料清单均保存局部坐标（`{x, y, z, yaw, pitch}` 或 `{x, y, z}`，位置 4 位小数、角度 2 位），严禁写世界名或网格偏移。`BaseGameConfig.runtimeView(world, dx, dz)` 在挂载时绑定目标世界并平移一次 X/Z；编辑沙盒用 `bindActiveRuntimeWorld` 零偏移绑定临时世界。`config.yml` 的 `lobby.location` 是唯一包含 `world` 字段的配置位置，`LobbyReturnLocations` 独立保存玩家 PDC 返回点。

## 消耗模式与世界租约

每款游戏的默认消费模式由 `TemplateConsumptionMode.defaultFor` 决定（单图可在清单覆写）：

| 消费模式 | 默认游戏 | 运行世界管理方式 |
| --- | --- | --- |
| `NON_CONSUMABLE` | AceRace、ParkourWarrior、ParkourTag、LaserBox、LaserShowdown、HotyCodyDusky、SulfurSoccer、CraftingFeast、IAmNotARobot、BattleBox、FrostHunter | `TemplateRuntimeService` 共享只读挂载 `inst_<game-slug>_<map-slug>_r<rev>`（`autoSave=false`）；占用期间发布登记 `pendingRevision`，末次释放后切版。竞速同图并发时由 `CountdownBlockDisappearance` 按查看者发虚拟方块；LaserBox 多对共用教学区各自持有独立租约与 `participants()` |
| `CONSUMABLE` | SkyWars、SkyBlockle、DragonEggCarnival、Dodgebolt、FrostbiteConquest、FrostbiteShowdown、RiptideRush、TNTRun、BuildMart、TGTTOS | `EphemeralWorldClone` 异步克隆独立 `run_<游戏>_<短标识>`（兼容时可先硬链接 `.mca`，挂载前拆开写入）；释放时主线程 `save=false` 卸载并后台删目录 |

- `ArenaLease` 先登记占用再异步准备文件、回主线程建世界，必须等 `ready()` 完成后才读写方块或传送，任何退出路径都需 `close()`；区块票据绑定世界对象本身。
- `config.yml` 的 `world-virtualization` 控制 `lazy-arena-loading`（默认 `false`）、`idle-unload-seconds`（默认 300）和 `ephemeral-cow-cloning`（默认 `true`）。
- `RuntimeWorldProtectionListener` 对 `inst_*`、`run_*` 做只读保护（仅本世界进行阶段的存活选手通过），`ArenaWorldListener` 控刷怪、珊瑚枯萎和生长，两者均排除 `edit_*`。
- 挂载时序：`ArenaSlot` 经 `beginLoading` 拿到租约和投影配置后创建 `MatchSession` → `onOpen()` 绑事件 → 世界就绪后 `prepareMountedRun()` 调 `onWorldsReady()`、`createVenue()` 和 `preloadLocations()` → 结算后 `resetArena()` 和 `releaseSession()` 释放（详见 [结算、展示结束与会话释放](07-match-lifecycle.md#结算展示结束与会话释放)）。

## 生存世界与代次轮换

Bingo 和速通猎人在本地（`ManagedWorldService`）和远程 `worker`（`ManagedWorldSlot`）均按代管理同种子三维度 `WorldTriad`（`<base>_g<N>`、`_nether`、`_the_end`），与常驻等待主世界隔离：

1. Paper 由 `PaperWorldLifecycleBackend`、Folia 由 `FoliaWorldLifecycleBridge` 挂载，设置边界和 `.cc_world_managed` 标记；`ChunkyGenerationScheduler` 串行预热三维度（低 TPS 自动延后），全部完成后写 `.cc_world_ready` 晋升（开赛或进人立即撤销凭据，空闲重启只复用最新完整代）。
2. `MultiWorldPortalRouter` 配合 `PaperPortalBackend` / `FoliaPortalBackend` 将传送门严格限定在当前活动代内，保护末地 `(100, 0)` 落地平台。
3. 关局撤人后异步新建并预热下一代，三维度就绪后整组切换，旧代确认无玩家、无区块票据、无活动区域后在全局线程关闭并异步删除目录（详见 [Worker 世界重置接入](../../world/world-worker/README.md#世界重置接入)）。

## 多轮空间网格

正式赛多轮连续使用已发布消耗型模板时（TGTTOS、TNTRun、SkyWars、SkyBlockle，以及选了多张不同图的 FrostbiteConquest、FrostbiteShowdown、RiptideRush），`ScheduleWorlds` 会把多轮地图打包到同一个合成世界，轮间同世界直接传送无需换维：

- `TemplateGeometry` 解析维度目录拒绝符号链接；`AnvilGridComposer` 用纯 Java 按每行 3 列、格距 8 region（4,096 格）拼接 Paper 26.3 的 Anvil 数据；`AnvilRegion` 与 `AnvilNbtCodec` 同步平移区块、实体和方块实体坐标。
- `GridCellBinding` 记录每格的模板、修订与 X/Z 偏移，通过 `BaseGameConfig.runtimeView` 注入运行坐标，绝不把网格偏移写回模板。注意赛程空间网格与单局内的 `PartitionedGridVenue`（`--arena` 分区）是两个独立概念。

## 编辑沙盒与发布

`/cc map` 通过 `GameStudioHubGui` 和 `StudioMapCatalog` 列出可编辑游戏，`PrepareSessionManager` 校验玩家归属与赛程预留后加地图锁并创建 `PrepareSession`：

- `TemplateEditorTarget` 优先从草稿（无草稿取当前版）复制独立沙盒世界 `edit_<游戏>_<地图>`，配置与资产隔离在 `state/.edit-*`；`PrepareWrites` 以对象身份与编辑代次保护异步保存，阻止过期回调提交。
- `StudioReplication` 区分 `PREBUILT` 与 `GENERATED`，在草稿保存 `prepare.replica-extent` 和 `prepare.replica-source` 跟踪旧副本范围，保证手动同步和发布前自动 `syncReplicas` 清理干净。
- `/cc map save` 存草稿留场，`/cc map publish [--stay]` 同步校验发布并更新基准，`/cc map exit` 存草稿退场，`/cc map discard` 弃改并删草稿，`/cc map rollback` 切回上一版。`PrepareSessionManager.unload()` 在停服时主动关闭沙盒并取消未完成写入。

## 地图重命名契约

`/cc map rename <游戏> <旧名> <新名>` 仅在目标地图无活动副本、无编辑会话且该游戏无进行中正式赛时允许执行，由 `MapRenameService` 按五步原子推进（提交前任何一步失败均按逆序回滚）：

1. 在 `ArenaSlotManager` 同时锁定旧名与新名（忽略大小写），分离旧实例并等待 DAILY 与积分写队列排空。
2. 通过 `PendingPointTransactionStore.renameWithRollback` 记录受影响的待写积分事务 ID（只针对捕获的 ID 补偿），再调用 `MapTemplateStore.renameTemplate(oldId, newId)` 原子移动模板目录并拒绝覆盖已有目标。
3. 同步更新草稿名称与 `FormalEventMapRename` 中的 `games.<PascalCase>.formal-maps`，重建目标运行实例（此阶段不占数据库连接）。
4. 后台事务 `MapRecordRenameTransaction` 更新 `player_points.area`、`daily_match_results.map`、`daily_player_records.map`、`daily_map_player_stats.map`、`daily_pkw_records.map` 和 `cc_maps`（冲突的 DAILY 统计按累加、`DailyMapMetrics` 合并、取更优值规则合并）。
5. 事务提交后开放新注册，经 `DailyStatsManager.reloadFromDatabase()` 在后台队列重读提交后的库表发布新快照。

后续新增任何持久化地图注册名的表，都必须同步接入 `MapRecordRenameMigration`。

## 模板规范化与蓝图缓存

`TemplateConfigNormalizer` 以 v2 为基线在内存中校验和规范化发布版配置。匹配赛建蓝图源文件存放在 `games/buildmart/blueprints/*.yml`，编译缓存存放在 `state/cache/buildmart-blueprints/*.ccbp`（`BinaryBlueprintCodec` 使用 `CCBP001` 头部 + GZIP 压缩的方块调色板与 ZigZag/VarInt 相对坐标）。`BuildMartBlueprint` 优先加载不早于 YAML 的 `.ccbp` 缓存，同时兼容独立二进制蓝图文件。
