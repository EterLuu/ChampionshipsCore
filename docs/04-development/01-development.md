# 架构总览与开发指南

开发前查[工程约束、红线限制与开发规范](11-engineering-constraints-and-standards.md)。JDK 25 构建根项目与 13 个子模块，共 14 项 Maven reactor。Node 24 的协议客户端在 `harness/protocol-client` 单独安装和测试。

## 如何确定改动范围

1. 先确认谁拥有状态。通用运行时定义能力，游戏实现能力，插件负责装配。`core-games → core-runtime → core-spi` 只向下依赖。禁止以具体游戏的 `instanceof`、模式匹配或静态导入绕过 SPI。
2. 跨端功能分别核对 Core 与 Worker 的实现、默认值、配置迁移和测试。保持 ABI，尤其是外部插件依赖的静态入口和返回类型。内部服务只能注入依赖。
3. 按 `scripts/check-source-layout.py` 的 `DOMAIN_ROOTS` 确认包归属。生产 Java 零汉字，包含注释。移动类时迁移同模块同包测试，并用 clean 构建核实最终路径。

## 模块与依赖方向

| 功能 | 所在位置 |
| --- | --- |
| 比赛协议、manifest、命令和事件 | `shared/common` |
| 不依赖 Bukkit 的 Bingo 判题和计分 | `world/bingo-rules` |
| Core/Worker 共用的 Bukkit 行为、玩家呈现和调度 | `shared/platform-bukkit` |
| Redis 连接、发布与消费 | `shared/redis` |
| 速通猎人分队、方向量化和结算 | `world/minehunt-rules` |
| 远程 Bingo 与速通猎人会话、世界和命令 | `world/world-worker` |
| 宿主接口、游戏契约、身份事件与测试租约 | `core/core-spi` |
| 地图接口、赛程、队伍、DAILY、通用命令和持久化 | `core/core-runtime` |
| 具体游戏、地图编辑流程、蓝图命令和游戏占位符 | `core/core-games` |
| Bukkit 入口、生命周期装配、插件描述和最终打包 | `core/core-plugin` |
| 登录准入和 UUID 资料同步 | `auth/auth-proxy`、`auth/auth-bridge` |
| 可丢弃环境的压力插件 | `world/world-loadtest` |
| 协议客户端、resident 和测试驱动 | `harness/protocol-client`，独立运行 Node 测试 |

`core-plugin` 通过 `GameRegistry`、`CommandContributor` 和 `PlaceholderContributor` 组装实现。游戏内用 `manager(GameModule.ACE_RACE)` 查询已知类型，动态查询用 `getAreaManager(game)`。

CC 2.0 将 22 个游戏的注册、运行和展示分开。按[场地与会话矩阵](06-game-integration.md#二十二项游戏场地与会话架构矩阵)定位具体实现。

- `ArenaSlotManager<C, S>` 统一注册、查询和释放常驻 `ArenaSlot<C>`。场地持有副本身份，`VenueLayout` 描述空间，`SubArenaScalingPolicy` 按轮次解析选区。
- 每次本地准入通过 `SessionFactory` 创建 `MatchSession<C>`。`<Game>Session` 保存玩法进度，`BoutFlow` 驱动局内分局。`RemoteBingoSlot` 和 `RemoteMineHuntSlot` 都继承 `RemoteWorldSlot`，各自只代表一次远端执行，实际会话归 Worker。
- 会话通过 `EventScope` 将 `<Game>Events` 注册到 `ScopedEventRouter`，`MatchProtectionTrait` 接入被动保护。`<Game>Sidebar` 按查看者读取会话。释放顺序见[比赛生命周期](07-match-lifecycle.md#展示结束与会话释放)。

局内任务由 `PhaseGraph`、`RoundTasks` 管理，场地与地图恢复归 `SlotLifecycle`、`GameMapLifecycle`。游戏会话和场地禁止直接调用 Bukkit 的 `runTask*`。格式与静态边界见[开发检查](../../scripts/README.md#开发检查)。

生产包只有一个所属模块，`api.team` 归 `core-runtime`。`games/<game>/` 根包保留注册 Manager，按需拆分配置、运行、模型、几何、机制和展示。JUnit 与夹具放所属模块的 `src/test/java`，测试跟随生产包，跨模块装配测试归 `core/core-plugin` 的根包或 `integration` 包。移动包同步调整导入、反射、资源、脚本和测试，执行干净构建，防止遗留 class 或漏跑用例。

### 世界游戏包结构

下表包名相对 `ink.ziip.championshipscore`。排查跨服问题时，先按场次和槽定位会话，再沿路由、传输和结算链路检查。测试与目标类放在同一模块的对应测试包。

| 范围 | 源码入口与职责 |
| --- | --- |
| 协议 | `protocol` 保存信封与状态机。通用快照和边界在 `protocol.model`，序列化与确定性标识在 `protocol.codec`，消息传输在 `protocol.transport`。两种载荷分属 `protocol.bingo` 与 `protocol.minehunt`，Bingo 规则在 `protocol.bingo.rules`。 |
| Core 跨服执行 | `games.world.execution` 管理匹配、席位与观众。Bingo 轮间交接与计分在 `games.world.bingo`。 |
| 日常匹配 | `core.daily` 保留管理器、会话和准入契约。排队与分队在 `core.daily.queue`，小队在 `core.daily.party`，大厅和菜单分别在 `core.daily.lobby` 与 `core.daily.gui`。统计和网站同步分别归 `core.daily.stats` 与 `core.daily.web`。适配器与持久化条目沿用 `core.daily.adapter`、`core.daily.entry`。 |
| 世界管理 | `platform.bukkit.world` 持有世界组、槽与预生成队列。挂载和退役、门户路由、结构盐与散布分别归 `lifecycle`、`portal`、`generation` 子包。 |
| 速通猎人 | `minehunt.rules` 的 `faction`、`tracking`、`replay` 负责纯 Java 分队、方向量化与结算。Bukkit 的位置快照与指南针在 `platform.bukkit.minehunt.tracking`，事件和虚拟箱子在 `platform.bukkit.minehunt.mechanics`。 |
| Bingo | `platform.bukkit.bingo` 下按 `objective`、`kit`、`world`、`presentation` 和 `map` 区分目标观察、物资、世界行为、展示和地图渲染。 |
| 执行端 | 入口为 `WorldWorkerPlugin`，会话归 `worker.session`，两款游戏分别在 `worker.runtime.bingo` 和 `worker.runtime.minehunt`。详见 [Worker 指南](../../world/world-worker/README.md)。 |

`scripts/check-source-layout.py` 用 `DOMAIN_ROOTS` 校验根包职责。扩展玩法时把实现放入对应领域子包，跨包调用只公开所需操作。

### 外部二进制契约

CCAntiCheat 的 JVM ABI 涉及以下六个类型。包名均相对 `ink.ziip.championshipscore`。

| 类型 | 所在包 |
| --- | --- |
| `ChampionshipsCore` | 根包 |
| `GameManager` | `core.game.manager` |
| `GameTypeEnum` | `spi.game` |
| `PlayerManager` | `core.player` |
| `TeamManager`、`ChampionshipTeam` | `api.team` |

保留静态 `ChampionshipsCore.getInstance()`。入口的 `getGameManager()`、`getPlayerManager()`、`getTeamManager()` 返回类型以及队伍查询返回的 `ChampionshipTeam` 都属于二进制契约。移动类或改变静态性、参数、返回类型前核对外部调用方的方法描述符。

## 服务装配与准入

1. 每次启用由 `ChampionshipsCore` 先执行 `PluginLayoutMigrator`，再创建 `CoreServices`。服务通过构造参数与 `RuntimePlugin` 取得依赖，内部禁止通过 `getInstance()` 查找插件。`LifecycleGraph` 按显式依赖构建有向无环图（DAG），检查缺失依赖与环，按依赖顺序启动、逆序回收，覆盖启动中途失败。
2. 配置生效后构造管理器。`DatabaseManager.loadAsync()` 异步建池和迁移，成功后回主线程激活业务服务。`GameManager.load()` 注册地图定义、题库和蓝图。`isLoaded()` 仅表示装配进度，登录准入仍由 `BootstrapAdmissionGate` 控制。
3. `CoreServices.awaitStartupReadiness()` 异步等待 `GameManager.whenInitialMapsLoaded()`。启用 Redis 时并行等待 Redis 就绪和 `RemoteWorldManager` 首次激活。只有传输分支受 10 秒上限约束，超时或失败记录降级并保留后台重试。初始地图仍须完成，禁止在主线程阻塞等待。
4. 返回主线程复核插件与启动代次，开放准入并记录 `[Bootstrap] 启动 | 加载完成`。过期回调不得开放新一代服务。远程开局另查 Worker 和控制面就绪。

## 数据目录

通过 `RuntimePlugin.paths()` 取得 `PluginPaths`。插件数据根目录只使用下列六个入口，JAR 内资源名与运行路径分别指定。

| 入口 | 归属 |
| --- | --- |
| `config.yml` | v2 的启动参数、模式、数据库与跨服配置 |
| `config/` | 22 项游戏配置、消息、GUI、赛程、侧栏和规则介绍 |
| `games/` | Bingo、共享蓝图、结构及教学参数 |
| `templates/` | 本地地图的草稿与不可变发布版 |
| `state/` | 默认 SQLite 库、积分日志、编辑工作区与导出 |
| `logs/` | 运行日志与归档 |

`PluginLayoutMigrator` 可重复执行。目标已存在时保留冲突文件和自定义值，清理重复配置前须确认已发布且内容相同。世界提取、发布、改名和租约见[地图模板与世界虚拟化](05-world-templates-and-virtualization.md)。

## 配置字段归属

[配置参考](../03-operations/01-configuration-reference.md)列出各文件的版本和升级入口。`config/games.yml` v2 由 `GamesConfig` 解析游戏开关、地图池、日常、榜单、规则和分值。`config/rules.yml` v2 统一介绍与公告，`config/scoreboards.yml` v2 统一大厅和游戏原生侧栏。

版本化配置统一以 `dont-edit-this.version: 2` 为基线，含统一消息、配套插件、模板和材料清单。维护[模板版本与兼容性](05-world-templates-and-virtualization.md#模板版本与兼容性)时，分别测试内容修订和世界指纹，覆盖旧世界禁用硬链接、`/cc map upgrade-world` 试运行、独立副本发布和回滚。

`PluginLayoutMigrator.migrate` 在服务装配前核验可写文件。`BaseConfigurationFile` 在初始化和恢复时先调用 `beforeValidateVersion`，再核验当前版本。配套插件的 `migrateIfNeeded` 同样使用 `ConfigUpgrade.upgrade`。新增版本时固定原基线，按顺序追加 v → v+1 的内存操作并同步资源和加载器。每步只修改声明的键，显式删除退役项，保留自定义内容。全部成功后才原子替换。测试当前版本重复加载、跨步升级、失败保留原文和越界拒绝。

用 `@ConfigSections` 声明字段分组，`ConfigurationFields` 统一发现、校验和保存。整份配置完成转换后发布 `CoreConfigSnapshot`，失败保留有效快照。版本统一写 `dont-edit-this.version`。游戏键由 `GameTypeEnum.configurationName()` 提供，命令和模板目录分别解析。生产 Java 包括注释不写汉字，消息、菜单与日志文案归[展示资源](09-presentation-resources.md)。

SQL、连接、迁移和 DAO 归 `database`。命令与 GUI 校验权限、解析输入并调用领域服务。改命令同步检查 `ChampionshipPermissions`、`plugin.yml`、别名、帮助、控制台入口及补全。

### 展示和玩法的接入边界

`config.yml` 只保存服务器选项。新增玩法应先在 `config/games.yml` 定义参数与计分，再在 `config/rules.yml` 写说明。局内 HUD 和日志分别归 `games.<PascalCase>` 和 `logs.games.<PascalCase>`，游戏资料统一归 `config/message.yml` 的 `catalog.games.<PascalCase>`。`GameDisplayCatalog` 供工作室、投票、日常、战绩和观战共同读取。

`ThemePalette` 通过 MiniMessage 提供语义色、品牌与前缀。消息键按用途命名，禁止数字尾缀和类名、方法名转储。普通参数按 `%...%` 单次替换，外部值插入普通组件。`config/gui.yml` 以 `use:` 复用 `buttons.*`，只覆盖差异字段，槽位数组写作 `[0, 1, 2]`。侧栏只贡献原生 `{...}` 字段。跨服展示按场次冻结，热重载不能更新已交付的快照。

## 坐标配置

20 个本地游戏共用模板局部坐标。单点、列表元素和嵌套位置都使用有序 YAML 映射 `{x, y, z, yaw, pitch}`。模板的 `map.yml`、内置草稿和 BuildMart 材料清单禁止写入世界字段、世界名前缀或网格偏移。方块选区通过 `VectorConfig` 转换为纯 `{x, y, z}`，不写 Bukkit 类型标记。禁止自动序列化 Bukkit Location。

```yaml
spawn: {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
spawn-points:
  - {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
```

位置最多保留四位小数，角度最多两位，四舍五入后消除负零。`TemplateConfigNormalizer` 只在内存规范化发布版，新增内容通过草稿和新修订落盘。`current-revision` 选定 `rev_<N>`，世界格式和区块范围另由 `TemplateWorldFormat` 校验。

地图单点字段声明为 `@ConfigOption ConfiguredLocation`。setter 用 `captureLocation`，getter 用 `resolveLocation`。编辑器用 `config.capturePoint(location)` 构建 `List<ConfiguredLocation>`，用 `LocationConfig.writeList` 和 `config.writeCoordinate(section, path, location)` 写入。配置加载时用 `ConfiguredLocation.read` 校验有限数，`acceptWorld` 允许局部点，并在两侧都有世界标识时核对一致性。未挂载时可计算几何，传送、读取方块或检查高度前须确认世界已加载。

```java
var view = config.runtimeView(mounted.getName(), dx, dz);
var point = view.runtimePoint(raw);
```

`runtimeView` 只在运行视图中绑定世界并平移 X/Z。[Map Studio](../02-games/03-map-editing.md) 不提供世界绑定步骤。模板目标通过 `bindActiveRuntimeWorld` 在内存中解析临时世界，偏移为零，世界标识不写入 YAML。两款世界游戏不进入工作室。已投影的坐标列表不能再次应用偏移。详见[世界虚拟化契约](05-world-templates-and-virtualization.md#模板局部坐标)。

只有 `config.yml` 的 `lobby.location` 的坐标使用 `{world, x, y, z, yaw, pitch}`。这些位置使用 `LocationConfig.write` 保留未加载的世界标识。`LobbyReturnLocations` 独立编解码玩家 PDC 返回点，保留完整世界前缀。

新增配置字段通过 `ConfigOption` 和 `ConfigurationValueReader` 加载，不在每个游戏中复制字符串解析器。全局与地图配置使用同一字段加载器，完成整份文档的转换后再发布字段。缺少覆盖值时读取内置默认或字段初值，删除可选点不会继续保留旧传送目标。非法列表项、非有限数字、整数位置的小数和溢出必须报错，不悄悄过滤或截断。

## 按任务选择入口

| 任务 | 先读 | 重点检查 |
| --- | --- | --- |
| 新游戏、地图、分区、规则介绍 | [游戏接入与地图开发](06-game-integration.md) | 22 个注册项、玩法类型、正式轮次、DAILY、编辑与发布 |
| 高频事件、后台计算、监听器、配置重载 | [移动与性能](07-match-lifecycle.md#移动路由与高频任务)、[热重载](07-match-lifecycle.md#热重载与卸载) | 线程、事件优先级、资源归属、增量加载与重启边界 |
| 倒计时、比赛状态、停赛、重连 | [比赛生命周期](07-match-lifecycle.md) | 受理、准入、轮间交接、迟到回调、结果与恢复 |
| 队伍、登录、离线建档、改名 | [玩家 UUID 契约](04-player-uuid-contract.md)与[队伍与身份](08-data-and-delivery.md#队伍与身份) | 当前连接、持久 UUID、替补、并发和冲突 |
| 地图保存、删除、重命名 | [地图编辑](../02-games/03-map-editing.md)与[地图改名契约](05-world-templates-and-virtualization.md#地图重命名契约) | 原配置对象、文件与世界、事务和回滚范围 |
| 正式积分、日常战绩、数据库升级 | [数据一致性与交付](08-data-and-delivery.md) | 重放、事务边界、榜单快照、迁移与回退 |
| 行为资格、观赛、隐身、Tab 或网络包 | [旁观契约](03-spectator-visibility-contract.md) | 角色、实体线程、双向显隐、客户端呈现 |
| 消息、GUI、世界文字和跨服显示 | [界面与资源](09-presentation-resources.md) | 缺省值、槽位、点击归属、模板与共享字段 |
| Bingo 题库、判题、计分与跨服交接 | [Bingo 开发准则](10-bingo-development.md)、[回归与排障](../05-validation/07-bingo-regression.md) | 开局快照、观察基线、规则胜者、事件重投、语言升级和世界换新 |
| 测试、代码评审和发布 | [测试组织](02-testing.md)、[评审清单](08-data-and-delivery.md#合并前的评审清单)、[隔离回归](../05-validation/06-lifecycle-regression.md) | 失败复现、验证范围、制品与运行状态 |

## 格式、验证与文档维护

从仓库根目录执行。Java 采用脚本固定版本的 Google Java Format，AOSP 四空格。Python 3.11+ 脚本放 `scripts/`，按 `pyproject.toml` 使用 Ruff。首次运行按[开发检查](../../scripts/README.md#开发检查)安装 PyYAML 与 Ruff。

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts
ruff check scripts
git diff --check
```

按[测试层次](02-testing.md)选择受影响模块和 reactor 依赖。共享行为同时检查 Core 与 Worker 的实现、默认资源、运行配置和测试。交付按[发布与回退](08-data-and-delivery.md#发布验收和回退)执行。纯文档变更无需打包、部署或重启。

操作指南说明用法，开发契约说明职责和失败边界，验证指南列输入、预期与证据范围。同一规则只在一处完整定义，其余用相对链接。增删文档同步[索引](../README.md)、模块 README 和章节锚点。版本、默认值、命令和迁移条件核对实现与资源。临时工具、日志和单次审查证据放 `/tmp`。
