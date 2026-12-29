# 地图模板、空间网格与世界虚拟化契约

## 不可变发布修订

`templates/<game>/<map>/revisions/rev_<N>/` 是完整快照。禁止原地写 `map.yml`、地形或实体 `.mca`、蓝图 `.schem`，也禁止通过硬链接间接修改。运行时始终按同一修订读取。改内容进入 `TemplateEditorTarget`，改世界格式走独立升级副本，回滚只通过受管版本切换。

| 提交点 | 执行条件 | 失败时处理 |
| --- | --- | --- |
| 打开工作区 | `PrepareSessionManager` 取得锁，核对基准修订和编辑权限 | 拒绝冲突或过期请求 |
| 冻结编辑内容 | 完成生成副本、配置校验、必要的区块与实体保存，等待卸载刷盘 | 禁止用内存对象代替落盘结果 |
| 暂存 | `MapTemplateStore.stageRevision()` 使用已刷盘的世界、配置和同版资产 | 缺失地形、`world/entities/*.mca` 中应有的机制树或蓝图时停止发布 |
| 切换 | 核对独立副本中的关键块、UUID 和乘客，确认新修订可激活 | 保留原清单和仍在使用的租约，不得手改旧版 |

`TemplateEditorTarget.persist` 保存当前世界后提交快照，`--stay` 保留编辑挂载。验收要独立核对磁盘，不能把内存校验当成刷盘证明。专用批处理的 `sealUpgrade` 经 `flushEditor` 排空写入、重新挂载、校验并卸载，`publishSealed` 再核对基准修订与管理器身份。

专用扩容先在控制台执行 `cc admin map-upgrade <目标> --audit`。重新挂载核验地形与实体后再发布。操作流程见[正式赛九图扩容](../02-games/03-map-editing.md#正式赛九图扩容)。

## 一张地图一个模板

21 个模板游戏遵循 `1 Map = 1 MapTemplate`。`MapTemplateId` 由游戏枚举和注册名组成。`gameDirectory()` 通常取枚举名小写，例外是 `decarnival`、`frostbite-conquest` 和 `frostbite-showdown`。命令 `riptide` 对应目录 `riptiderush`。注册名原样保留，生成世界名时才使用 `mapSlug()`。下划线开头的系统模板不列入普通地图池。Bingo 从 `games.Bingo.presets` 登记预设。速通猎人由执行端按代创建三维度，参数随开局清单冻结。

```text
templates/<game-slug>/<map>/
  manifest.yml
  revisions/rev_<N>/
    revision.yml
    world/
    map.yml
    assets/
  draft/
```

`MapTemplateStore` 统一解析路径。`manifest.yml` 记录 `current-revision`、`previous-revision`、环境、区域基准与 `consumption-mode`。配置和资产按同一版本读取。已发布时运行端只读该版，未发布的草稿可用于登记和编辑，不能开赛。禁止在根目录生成 `<game>/<map>.yml` 副本或就地修改历史版本。

`revisions/rev_<N>/map.yml` 的 `prepare.revision` 等于目录编号。发布时由 `MapTemplateStore.nextRevision(id)` 分配编号，当前版与 `manifest.yml` 的 `current-revision` 一致。结构版本 `dont-edit-this.version` 独立于发布序号。

编辑工作副本以打开时的当前版为基准，首次发布前为 `0`。保存或导入草稿时，`draft/map.yml` 的 `prepare.revision` 与 `draft/draft-meta.yml` 的 `based-on-revision` 保持一致。

`publishRevision` 与 `rollbackRevision` 在同一存储对象上串行执行。发布先暂存世界、配置、资产与版本元数据，再切换清单并激活。激活失败恢复清单。回滚读取版本元数据并交换当前版与上一版，保留独立草稿。清理时保护仍被引用的版本。

## 模板版本与兼容性

`manifest.yml` 与 `revision.yml` 都记录三个独立的版本维度。配置结构与所有版本化 YAML 共用 v2 基线，由 `ConfigUpgrade` 在内存逐步转换。内容修订由 `current-revision` 和 `previous-revision` 选择。世界兼容性根据发布副本实测，以下为 Paper 26.3 的示例。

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

`TemplateWorldInspector` 逐个读取非空 Anvil 槽位的根标签，取区块 DataVersion 最小值和最大值。发布服务器版本仅作记录。布局 1 包括嵌套维度或旧根 `level.dat`。布局 2 使用 26.1 起的平铺 `region/` 和 `data/minecraft/`。暂存区清除身份、锁和已有新维度数据的旧根元数据。Paper 配置版本读取 `paper-world.yml` 的 `_version`，缺失记 0。

`TemplateWorldFormat.canLink` 要求目标服务器 DataVersion 已知且为正，布局版本等于当前版本。布局低于 2、最旧区块低于当前服务器、或两端 Paper 版本都已知且模板较旧时，`inst_*`、`run_*` 整个挂载都使用独立复制，每张模板只警告一次。兼容时可对 `.mca` 启用 COW 硬链接暂存，挂载前仍须隔离写入。升级 Paper 后先执行 `/cc map upgrade-world --all --dry-run`，按[部署流程](../03-operations/01-deployment-and-migration.md#升级-paper-世界)处理。

### 升级与一致性验证

`/cc map upgrade-world <game> <map>|--all [--dry-run]` 使用已发布本地世界。`TemplateWorldUpgrade` 串行处理地图，在隔离副本每批最多加载四个过期区块。保存并卸载后，`retainOriginalSlots` 对照原地形、实体与兴趣点，拒绝丢槽并剔除额外槽位。发布前再次检查世界指纹、原清单、草稿和租约。禁止修改原版或用升级命令降级。回滚通过 `/cc map rollback <game> <map>` 切换清单。

用 `CC_TEMPLATE_BASELINE_ROOT` 指向包含 `paper`、`worker` 和 `proxy` 三个子目录的受限只读副本，执行根目录 Maven 测试即可启用 `TemplateBaselineTest`。这项验收针对 26.3 首版快照，检查 各运行配置的叶键、34 份模板及全部 207,478 个地形区块。升级后续版本时，应重新核对基线样本。

## 地图配置结构

21 项模板游戏提供 `<game_slug>/map.yml` v2。结构版本 `dont-edit-this.version` 与上文的发布序号独立。地图只记录适用的空间与机制参数。按需读取 `bounds.{min,max}`、`spawns.{spectator,introduction,introduction-game-mode}`、`replication.{count,origin,step,size}`，向量只含 `{x, y, z}`。只有 TGTTOS 保留 `countdown-block-disappearance`。游戏默认值、正式地图池与计分由 `config/games.yml` 提供。介绍与公告按游戏读 `config/rules.yml`。编辑页图标与名称来自 `GameDisplayCatalog`，工作室反馈使用 `studio.*` 语义键和 `ThemePalette`，按钮复用 `config/gui.yml` 的 `buttons.*`。展示资源不写进地图快照。

## 模板局部坐标

`templates/` 内草稿与每版 `map.yml` 只保存 `{x, y, z, yaw, pitch}` 或向量 `{x, y, z}`。三轴和角度分别四舍五入到最多四位和两位小数。禁止把位置写成字符串、携带世界标识或预先加上网格偏移。BuildMart 的 `assets/material-manifest.yml` 保留地图名和材料统计，省略世界名。激流教学场地的出生点也使用局部坐标。配置中显式世界只用于 `config.yml` 的 `lobby.location`。大厅位置按 `{world, x, y, z, yaw, pitch}` 排列。`LobbyReturnLocations` 为玩家 PDC 返回点另存完整世界标识。

`BaseGameConfig.runtimeView(world, dx, dz)` 为每个副本或网格单元创建独立视图。仅在解析时把 `(x, y, z)` 转为 `(x + dx, y, z + dz)`，保留朝向。Map Studio 不提供世界选择或确认步骤。`TemplateEditorTarget` 通过 `bindActiveRuntimeWorld` 在内存中解析当前沙盒，偏移为零。编辑只修改工作副本。

## 消耗模式与世界租约

`TemplateConsumptionMode.defaultFor` 决定游戏默认值，具体地图以清单为准。

| 模式 | 默认游戏 |
| --- | --- |
| `NON_CONSUMABLE` | AceRace、ParkourWarrior、ParkourTag、LaserBox、LaserShowdown、HotyCodyDusky、SulfurSoccer、CraftingFeast、IAmNotARobot、BattleBox、FrostHunter |
| `CONSUMABLE` | SkyWars、SkyBlockle、DragonEggCarnival、Dodgebolt、FrostbiteConquest、FrostbiteShowdown、RiptideRush、TNTRun、BuildMart、TGTTOS |

- `TemplateRuntimeService` 为非消耗型按需共享 `inst_<game-slug>_<map-slug>_r<rev>`，`autoSave=false`。教学模板 `riptiderush/_introduction` 也按非消耗型管理。占用期间发布只登记 `pendingRevision`，最后一次释放并回收旧世界后应用最新请求。赛道相同的 AceRace、ParkourWarrior 可并发开局。`CountdownBlockDisappearance` 按查看者用 `sendBlockChanges` 显示或清除倒计时门，离场时撤销该连接的虚拟方块，不能改动另一局的起跑门。
- 消耗型使用独立的 `run_<游戏>_<短标识>` 世界。发布或回滚时淘汰备用克隆，进行中的比赛保留原克隆。`EphemeralWorldClone` 异步暂存，启用写时复制时可先硬链接区域文件，跨设备或不支持链接时复制。挂载前拆开写入可能触及的链接，关闭自动保存也不能让 Paper 写入模板。释放时核实世界对象和目录归属，主线程以 `save=false` 卸载，成功后在后台删除。
- `ArenaLease` 把取得占用和可用时间分开。先登记租约，异步准备文件，再回主线程创建世界。等待 `ready()` 成功后才读取现场方块或传送，失败、取消和正常结束都须 `close()`。区块票绑定加载时的世界对象，不能凭名称释放替换后的世界。

`config.yml` 的 `world-virtualization` 下，`lazy-arena-loading` 默认 `false`，`idle-unload-seconds` 默认 300，`ephemeral-cow-cloning` 默认 `true`。启动预加载策略与模板的消费模式分别配置。空闲回收前核对玩家、准备、编辑、赛程、运行和租约，大厅不回收。

`RuntimeWorldProtectionListener` 对 `inst_*`、`run_*` 的破坏、放置、桶、悬挂物和编辑命令执行只读保护。只有本世界进行阶段的有效存活选手才通过该层检查，玩法仍可进一步限制。`ArenaWorldListener` 控制生物生成、残留实体、珊瑚、树叶及生长等环境变化。两层均排除 `edit_*`。

### 场地、会话与挂载时序

`ArenaSlotManager` 保存注册地图和副本，常驻 `ArenaSlot` 的寿命可以跨越多次世界挂载。`beginLoading` 取得本次租约并投影配置后才创建 `MatchSession`。`onOpen()` 可以绑定事件，读取世界与构造现场几何要等主世界和辅助维度都就绪。`prepareMountedRun()` 依次触发会话的 `onWorldsReady()` 和 `createVenue()`，再按 `preloadLocations()` 预热。

`resetArena()` 负责现场还原，等待挂载期间中止则跳过现场清理。`releaseSession()` 解除会话与事件绑定。场地复用和跨轮推进要核对原 `GameRun.restoration()`，共享模板的物理卸载另受租约限制。详见[展示结束与会话释放](07-match-lifecycle.md#展示结束与会话释放)。

### 共享教学区的租约

`NON_CONSUMABLE` 的 LaserBox 多对共用固定教学区。`LaserBoxIntroductionSession` 按场地维护准入，四道占位跨会话统计。每对的事件绑定只检查本场 `participants()`。先退出的一对只关闭自己的教学与作用域，最后一份租约释放后才允许回收或切版。禁止按世界名查出一个“当前教学局”供所有玩家使用。

## 生存世界与代次轮换

`worker` 上的 Bingo 和速通猎人各使用一个 `ManagedWorldSlot`。Core 在 LOCAL 模式下运行两款游戏也使用 `ManagedWorldService`，每槽独立换代。等待用的主世界独立常驻。`WorldTriad` 按同一种子组成 `<base>_g<N>`、`<base>_g<N>_nether` 和 `<base>_g<N>_the_end`。不用模板修订号或场地名称判断生存世界归属。

1. `PaperWorldLifecycleBackend` 负责本地挂载，`FoliaWorldLifecycleBridge` 在全局调度器中处理远端挂载。三维度分别设置边界和所有权标记。`ChunkyGenerationScheduler` 串行预热各维度，低 TPS 时推迟新任务。全部成功后才允许整组晋升。预热完成写入 `.cc_world_ready`。重启时仅复用最新的完整空闲代，按需扩大预热半径。比赛准备和玩家进入时立即撤销凭据。管理员可[修改后续参数](../03-operations/01-configuration-reference.md#世界游戏执行与调参)。
2. `MultiWorldPortalRouter` 按来源世界 UUID 查找活动代。`PaperPortalBackend` 处理原版传送事件。Folia 26.3 的原生异步传送走独立路径，`FoliaPortalBackend` 从入口绑定本代目的地。下界往返按比例换算并限制在目标边界，末地入口在 X=100、Z=0 附近保护落地平台。末地返回与复活须复查目的地归属。等待区、预热中的新代和退役代不得开启比赛传送门。
3. 关局后撤销本场门户、撤离玩家、释放票据，再构建并预热新代。空闲时每槽只保留一组三维度世界。新旧代 UUID 不得相交。Folia 旧代的三个世界都无玩家、无区块持有者、无活动区域时才在全局线程关闭。异步删除前逐个核对 `.cc_world_managed`。任何一维无法安全关闭都保留现场，监督重启还要等待两个槽空闲且全服无人。详见[重置接入](../../world/world-worker/README.md#世界重置接入)。

## 多轮空间网格

多轮空间网格按赛程布置地图。局内 `PartitionedGridVenue` 在本轮地图内部按队数选区。前者改变运行坐标偏移，后者只影响活动落点、边界、机制与旁观目的地。`--arena 2,4` 不会选中赛程网格的第二、第四张地图。

`ScheduleWorlds` 在正式赛准备时固定各轮地图，跨轮和结算期继续持有挂载。多轮全部使用已发布的消耗型模板时，TGTTOS、TNTRun、SkyWars、SkyBlockle 按轮组合，重复地图也能独占一格。FrostbiteConquest、FrostbiteShowdown、RiptideRush 选中多个不同模板时也可组合。轮间在同一世界内传送，避免重复切换维度。

1. `TemplateGeometry` 识别根维度、`DIM1` 和 `DIM-1`，拒绝链接目录。按实际地形文件确定区域基准。`AnvilGridComposer` 用纯 Java 处理 Paper 26.3 的 Anvil 数据，每行 3 列，格原点间隔 8 个 region，即 4,096 格。
2. `AnvilRegion` 按扇区索引和实际数据长度读取区块，允许最后一个区块末扇区未补齐，不能接受截断的有效载荷。`AnvilNbtCodec` 同步平移区块、实体、方块实体等坐标，保持格内相对位置。
3. `GridCellBinding` 记录模板、版本、X/Z 方块偏移。`BaseGameConfig.runtimeView` 把坐标绑定到实际世界与网格单元，禁止把运行偏移写回模板。验证负坐标、跨区域边界、重复地图以及中途停赛后的释放。

## 编辑沙盒与发布

`/cc map` 由 `GameStudioHubGui` 展示 21 项可编辑游戏。`StudioMapCatalog` 提供只读统计与补全，未载入的游戏可从磁盘发现。`/cc map edit <游戏> [地图]` 打开登记列表或直接进入。`PrepareSessionManager` 检查玩家归属、赛程预留和连接，按游戏与忽略大小写的地图名加锁。`PrepareSession` 持有本次编辑状态，`StudioTarget` 决定保存边界。

- **本地模板**由 `TemplateEditorTarget` 优先读取草稿，缺省使用当前版。在 `state/.edit-*` 隔离配置与资产，`edit_<游戏>_<地图>` 只装载本次世界副本。版本 0 且没有地形时创建 5×1×5 起始平台。克隆选取已保存内容并将目标基准重置为 0。导入只接受未加载且未占用的维度。
- **Bingo 与速通猎人** 仅使用目录配置和生成世界。两种执行模式都不创建编辑工作区。

`StudioReplication` 区分手建的 `PREBUILT` 和按源区生成的 `GENERATED`。源区变化、源区内的放置或破坏和调整数量会使生成结果待同步。草稿中的 `prepare.replica-extent` 与 `prepare.replica-source` 保留旧物理范围和待应用的源区，避免多次调整或重新打开后漏清副本。手动同步与发布前自动同步共用 `syncReplicas`。仅对有源区且待同步的生成布局自动执行，失败时停止发布。同步后执行玩法校验。

`PrepareWrites` 以配置对象身份和编辑代次跟踪写入。异步完成时复核原请求、原连接、会话和目标，已取消或被后续编辑取代的请求不得提交快照。预览、采点、试跑及生成回调也只能操作原工作区。

| 本地操作 | 持久化与会话 |
| --- | --- |
| `/cc map save` | 保存独立草稿，保留编辑会话和锁，发布版不变 |
| `/cc map publish [--stay]` | 保存世界、规范化工作副本并验证配置，发布同版资产，更新基准。默认成功退出，留场时后续保存以新版本为基准 |
| `/cc map exit` | 保存草稿，恢复玩家快照并回收沙盒 |
| `/cc map discard` | 结束会话且不落盘，删除独立草稿。未发布图还要处理登记 |
| `/cc map rollback <游戏> <地图>` | 无人编辑时切换当前与上一版本，保留独立草稿 |

`PrepareSessionManager.unload()` 释放租约、结束编辑并主动关闭等待下一 tick 回收的沙盒，再卸载流程、取消写入和清理锁。断线与卸载不能依赖下一 tick 必然执行。用户操作与地图资产清单见[地图编辑](../02-games/03-map-editing.md)。

## 地图重命名契约

`/cc map rename <游戏> <旧名> <新名>` 修改注册名。匹配赛建沿用通用流程，物理维度、WorldGuard 和 FAWE 目录保持原位。

仅当所选地图没有活动运行实例、没有编辑会话，且该游戏没有正在运行的正式赛事时，才允许执行重命名。删除也要检查准备任务、未完成的写入与赛程预留。编辑沙盒独立于正在使用的发布版。

`MapRenameService` 在主线程受理请求，按以下顺序处理。

1. 由该游戏的 `ArenaSlotManager` 同时保留原名和目标名，分离原运行实例，再等待 DAILY 与积分写入队列。两个名称按忽略大小写的规则锁定，期间无法新建、编辑、删除或开赛。其他地图仍可使用。
2. `PendingPointTransactionStore.renameWithRollback` 记录本次迁移的事务 ID 与原始值，落盘改名帧。补偿时只替换仍待写的这些 ID 并压实日志，禁止按目标名反向全量改写，以免移动目标名已有的历史行。通过 `MapTemplateStore.renameTemplate(oldId, newId)` 将 `templates/<游戏>/<旧名>` 原子移动到 `templates/<游戏>/<新名>`，更新清单身份并立即登记逆操作。目标目录已存在时拒绝覆盖。草稿及所有历史版本随目录迁移，历史文件保持原样。载入旧快照时沿用当前登记名。Bingo 不使用本地模板。
3. 本地地图的配置与资产随模板一起移动。草稿更新 `name` 并保留回滚所需的原始内容。发布版依据注册名和版本元数据恢复当前名称。Bingo 与速通猎人不参与模板改名。
4. `FormalEventMapRename` 更新 `config/games.yml` 的 `games.<PascalCase>.formal-maps`，再由游戏管理器重建目标运行实例。以上步骤均记录逆操作，期间不占用数据库连接。
5. 在后台开启 `MapRecordRenameTransaction`，迁移 `player_points.area`、`daily_match_results.map`、`daily_player_records.map`、`daily_map_player_stats.map` 以及跑路战士的 `daily_pkw_records.map`。同时更新 `cc_maps` 并立即提交，事务中不等待主线程。已有地图保留原 `mapId`，旧地图在首次登记、日常结算或改名时取得标识。提交后开放新注册并刷新记录、排行榜和菜单。

提交前失败时按执行顺序的逆序撤销改动，只移除本次注册的实例。恢复原文件遇到同名文件会停止并记录错误，保留现有数据。已提交的改名不会因刷新菜单或缓存失败而回滚。`DailyStatsManager.reloadFromDatabase()` 在后台队列中重读事务提交后的数据，完成后统一发布快照。不能用改名前的内存表重算并覆盖数据库。读失败时保留上一份完整展示，后续成功更新要包含已提交的历史行。

冲突的历史 DAILY 行按相应统计规则合并。计数累加，`DailyMapMetrics` 合并 `metricsJson`，最大值取较大值，计时纪录保留更快值，跑酷复合纪录按对应指标比较。所有目标资产路径必须不存在，该命令不覆盖先前地图的资产。

后续持久化地图注册名的功能必须加入 `MapRecordRenameMigration`。新增地图资产应放在版本内的 `assets/`，使用与注册名无关的文件名。共享目录 `games/buildmart/blueprints/` 保持原位。

## 模板版本与蓝图缓存

`TemplateConfigNormalizer` 以 v2 为基线，校验结构化位置和向量，统一字段顺序、数值精度和目标修订号。以后通过 `ConfigUpgrade` 增加 v → v+1 的独立步骤。所有已发布版本只在内存中处理，持久化使用草稿与新发布版。详见[部署与迁移](../03-operations/01-deployment-and-migration.md)。

匹配赛建的源蓝图保存在 `games/buildmart/blueprints/*.yml`，编译缓存保存在 `state/cache/buildmart-blueprints/*.ccbp`。`BuildMartBlueprint` 优先读取不早于 YAML 的同名 `.ccbp` 缓存，也支持独立二进制文件。`BinaryBlueprintCodec` 以 `CCBP001` 开头，GZIP 负载依次保存方块状态调色板、方块数、相对坐标与调色板索引、名称和星级。相对坐标使用 ZigZag 和 VarInt。修改解析或缓存策略时核对[蓝图验证](../05-validation/04-buildmart-blueprint-validation.md)。
