# 架构总览与开发指南

本文介绍代码的组织方式、启动过程和基本约定，帮助你判断一项改动应该放在哪里。动手前还需要阅读 [工程约束与开发规范](11-engineering-constraints-and-standards.md)，其中列出了合并前必须满足的要求。

项目使用 JDK 25 和 Maven 构建，由根 POM 和 13 个子模块组成。`harness/protocol-client` 是独立的 Node 24 项目，用于协议测试和正式参赛 Bot。

## 运行时的组成

一套完整部署包含四类进程：

| 进程 | 插件 | 作用 |
| --- | --- | --- |
| Paper | Core、AuthBridge | 管理队伍、赛程和积分，运行 21 项使用地图模板的游戏 |
| Folia | World Worker | 运行 Bingo 和速通猎人的自然世界 |
| BungeeCord | AuthProxy | 检查登录资格，连接各后端 |
| Node.js | 协议客户端 | 模拟玩家，或运行正式参赛 Bot |

Core 是比赛和积分的唯一管理者。World Worker 只执行 Core 发来的比赛清单，通过 Redis Streams 返回事件和结果。这样即使 Worker 重启，队伍、赛程和已登记的积分仍由 Core 保存。

## 改动前的基本原则

1. **先找到状态的拥有者。** 通用运行时提供能力，具体游戏实现规则，插件入口负责组装。不要为了方便，在通用代码里判断某一项具体游戏。
2. **保持依赖方向。** Core 内部只允许 `core-games` 依赖 `core-runtime`，再依赖 `core-spi`。`core-runtime` 需要游戏能力时，通过 SPI 接口取得。
3. **共享机制要两端一起检查。** 协议、展示、旁观和世界管理同时用于 Core 与 World Worker。修改后要检查两端的实现、默认资源、配置升级和测试。
4. **通过构造参数传递依赖。** 内部代码使用 `RuntimePlugin`，不要调用 `ChampionshipsCore.getInstance()`。这个静态入口只为外部插件保留。
5. **文字放在资源文件中。** 生产 Java 代码不能出现中文，注释和字符串也不例外。玩家文案和日志模板写入 YAML。

`scripts/check-source-layout.py` 会检查包的归属。移动或重命名类时，把测试一起移到对应位置，再执行干净构建，避免旧 `.class` 文件掩盖错误。

## 模块划分

| 模块 | 职责 |
| --- | --- |
| `shared/common` | 跨服消息、比赛清单、状态机、确定性标识和展示模型 |
| `shared/platform-bukkit` | Core 与 World Worker 共用的调度、玩家状态、世界和展示工具 |
| `shared/redis` | Redis Streams 收发、重试、死信和跨服聊天 |
| `world/bingo-rules` | Bingo 判题、计分、排名和结果校验 |
| `world/minehunt-rules` | 速通猎人分队、追踪方向和结算 |
| `world/world-worker` | Folia 插件，管理自然世界和远程比赛 |
| `world/world-loadtest` | 只在隔离环境使用的区块与实体压测插件 |
| `core/core-spi` | 游戏、宿主、身份事件和测试租约的接口 |
| `core/core-runtime` | 地图、赛程、队伍、自由游玩、命令和数据存储 |
| `core/core-games` | 23 项游戏的实现、Map Studio 流程和蓝图命令 |
| `core/core-plugin` | Paper 插件入口、服务组装和最终 JAR |
| `auth/auth-proxy` | BungeeCord 登录准入插件 |
| `auth/auth-bridge` | Paper 账号同步插件 |

两个规则模块不依赖 Bukkit，因此可以快速测试，也能让 Core 与 World Worker 得出相同结果。

`core-plugin` 通过 `GameRegistry`、`CommandContributor` 和 `PlaceholderContributor` 注册游戏、命令和占位符。代码已知具体游戏时，用 `manager(GameModule.ACE_RACE)` 取得带类型的管理器。只有枚举值时使用 `getAreaManager(game)`。

### 一场比赛的代码结构

23 项游戏使用相同的四层结构：

| 层次 | 主要类型 | 职责 |
| --- | --- | --- |
| 场地 | `ArenaSlotManager`、`ArenaSlot` | 登记地图，分配和回收常驻场地 |
| 会话 | `SessionFactory`、`MatchSession` | 为每次开赛创建一份新的玩法状态 |
| 事件 | `EventScope`、`ScopedEventRouter` | 把 Bukkit 事件交给正确的比赛 |
| 时间与恢复 | `PhaseGraph`、`RoundTasks`、`SlotLifecycle` | 管理阶段、定时任务、清理和地图恢复 |

场地长期存在，会话只存在一局。上一局的状态和回调都属于旧会话，不会带入下一局。多回合游戏在同一会话内由 `BoutFlow` 推进。

比赛中的定时任务必须交给 `PhaseGraph` 或 `RoundTasks`，不要直接调用 Bukkit 的 `runTask*`。否则停赛后任务仍可能执行，并修改下一局的数据。

Bingo 和速通猎人不创建本地会话。Core 用 `RemoteBingoSlot` 或 `RemoteMineHuntSlot` 跟踪远程比赛，实际状态由 World Worker 保存。逐游戏的对应关系见 [二十三项游戏场地与会话架构矩阵](06-game-integration.md#二十三项游戏场地与会话架构矩阵)。

### 代码与测试的位置

每个生产包只能属于一个 Maven 模块。游戏根包 `games/<game>/` 只放注册用的管理器，配置、规则、运行状态和展示分别放入子包。

单元测试和夹具放在所属模块的 `src/test/java` 同名包中。需要多个模块共同参与的测试放在 `core/core-plugin`。

### 世界游戏包结构

Bingo 和速通猎人分布在多个模块中。下表的包名省略公共前缀 `ink.ziip.championshipscore`。

| 领域 | 包 | 内容 |
| --- | --- | --- |
| 跨服协议 | `protocol`、`protocol.model`、`protocol.codec`、`protocol.transport` | 消息、快照、编解码和传输接口 |
| 玩法数据 | `protocol.bingo`、`protocol.minehunt` | 两种游戏的清单和事件，Bingo 规则位于 `protocol.bingo.rules` |
| Core 执行 | `games.world.execution`、`games.world.bingo` | 席位、观众同步、轮次交接和计分 |
| 自由游玩 | `core.daily` 及其子包 | 排队、小队、大厅、统计和网页同步 |
| 世界管理 | `platform.bukkit.world` | 世界组、预生成、挂载、退役和传送门 |
| Bingo 机制 | `platform.bukkit.bingo` | 目标观察、物资、世界行为、展示和地图 |
| 速通猎人规则 | `minehunt.rules` | 分队、追踪、重放和结算 |
| 速通猎人机制 | `platform.bukkit.minehunt` | 指南针追踪和 Bukkit 事件 |
| Worker 会话 | `worker.session` | 准入、连接和会话管理 |
| Worker 玩法 | `worker.runtime.bingo`、`worker.runtime.minehunt` | 两种游戏的执行过程 |

排查跨服问题时，先用比赛标识找到会话，再依次检查 Core 登记、Redis 消息、Worker 执行和结果回传。执行端的说明见 [World Worker](../../world/world-worker/README.md)。

### 外部二进制契约

CCAntiCheat 会直接调用 Core 的类和方法。这些调用在编译后写入对方的字节码，Core 改变签名时，外部插件会在运行中报错。

| 类型 | 包 |
| --- | --- |
| `ChampionshipsCore` | 公共前缀所在的根包 |
| `GameManager` | `core.game.manager` |
| `GameTypeEnum` | `spi.game` |
| `PlayerManager` | `core.player` |
| `TeamManager`、`ChampionshipTeam` | `api.team` |

以下入口的名称、参数、返回类型和静态属性必须保持不变：

- `ChampionshipsCore.getInstance()`
- `getGameManager()`、`getPlayerManager()`、`getTeamManager()` 和 `getPrepareSessionManager()`
- 返回 `ChampionshipTeam` 的队伍查询方法

需要移动这些类型时，先更新并测试外部插件，再一起发布。

## 服务启动装配流程

Core 不在主线程等待数据库、网络或地图文件。启动分为四步，准备完成前拒绝玩家登录。

1. **组装服务。** `ChampionshipsCore` 检查数据目录，再创建 `CoreServices`。`LifecycleGraph` 根据依赖关系确定启动顺序，缺少依赖或出现循环时立即停止。
2. **打开数据库。** `DatabaseManager.loadAsync()` 在后台建立连接并升级表结构，然后回到主线程启动业务服务。
3. **等待资源。** `CoreServices.awaitStartupReadiness()` 同时等待首批地图，以及已启用的 Redis 和远程比赛服务。
4. **开放登录。** 回到主线程确认插件仍在运行，再由 `BootstrapAdmissionGate` 放行，并输出 `[Bootstrap] 启动 | 加载完成`。

远程服务最多等待 10 秒。超时或失败时，Core 会记录降级状态并在后台重试，本地游戏仍可使用。地图加载没有这种降级方式，必须真正完成才能开放登录。

服务停止时按启动顺序的逆序关闭。启动中途失败也使用同一套流程，已经打开的资源不会遗漏。`isLoaded()` 只表示服务组装完成，不代表玩家已经可以登录。

## 数据目录与配置管理

`PluginPaths` 定义插件数据目录中的六个入口。代码通过 `RuntimePlugin.paths()` 取得路径，不要自行拼接。

| 入口 | 内容 |
| --- | --- |
| `config.yml` | 服务器选项、数据库和跨服连接 |
| `config/` | 游戏参数、规则、消息、菜单、侧栏和自由游玩设置 |
| `games/` | Bingo 题库、蓝图、结构和教学参数 |
| `templates/` | 地图草稿和已发布修订 |
| `state/` | SQLite、积分日志、编辑工作区和导出文件 |
| `logs/` | 运行日志和归档 |

### 内容应该放在哪个配置中

| 内容 | 位置 |
| --- | --- |
| 部署和连接选项 | `config.yml` |
| 玩法数值与正式地图池 | `config/games.yml` 的 `games.<PascalCase>` |
| 规则说明 | `config/rules.yml` |
| 局内消息与日志 | `config/message.yml` 的 `games.<PascalCase>` 与 `logs.games.<PascalCase>` |
| 游戏名称和介绍 | `config/message.yml` 的 `catalog.games.<PascalCase>` |
| 菜单与道具外观 | `config/gui.yml` |

游戏名称和介绍由 `GameDisplayCatalog` 统一提供给投票、观战、自由游玩和 Map Studio，因此不需要在每个菜单重复填写。颜色与占位符的规则见 [展示资源与渲染契约](09-presentation-resources.md)，全部配置项见 [配置参考](../03-operations/01-configuration-reference.md)。

### 读取与升级配置

配置文件顶部的 `dont-edit-this.version` 供 `ConfigUpgrade` 判断文件结构。升级先在内存中完成，保留管理员的自定义值和密钥，全部成功后才替换磁盘文件。中途失败时，原文件保持不变。

新配置分组使用 `@ConfigSections` 和 `ConfigurationFields` 声明。重载时先校验整份文档，再通过 `CoreConfigSnapshot` 一次性替换当前值。任何字段无效时继续使用旧快照，不会出现一半新值、一半旧值。

### 命令与数据访问

SQL、连接池、表结构升级和 DAO 都放在 `database` 包。命令和菜单只检查权限、解析参数，再调用业务服务。

增加或修改命令时，要一起更新 `ChampionshipPermissions`、`plugin.yml`、帮助、Tab 补全、控制台行为和 [命令参考](../03-reference/01-commands.md)。

## 坐标配置

21 项使用地图模板的游戏都保存局部坐标。模板不记录世界名和网格位置，因此同一份配置可以用于编辑沙盒、比赛世界和任意一个副本。

位置写成有序的 YAML 映射，方块位置和选区只写 `{x, y, z}`：

```yaml
spawn: {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
spawn-points:
  - {x: 10.5, y: 80, z: -20.5, yaw: 90, pitch: 0}
```

坐标最多保留 4 位小数，角度最多保留 2 位。不要把坐标写成一段文本，也不要写入 Bukkit 的序列化类型标签。

### 保存坐标

| 数据 | 写法 |
| --- | --- |
| 单个地图点位 | 声明为 `ConfiguredLocation`，用 `captureLocation` 保存，用 `resolveLocation` 读取 |
| 点位列表 | 逐项调用 `config.capturePoint(location)`，再用 `LocationConfig.writeList` 写入 |
| 方块位置与选区 | 使用 `VectorConfig` |

读取时使用 `ConfiguredLocation.read` 和 `ConfigurationValueReader`。无穷大、溢出、非法列表项，以及整数字段中的小数都应该报错，不能自动截断或跳过。删除可选点位时，要同时清除对应引用。

### 在比赛中使用坐标

比赛世界可能把同一张模板放在不同网格中。启动时用 `runtimeView` 绑定世界和水平偏移，后续从这个视图读取坐标：

```java
var view = config.runtimeView(mounted.getName(), dx, dz);
var point = view.runtimePoint(raw);
```

`runtimeView` 已经处理过的列表不能再次增加偏移。没有加载世界时，可以计算模板内的几何关系，但传送、读取方块和检测高度前必须确认世界已加载。

Map Studio 使用同样的机制，以零偏移绑定临时编辑世界。`TemplateConfigNormalizer` 只在内存中整理已发布配置，需要保存的修改必须经过草稿和新修订。

全局配置中，只有大厅位置 `lobby.location` 需要写 `world`。玩家的返回位置由 `LobbyReturnLocations` 保存到玩家数据中，不使用地图坐标格式。

## 按任务查找开发文档

| 任务 | 文档 | 重点 |
| --- | --- | --- |
| 接入新游戏或分区地图 | [游戏接入](06-game-integration.md) | 注册、场地结构、轮次、教学和自由游玩 |
| 修改倒计时、停赛或重连 | [比赛生命周期](07-match-lifecycle.md) | 阶段、旧回调、结算和释放 |
| 优化移动或后台任务 | [移动与性能](07-match-lifecycle.md#移动路由与高频任务) | 线程、事件顺序和高频查询 |
| 修改重载行为 | [热重载与卸载](07-match-lifecycle.md#热重载与卸载) | 哪些内容立即生效，哪些需要重启 |
| 修改队伍或玩家身份 | [玩家 UUID 契约](04-player-uuid-contract.md) | 离线成员、改名和 UUID 迁移 |
| 修改地图发布或世界复制 | [地图模板与世界虚拟化](05-world-templates-and-virtualization.md) | 修订、网格、租约和重命名 |
| 修改积分、统计或数据库 | [数据一致性与交付](08-data-and-delivery.md) | 事务、幂等、表结构升级和发布 |
| 修改旁观或玩家显隐 | [旁观契约](03-spectator-visibility-contract.md) | 旁观身份、实体、镜头和 Tab |
| 修改文字、菜单或侧栏 | [展示资源](09-presentation-resources.md) | 主题、槽位、字段和跨服展示 |
| 修改 Bingo | [Bingo 开发准则](10-bingo-development.md) | 判题、计分、清单和世界交还 |
| 编写或执行测试 | [测试体系](02-testing.md) | 测试层次、夹具和隔离环境 |

## 代码格式、静态检查与文档维护

Java 使用 `scripts/format-java.sh` 指定版本的 Google Java Format，缩进为四个空格。维护脚本使用 Python 3.11 或更新版本，并由 Ruff 检查。安装方法见 [维护脚本说明](../../scripts/README.md#开发检查)。

提交前在仓库根目录执行：

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts
ruff check scripts
git diff --check
```

随后按 [测试体系](02-testing.md) 选择受影响的模块。发布步骤见 [发布、验收和回退](08-data-and-delivery.md#发布验收和回退)。只修改文档时，不需要打包或重启服务器。

同一条规则只在一处完整说明，其他文档用链接引用。增加文档或调整标题后，检查 [文档索引](../README.md) 和已有锚点。临时脚本、日志和审查记录放在 `/tmp`，不要留在仓库中。
