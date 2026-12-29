# 架构总览与开发指南

开始动手改代码前，建议先阅读 [工程约束、红线限制与开发规范](11-engineering-constraints-and-standards.md) 明确模块归属和硬性边界。本项目使用 JDK 25 和 Maven 构建（包含根 POM 与 13 个子模块，共 14 个 Maven 项目）；协议客户端与自动化测试驱动位于 `harness/protocol-client`，使用 Node 24 独立安装和运行。

## 改动前的基本原则

1. **先确认状态归属与依赖方向**：通用运行时负责定义能力，具体游戏负责实现能力，插件入口负责装配。Core 内部严格遵守 `core-games` → `core-runtime` → `core-spi` 的单向依赖，禁止在运行时代码中通过具体游戏的 `instanceof`、模式匹配或静态导入绕开 SPI。
2. **跨端改动两边同步核对**：凡涉及 Core 与 World Worker 共享的协议、展示、旁观或世界机制，必须同时检查两端的实现、默认资源、配置迁移与单元测试。对外暴露的二进制契约（尤其是 CCAntiCheat 依赖的静态入口和返回类型）保持签名稳定；项目内部一律通过构造参数和 `RuntimePlugin` 注入依赖，禁止内部代码调用 `ChampionshipsCore.getInstance()`。
3. **严守源码布局与语言规范**：每个生产包的模块归属受 `scripts/check-source-layout.py` 中的 `DOMAIN_ROOTS` 约束。生产 Java 代码（含注释与字符串字面量）禁止出现中文字符，所有玩家可见文案和日志模板统一放入 YAML 资源。移动或重命名类时，同步迁移同模块同包下的测试，并执行干净构建防止残留旧 `.class` 文件。

## 模块划分

| 模块 | 职责说明 |
| --- | --- |
| `shared/common` | 跨服协议信封、开局清单、状态机、确定性 ID 与展示模型 |
| `shared/platform-bukkit` | Core 与 Worker 共用的 Bukkit 调度、玩家状态、任务观察、散布和展示适配 |
| `shared/redis` | Redis Streams 封装、消费组起点管理、pending 接管、死信与跨服公共聊天 |
| `world/bingo-rules` | 纯 Java 的 Bingo 判题、计分、排名与结果哈希 |
| `world/minehunt-rules` | 纯 Java 的速通猎人分队、跨维度方向量化与结算规则 |
| `world/world-worker` | Folia 执行端插件，管理双槽自然世界、远程会话与事件回传 |
| `world/world-loadtest` | 仅用于隔离环境的区块与实体压测插件 |
| `core/core-spi` | 宿主接口、游戏契约、身份事件与测试租约接口 |
| `core/core-runtime` | 地图模板、正式赛程、队伍、自由游玩、通用命令与持久化层 |
| `core/core-games` | 23 项具体玩法实现、Map Studio 流程、蓝图命令与游戏占位符 |
| `core/core-plugin` | Bukkit 插件入口、生命周期装配、插件描述与最终打包 |
| `auth/auth-proxy`、`auth/auth-bridge` | BungeeCord 登录准入代理与 Paper 端 AuthMe 账号同步插件 |
| `harness/protocol-client` | Node 24 协议客户端、回归测试套件与正式 Bot 守护进程 |

`core-plugin` 通过 `GameRegistry`、`CommandContributor` 和 `PlaceholderContributor` 将各游戏的运行时、命令与占位符装配在一起。业务代码查询已知类型的游戏管理器时使用类型安全的 `manager(GameModule.ACE_RACE)`，需要按枚举动态查找时使用 `getAreaManager(game)`。

全部 23 项游戏统一把“场地注册、单局会话、事件保护与任务调度”拆成四个职责独立的层次（逐游戏完整映射见 [二十三项游戏场地与会话架构矩阵](06-game-integration.md#二十三项游戏场地与会话架构矩阵)）：

- **场地注册**：`ArenaSlotManager<C, S>` 统一注册、查询和释放常驻 `ArenaSlot<C>`；场地负责持有物理副本身份，`VenueLayout` 描述空间几何，`SubArenaScalingPolicy` 在准入时按轮次解析分区。
- **单局会话**：每次本地准入通过 `SessionFactory` 构造全新的 `MatchSession<C>`，由 `<Game>Session` 维护玩法状态、`BoutFlow` 推进局内分局；远程执行则通过一次性的 `RemoteBingoSlot` 或 `RemoteMineHuntSlot`（均继承 `RemoteWorldSlot`）跟踪，实际运行会话归 World Worker 持有。
- **事件与展示**：会话借助 `EventScope` 把 `<Game>Events` 注册到 `ScopedEventRouter`，由 `MatchProtectionTrait` 统一接管被动保护，`<Game>Sidebar` 按查看者只读输出侧栏字段。
- **任务与生命周期**：局内延迟与周期任务统一交由 `PhaseGraph` 和 `RoundTasks` 驱动，地图与场地恢复交由 `SlotLifecycle` 和 `GameMapLifecycle` 管理，严禁在场地或会话中直接调用 Bukkit 的 `runTask*`。

每个生产包只归属唯一一个 Maven 模块（例如 `api.team` 归属 `core-runtime`）。各游戏根包 `games/<game>/` 下只保留用于注册的 Manager，其余代码按配置、模型、几何、机制、运行和展示拆分子包。JUnit 测试与测试夹具统一放在所属模块的 `src/test/java` 同包下，跨模块装配与集成测试则放在 `core/core-plugin` 的根包或 `integration` 包。

### 世界游戏包结构

下表中的包路径均相对于 `ink.ziip.championshipscore`。排查跨服问题时，建议先按场次和槽位定位对应会话，再沿路由、传输和结算链路逐层核对。

| 领域 | 源码包路径与职责 |
| --- | --- |
| 跨服协议 | `protocol` 保存信封与状态机；通用快照与边界位于 `protocol.model`，编解码与确定性标识位于 `protocol.codec`，传输抽象位于 `protocol.transport`；两种玩法载荷分属 `protocol.bingo`（规则在 `protocol.bingo.rules`）与 `protocol.minehunt` |
| Core 跨服执行 | `games.world.execution` 负责匹配、席位与动态观众同步；Bingo 的轮间交接与计分逻辑位于 `games.world.bingo` |
| 自由游玩 | `core.daily` 保留管理器、会话与准入契约；排队分队在 `core.daily.queue`，同行小队在 `core.daily.party`，大厅展示与菜单在 `core.daily.lobby`、`core.daily.gui`，统计与网页同步在 `core.daily.stats`、`core.daily.web`，适配器与持久化条目在 `core.daily.adapter`、`core.daily.entry` |
| 世界管理 | `platform.bukkit.world` 持有世界组、双槽与预生成队列；挂载与退役、传送门路由以及结构盐与散布分属 `lifecycle`、`portal` 和 `generation` 子包 |
| 速通猎人 | 纯 Java 分队、方向量化与结算位于 `minehunt.rules` 下的 `faction`、`tracking`、`replay`；Bukkit 位置快照与指南针追踪位于 `platform.bukkit.minehunt.tracking`，玩法事件与虚拟箱子位于 `platform.bukkit.minehunt.mechanics` |
| Bingo | `platform.bukkit.bingo` 下按 `objective`、`kit`、`world`、`presentation` 和 `map` 分别负责目标观察、物资、世界行为、展示与地图渲染 |
| World Worker | 插件根入口为 `WorldWorkerPlugin`，会话管理位于 `worker.session`，两款玩法执行器分属 `worker.runtime.bingo` 与 `worker.runtime.minehunt`，详见 [Worker 说明](../../world/world-worker/README.md) |

扩展世界玩法时请将新增代码归入对应的领域子包，跨包调用只暴露必要的最小接口，避免触发 `DOMAIN_ROOTS` 布局检查报错。

### 外部二进制契约

外部插件 CCAntiCheat 直接在 JVM 层调用以下六个类型（包路径均相对 `ink.ziip.championshipscore`）：

| 类型 | 所在包 |
| --- | --- |
| `ChampionshipsCore` | 根包 |
| `GameManager` | `core.game.manager` |
| `GameTypeEnum` | `spi.game` |
| `PlayerManager` | `core.player` |
| `TeamManager`、`ChampionshipTeam` | `api.team` |

必须始终保留静态入口 `ChampionshipsCore.getInstance()`，以及实例方法 `getGameManager()`、`getPlayerManager()`、`getTeamManager()`、`getPrepareSessionManager()` 和队伍查询返回的 `ChampionshipTeam` 签名。移动这些类或修改其静态性、参数列表和返回类型前，必须同步核对外部调用方的字节码方法描述符。

## 服务启动装配流程

Core 的启动与准入放行遵循严格的异步就绪流程，避免在主线程阻塞等待磁盘或网络：

1. **目录校验与依赖图装配**：`ChampionshipsCore` 启用时先执行 `PluginLayoutMigrator`，再构造 `CoreServices`。`LifecycleGraph` 根据显式声明构建有向无环图（DAG），提前校验无循环依赖且无缺失依赖，随后按拓扑正序启动并在停服或启动中途失败时按严格逆序回收资源。
2. **数据库异步初始化**：配置生效后构造各业务管理器。`DatabaseManager.loadAsync()` 在后台线程建池并完成表结构迁移，成功后切回主线程激活业务服务；`GameManager.load()` 负责注册地图定义、题库和蓝图。此阶段 `isLoaded()` 仅反映装配进度，玩家登录仍由 `BootstrapAdmissionGate` 拦截。
3. **并行等待就绪**：`CoreServices.awaitStartupReadiness()` 异步等待 `GameManager.whenInitialMapsLoaded()`；若开启了 Redis，会并行等待 Redis 连通与 `RemoteWorldManager` 首次激活。其中只有传输分支受 10 秒超时限制（超时或失败时降级记录并保留后台重试），初始地图加载仍须真实完成。
4. **放行准入**：所有前置条件就绪后切回主线程，复核插件启用状态与当前启动代次（防止旧代次回调误开放新一代服务），随后放开登录准入并输出 `[Bootstrap] 启动 | 加载完成`。远程开局还会另行检查 Worker 与控制面状态。

## 数据目录与配置管理

代码统一通过 `RuntimePlugin.paths()` 获取 `PluginPaths`，只读写插件数据根目录下的六个顶层入口（JAR 内资源名与运行时磁盘路径各自独立）：

| 顶层入口 | 归属内容 |
| --- | --- |
| `config.yml` | 服务器启动参数、运行模式、数据库与跨服连接配置 |
| `config/` | 23 项游戏参数、消息、GUI、赛程、侧栏与规则介绍 |
| `games/` | Bingo 题库、共享蓝图、结构与教学参数 |
| `templates/` | 本地地图模板的草稿目录与不可变发布修订 |
| `state/` | 默认 SQLite 数据库、积分 WAL、编辑工作区与赛事导出文件 |
| `logs/` | 运行日志与归档记录 |

`PluginLayoutMigrator` 支持幂等重复执行：遇到目标已存在时保留冲突文件与管理员自定义值，不会擅自覆盖。

配置与展示资源的管理遵循以下约定（文件清单与默认值见 [配置参考](../03-operations/01-configuration-reference.md)）：

- **版本基线与增量升级**：全部受管 YAML（含主配置、游戏/规则/侧栏/消息/界面配置、配套插件、地图模板与材料清单）均以 `dont-edit-this.version: 2` 为基线。`BaseConfigurationFile` 与配套插件统一通过 `ConfigUpgrade.upgrade` 在内存中按 `v -> v+1` 顺序执行结构迁移，显式删除退役键、完整保留管理员覆盖和密钥，全部成功后才原子替换磁盘文件。
- **字段声明与原子发布**：通过 `@ConfigSections` 与 `ConfigurationFields` 声明、发现和校验配置分组，整份文档转换无误后通过 `CoreConfigSnapshot` 一次性发布，任一校验失败则继续沿用旧快照。游戏配置键统一取 `GameTypeEnum.configurationName()` 返回的 PascalCase 枚举名。
- **持久层与交互层隔离**：SQL、连接池、迁移与 DAO 全部收敛在 `database` 包；命令和 GUI 负责权限校验、参数解析并委托给领域服务。调整命令时须同步核对 `ChampionshipPermissions`、`plugin.yml`、别名、帮助提示、控制台入口及 Tab 补全。
- **展示与玩法边界**：`config.yml` 只放服务器选项；玩法参数与计分进 `config/games.yml`，规则说明进 `config/rules.yml`，局内 HUD 和日志归 `config/message.yml` 的 `games.<PascalCase>` 与 `logs.games.<PascalCase>`，游戏公开资料归 `catalog.games.<PascalCase>` 并由 `GameDisplayCatalog` 供投票、日常、观战和工作室共同读取。配色统一走 `ThemePalette` 的 MiniMessage 语义标签，占位符 `%...%` 仅单次替换，菜单通过 `config/gui.yml` 的 `use:` 复用 `buttons.*` 且槽位写作 `[0, 1, 2]`，跨服展示按场次冻结，详见 [展示资源与渲染契约](09-presentation-resources.md)。

## 坐标配置

20 个本地模板游戏统一使用模板局部坐标：单点、点位列表和嵌套位置均写成有序 YAML 映射 `{x, y, z, yaw, pitch}`，方块与选区向量通过 `VectorConfig` 写成 `{x, y, z}`。位置坐标最多保留 4 位小数、朝向角度最多保留 2 位小数，四舍五入后消除负零。模板 `map.yml`、编辑草稿、激流教学点以及 BuildMart 的材料清单中严禁写入世界名、网格偏移、字符串拼接坐标或 Bukkit 自动序列化类型标签：

```yaml
spawn: {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
spawn-points:
  - {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
```

代码层面的坐标读写规范如下：

- 地图单点字段统一声明为 `@ConfigOption ConfiguredLocation`，setter 调用 `captureLocation`，getter 调用 `resolveLocation`。编辑器构建点位列表使用 `config.capturePoint(location)`，落盘使用 `LocationConfig.writeList` 和 `config.writeCoordinate(section, path, location)`。
- 读取配置时统一走 `ConfiguredLocation.read` 和 `ConfigurationValueReader`，严格拒绝非有限数、整数字段的小数、数值溢出或非法列表项，绝不悄悄过滤或截断；删除可选点时必须清掉旧引用，不能残留旧传送目标。
- `TemplateConfigNormalizer` 仅在内存中规范化已发布修订，新增修改必须经草稿和发布新修订落盘。在挂载运行时，通过 `runtimeView` 一次性绑定物理世界并平移 X/Z 偏移（已投影的坐标列表不可二次叠加偏移）：

```java
var view = config.runtimeView(mounted.getName(), dx, dz);
var point = view.runtimePoint(raw);
```

- [Map Studio](../02-games/03-map-editing.md) 不存在“绑定世界”步骤，`TemplateEditorTarget` 通过 `bindActiveRuntimeWorld` 在内存中以零偏移绑定临时编辑世界，世界名不会写回 YAML。未挂载时可安全计算局部几何，执行传送、读取方块或检测高度前须确认目标世界已加载。
- 全局配置中只有 `config.yml` 的 `lobby.location` 包含 `world` 字段（格式为 `{world, x, y, z, yaw, pitch}`，使用 `LocationConfig.write` 以保留尚未加载的世界名）。玩家跨局返回点则由 `LobbyReturnLocations` 独立编解码在玩家 PDC 中。

## 按任务查找开发文档

| 改动类型 | 优先阅读 | 重点核对项 |
| --- | --- | --- |
| 新增游戏、分区算法、规则介绍 | [游戏接入与地图开发](06-game-integration.md) | 23 项注册表、拓扑与轮次、动态分区、DAILY 与 Map Studio 接入 |
| 倒计时、比赛状态、停赛与重连 | [比赛生命周期](07-match-lifecycle.md) | 受理准入、轮间交接、迟到回调校验、结算释放与重连恢复 |
| 高频移动、后台任务与配置热重载 | [移动与性能](07-match-lifecycle.md#移动路由与高频任务)、[热重载与卸载](07-match-lifecycle.md#热重载与卸载) | 线程归属、事件优先级、增量重载与需要重启的边界 |
| 队伍管理、离线建档、改名与 UUID | [玩家 UUID 契约](04-player-uuid-contract.md)、[队伍与身份](08-data-and-delivery.md#队伍与身份) | 持久 UUID 与当前连接分离、同名冲突拦截、替补转队 |
| 模板发布、世界虚拟化、改名与蓝图 | [地图模板与世界虚拟化](05-world-templates-and-virtualization.md) | 不可变修订、世界租约、多轮空间网格、重命名事务回滚 |
| 正式积分 WAL、日常战绩与四方言库 | [数据一致性与交付](08-data-and-delivery.md) | 幂等重放、事务边界、排行榜快照、数据库迁移与回退 |
| 旁观资格、实体显隐、定位栏与 Tab | [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md) | 真实模式投影、实体线程、双向显隐、Blink-Cut 与完整 Tab |
| 主题色板、消息键、菜单、侧栏与跨服展示 | [展示资源与渲染契约](09-presentation-resources.md) | 语义键、槽位与点击归属、原生侧栏字段、跨服冻结快照 |
| Bingo 题库、判题、计分与 Worker 交还 | [Bingo 开发准则](10-bingo-development.md)、[Bingo 回归与排障](../05-validation/07-bingo-regression.md) | 开局清单、观察基线、重投幂等、语言升级与三维度换代 |
| 测试组织、代码评审与隔离回归 | [测试体系](02-testing.md)、[合并前的评审清单](08-data-and-delivery.md#合并前的评审清单)、[生命周期回归](../05-validation/06-lifecycle-regression.md) | 复现路径、验证层次、制品打包与发布验收 |

## 代码格式、静态检查与文档维护

Java 代码采用 `scripts/format-java.sh` 固定版本的 Google Java Format（AOSP 四空格缩进）；Python 3.11+ 维护脚本统一放在 `scripts/` 目录并按 `pyproject.toml` 使用 Ruff 格式化与检查（首次安装 PyYAML 和 Ruff 见 [维护脚本说明](../../scripts/README.md#开发检查)）。提交前在仓库根目录运行：

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts
ruff check scripts
git diff --check
```

代码测试按 [测试体系](02-testing.md) 选择对应模块与验证层次，生产发布按 [发布、验收和回退](08-data-and-delivery.md#发布验收和回退) 执行；仅修改文档时不执行打包、部署或重启。维护文档时保持同一条规则只在一处完整定义、其余位置使用相对链接引用；增删文档或调整标题时同步检查 [文档索引](../README.md) 和引用锚点。临时脚本、日志和单次审查记录统一放入 `/tmp`。
