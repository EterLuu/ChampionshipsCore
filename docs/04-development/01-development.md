# 架构总览与开发指南

动手改代码前建议先读 [开发规范与约束](11-engineering-constraints-and-standards.md)。项目使用 JDK 25 和 Maven 构建（根 POM 加 13 个子模块，共 14 个 Maven 项目）；协议客户端位于 `harness/protocol-client`，使用 Node 24 独立安装和测试。

## 改动前的基本原则

1. **认清模块边界与依赖方向**：通用运行时定义能力，具体游戏实现能力，插件入口负责装配。Core 内部严格遵守 `core-games` → `core-runtime` → `core-spi` 单向依赖，不要在运行时里用具体游戏的 `instanceof`、模式匹配或静态导入绕开 SPI。
2. **跨端改动两边一起看**：涉及 Core 与 Worker 共享的协议、展示、旁观或世界机制，同时检查两端代码、默认资源、配置迁移和测试。对外公开的二进制接口（尤其是供 CCAntiCheat 使用的入口）保持方法签名和返回类型不变；项目内部统一通过构造注入获取服务，禁止内部调用 `ChampionshipsCore.getInstance()`。
3. **遵守源码布局和语言规则**：包归属受 `scripts/check-source-layout.py` 中的 `DOMAIN_ROOTS` 约束；生产 Java 代码（包括注释和字符串）禁止出现中文字符，所有玩家文案统一进 YAML 资源；移动类时同步移动同模块测试并做 clean build。

## 模块划分

| 模块 | 职责 |
| --- | --- |
| `shared/common` | 协议信封、开局清单、状态机、确定性 ID 和展示模型 |
| `shared/platform-bukkit` | Core 与 Worker 共用的 Bukkit 调度、玩家状态、任务观察、散布和展示适配 |
| `shared/redis` | Redis Streams 封装、消费组、pending 接管、死信和跨服公共聊天 |
| `world/bingo-rules` / `world/minehunt-rules` | 纯 Java 的 Bingo 与速通猎人规则、判题、分队、计分和结果哈希 |
| `world/world-worker` | Folia 执行端插件，管理双槽世界、远程会话与事件回传 |
| `world/world-loadtest` | 隔离环境专用的区块与实体压测插件 |
| `core/core-spi` | 宿主接口、游戏契约、身份事件和测试租约接口 |
| `core/core-runtime` | 地图模板、正式赛程、队伍、自由游玩、通用命令和数据库层 |
| `core/core-games` | 23 项具体玩法、Map Studio 流程、蓝图命令和游戏占位符 |
| `core/core-plugin` | Bukkit 插件入口、依赖装配、插件描述和最终打包 |
| `auth/auth-proxy` / `auth/auth-bridge` | BungeeCord 登录准入和 Paper 端 AuthMe 账号同步 |
| `harness/protocol-client` | Node 24 协议客户端、回归套件与正式 Bot 守护进程 |

`core-plugin` 通过 `GameRegistry`、`CommandContributor` 和 `PlaceholderContributor` 装配各游戏；代码内按已知类型取管理器用 `manager(GameModule.ACE_RACE)`，动态查找用 `getAreaManager(game)`。

23 个游戏的运行结构分为四层（完整对应表见 [二十三项游戏场地与会话架构矩阵](06-game-integration.md#二十三项游戏场地与会话架构矩阵)）：

- **场地注册**：`ArenaSlotManager<C, S>` 统一管理常驻 `ArenaSlot<C>`，空间由 `VenueLayout` 描述，分区由 `SubArenaScalingPolicy` 按轮次解析。
- **单局会话**：每次本地准入由 `SessionFactory` 新建 `MatchSession<C>`，由 `BoutFlow` 推进局内分局；远程执行由一次性 `RemoteBingoSlot` / `RemoteMineHuntSlot`（继承 `RemoteWorldSlot`）跟踪。
- **事件与保护**：会话通过 `EventScope` 把 `<Game>Events` 注册到 `ScopedEventRouter`，`MatchProtectionTrait` 提供被动保护，`<Game>Sidebar` 只读本局状态。
- **任务调度**：局内任务交给 `PhaseGraph` 和 `RoundTasks`，地图和场地恢复交给 `SlotLifecycle` 和 `GameMapLifecycle`，禁止在会话或场地中直接调 Bukkit 的 `runTask*`。

每个生产包只归属一个 Maven 模块（`api.team` 归 `core-runtime`）。游戏根包 `games/<game>/` 只放注册用 Manager，其余按配置、模型、几何、机制、运行、展示拆子包。JUnit 和测试夹具放在所属模块 `src/test/java` 同包下，跨模块集成测试放在 `core/core-plugin` 的根包或 `integration` 包。

### 世界游戏包结构

以下包路径均相对于 `ink.ziip.championshipscore`：

| 领域 | 包路径与职责 |
| --- | --- |
| 协议 | `protocol`（信封与状态机）、`protocol.model`（快照与边界）、`protocol.codec`（编解码与确定性 ID）、`protocol.transport`（传输接口）、`protocol.bingo` / `protocol.bingo.rules` / `protocol.minehunt`（玩法载荷与规则） |
| Core 跨服执行 | `games.world.execution`（匹配、席位、观众）、`games.world.bingo`（Bingo 轮间交接与计分） |
| 自由游玩 | `core.daily`（管理器与契约）、`queue`（排队分队）、`party`（同行小队）、`lobby` / `gui`（大厅与菜单）、`stats` / `web`（战绩与榜单同步）、`adapter` / `entry`（适配器与条目） |
| 世界管理 | `platform.bukkit.world`（世界组、槽、预生成队列）及 `lifecycle`、`portal`、`generation` 子包 |
| 速通猎人 | `minehunt.rules.{faction,tracking,replay}`（纯 Java 规则）、`platform.bukkit.minehunt.{tracking,mechanics}`（Bukkit 追踪与机制） |
| Bingo | `platform.bukkit.bingo.{objective,kit,world,presentation,map}`（判题、物资、世界、展示和地图渲染） |
| World Worker | `WorldWorkerPlugin`（唯一根类）、`worker.session`、`worker.runtime.bingo`、`worker.runtime.minehunt`，见 [Worker 说明](../../world/world-worker/README.md) |

### 外部二进制契约

外部插件 CCAntiCheat 直接依赖以下六个类型的包名与方法签名（包名相对 `ink.ziip.championshipscore`）：

| 类型 | 包路径 |
| --- | --- |
| `ChampionshipsCore` | 根包（保留静态 `getInstance()`、`getGameManager()`、`getPlayerManager()`、`getTeamManager()`、`getPrepareSessionManager()`） |
| `GameManager` | `core.game.manager` |
| `GameTypeEnum` | `spi.game` |
| `PlayerManager` | `core.player` |
| `TeamManager`、`ChampionshipTeam` | `api.team` |

## 服务启动装配流程

1. `ChampionshipsCore` 启用时先执行 `PluginLayoutMigrator`，再构造 `CoreServices`；`LifecycleGraph` 按依赖构建有向无环图，校验无环无缺后正序启动、逆序清理。
2. 配置生效后初始化管理器：`DatabaseManager.loadAsync()` 异步建池与迁移成功后回主线程激活业务服务；`GameManager.load()` 注册地图、题库与蓝图；登录拦截由 `BootstrapAdmissionGate` 负责。
3. `CoreServices.awaitStartupReadiness()` 异步等待 `GameManager.whenInitialMapsLoaded()`；开启 Redis 时并行等待 Redis 和 `RemoteWorldManager` 首次激活（传输分支有 10 秒超时降级和后台重试，不阻塞主线程）。
4. 回到主线程核对插件状态与启动代次后放开登录准入，并输出 `[Bootstrap] 启动 | 加载完成`。

## 数据目录与配置管理

代码统一通过 `RuntimePlugin.paths()` 和 `PluginPaths` 访问插件数据目录下的六个顶层入口：`config.yml`、`config/`、`games/`、`templates/`、`state/` 和 `logs/`。

配置管理规则（文件清单见 [配置参考](../03-operations/01-configuration-reference.md)）：

- 所有受管 YAML 以 `dont-edit-this.version: 2` 为基线，通过 `ConfigUpgrade.upgrade` 按 `v -> v+1` 顺序在内存中迁移并原子替换，保留管理员覆盖和密钥。
- 通过 `@ConfigSections` 和 `ConfigurationFields` 声明与校验配置分组，整份配置加载无误后以 `CoreConfigSnapshot` 一次性发布，失败保持旧快照。
- 游戏配置键严格取 `GameTypeEnum.configurationName()` 的 PascalCase；SQL、连接池和 DAO 全部留在 `database` 包；文案与菜单走 `ThemePalette`、`GameDisplayCatalog` 和 `gui.yml` 的 `use:` 继承（详见 [展示资源契约](09-presentation-resources.md)）。

## 坐标配置

本地游戏模板统一使用局部坐标有序映射 `{x, y, z, yaw, pitch}`，方块与区域使用 `{x, y, z}`（位置最多 4 位小数、角度 2 位、无负零），严禁写世界名、网格偏移、字符串坐标或 Bukkit 自动序列化标签：

```yaml
spawn: {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
spawn-points:
  - {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
```

- 地图单点声明为 `@ConfigOption ConfiguredLocation`（setter 调 `captureLocation`，getter 调 `resolveLocation`），点位列表用 `LocationConfig.writeList`，配置读取用 `ConfiguredLocation.read` 和 `ConfigurationValueReader`。
- 运行时用 `config.runtimeView(mounted.getName(), dx, dz)` 一次性绑定世界和平移 X/Z；编辑沙盒通过 `bindActiveRuntimeWorld` 零偏移绑定临时世界，不写回 YAML。
- 只有 `config.yml` 的 `lobby.location` 包含 `world` 字段（`{world, x, y, z, yaw, pitch}`），玩家 PDC 返回点由 `LobbyReturnLocations` 单独维护。

## 按任务查找开发文档

| 改动内容 | 推荐先看 |
| --- | --- |
| 新增游戏、分区算法、规则介绍 | [游戏接入与地图开发](06-game-integration.md) |
| 倒计时、状态迁移、停赛、热重载与高频移动 | [比赛生命周期](07-match-lifecycle.md) |
| 队伍管理、离线建档、UUID 与登录交接 | [玩家 UUID 契约](04-player-uuid-contract.md)、[队伍与身份](08-data-and-delivery.md#队伍与身份) |
| 模板发布、世界虚拟化、地图改名与蓝图缓存 | [地图模板与世界虚拟化](05-world-templates-and-virtualization.md) |
| 正式积分 WAL、日常战绩、四方言数据库与交付 | [数据一致性与交付](08-data-and-delivery.md) |
| 旁观资格、实体显隐、Blink-Cut、定位栏与 Tab | [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md) |
| 主题色板、消息键、声明式菜单、侧栏和跨服展示 | [展示资源与渲染契约](09-presentation-resources.md) |
| Bingo 引擎、题库扩展与 Folia Worker 开发 | [Bingo 开发准则](10-bingo-development.md)、[Bingo 回归与排障](../05-validation/07-bingo-regression.md) |
| 测试组织、评审与隔离回归 | [测试体系](02-testing.md)、[合并前评审清单](08-data-and-delivery.md#合并前的评审清单)、[生命周期回归](../05-validation/06-lifecycle-regression.md) |

## 代码格式与静态检查

提交前在仓库根目录运行（首次配置 Python 依赖见 [维护脚本说明](../../scripts/README.md#开发检查)）：

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts
ruff check scripts
git diff --check
```

代码测试和原生验收按 [测试体系](02-testing.md) 执行，交付步骤见 [发布、验收和回退](08-data-and-delivery.md#发布验收和回退)。
