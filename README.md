# ChampionshipsCore

ChampionshipsCore 为 Minecraft 团队锦标赛提供 22 个游戏项目。Paper 上的 Core 管理报名名册、排程、地图、计分和旁观。20 项游戏使用版本化模板。宾果飞速与速通猎人可在本机运行，也可各占 `worker` 上的一个 Folia 槽并发运行。速通猎人只开放 DAILY。

| 我要做什么 | 从这里开始 | 完成条件 |
| --- | --- | --- |
| 搭建单服 | [快速开始](#快速开始) | 插件启用、数据库可写、已发布地图可启动 |
| 举办正式赛 | [比赛启动](docs/02-games/02-game-start.md) · [命令](docs/03-reference/01-commands.md) | 名册与地图容量通过校验，正式计分可核对 |
| 制作场地 | [Map Studio](docs/02-games/03-map-editing.md) | 沙盒校验通过，新修订从磁盘复验成功 |
| 接入认证和远端世界 | [认证部署](docs/01-getting-started/01-auth-deployment.md) · [跨服架构](docs/01-getting-started/02-world-remote-architecture.md) | UUID 一致，双槽可交还，回程可用 |
| 维护代码或协议客户端 | [工程约束、红线限制与开发规范](docs/04-development/11-engineering-constraints-and-standards.md) · [文档索引](docs/README.md) | 按影响面提交测试与兼容证据 |

## 主要功能

- 手动局用于试赛，正式赛按登记名册选图、投票、配对与结算，DAILY 独立匹配和记录战绩。常规正式地图按 16 队、每队 4 人验收。
- 规则介绍先抵达目标世界再设模式。观战保留完整 Tab，同世界远距离瞬移使用 Blink-Cut。死亡重连沿用本轮淘汰或冷却状态。
- 正式 Bot 在 cc-web 分队，由 `bot` 运行。隔离 [Harness](harness/protocol-client/README.md) 可用 64 个参赛席位及外部观众验证多轮行为。

## 运行要求

| 组件 | 要求 |
| --- | --- |
| Java | JDK 25（构建）；Java 25（运行） |
| Core 服务端 | Paper 26.3，项目编译 API 为 `26.3.build.171-beta` |
| 数据库 | MariaDB（默认）、MySQL、PostgreSQL 18 或本地 SQLite。使用数据库服务器时需预建数据库并授予读写与结构迁移权限 |
| 必需插件 | PacketEvents 2.14.0、PlaceholderAPI 2.12.3、FastAsyncWorldEdit 2.16.1 |
| 构建工具 | Maven；依赖版本与仓库地址由根目录和各模块的 `pom.xml` 定义 |

Core 与 World Worker 的发包依赖为 PacketEvents。升级旧服时保留各自平台的 PacketEvents JAR，不需要并装 ProtocolLib。

FAWE 的 Bukkit 与 Core API 使用同一版本。Core 的插件描述未声明 Folia 支持；Bingo 和速通猎人的远程执行共用独立的 [Folia Worker](world/world-worker/README.md)，使用 Folia 26.3 build 5。单服 `LOCAL` 模式无需 Redis、代理或身份平台。

## 快速开始

1. 准备上表的 Paper、依赖插件与独立数据库。从仓库根运行 `mvn -B -ntp -pl core/core-plugin -am clean package`。首次安装将下表的 Core 产物放入 `plugins/`。
2. 启动生成 `plugins/ChampionshipsCore/` 后停服。按[配置参考](docs/03-operations/01-configuration-reference.md)配置服务器身份、大厅、数据库类型与连接。单机试用可选择 SQLite。网络数据库需先建库并授予迁移权限，连接信息由部署环境提供。
3. 启动后检查插件依赖、数据库迁移和加载日志。管理员需 `cc.admin`，普通玩家需 `cc.player`。运行 `/cc team` 核对队伍服务，再用 `/cc map` 选择游戏。仓库提供配置模板，运营方需准备场地。
4. 在工作室建图、校验并发布。登记队伍后用 `/cc game start <游戏> <地图> all` 试赛，核对出生、介绍、回厅和场地释放。正式接入前另做[满编检查](docs/05-validation/01-game-start-validation.md)。
5. 按需接入 cc-web、Redis、代理和 Worker。Core 与 cc-web 各自拥有数据库，跨主机赛事同步通过认证接口完成。

## 构建与安装

完整构建与测试从仓库根目录执行，与 CI 使用相同的 Maven 生命周期：

```bash
mvn -B clean package
```

主要可部署产物如下，版本后缀以当前 POM 为准：

| 插件 | 产物 | 首次安装位置 |
| --- | --- | --- |
| Core | `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` | Paper 的 `plugins/` |
| World Worker（可选） | `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar` | 独立 Folia 的 `plugins/` |
| AuthBridge（可选） | `auth/auth-bridge/target/championships-auth-bridge-2.0.0-SNAPSHOT.jar` | 带 Core 和 AuthMe 的 Paper `plugins/` |
| AuthProxy（可选） | `auth/auth-proxy/target/championships-auth-proxy-2.0.0-SNAPSHOT.jar` | BungeeCord 的 `plugins/` |

共享模块和 Core 的 SPI、运行时与游戏模块会打包进对应插件，无需单独安装。LoadTest 仅用于可丢弃的测试环境，见 [压测插件说明](world/world-loadtest/README.md)。

### 插件升级

先暂停准入，确认比赛与交还已排空。每次生产重启前都要确认两服 `list` 和代理 `glist` 同时为零。按 `proxy → worker → paper` 逐台更新受影响节点。

| 节点 | 升级目标 | 验收依据 |
| --- | --- | --- |
| BungeeCord | `proxy/plugins/` 直接替换同名 AuthProxy | `proxy.log.0` 中本次启用和监听成功 |
| Folia | `worker/plugins/update/` 放同名 Worker | 双槽各自就绪，旧局已交还 |
| Paper | `paper/plugins/update/` 放同名 Core、AuthBridge | 配置、数据库、地图与回程检查通过 |

文件名逐一比对已安装 JAR，保留无关待更新文件。禁止覆盖、移动或删除 Paper/Folia 运行包，不备份 JAR。共享行为同步验证两端。详见[三服滚动升级](docs/03-operations/01-deployment-and-migration.md#三服滚动升级)。仅文档和静态检查变更无需打包或重启。

## 配置

Core 的配置位于 `plugins/ChampionshipsCore/`。完整字段和升级核对步骤见[配置参考](docs/03-operations/01-configuration-reference.md)。

| 文件或键 | 用途 |
| --- | --- |
| `config.yml` v2 | 模式、数据库、身份、队伍、大厅、赛事权重、榜单连接与跨服选项 |
| `config/games.yml` v2 | 22 项游戏各自的 `enabled`、`formal-maps`、`leaderboard-sync`、`daily`、`rules`、`scoring` |
| `games/bingo/` | 卡池、标签与难度表。预设与世界参数在 `config/games.yml`，文案在 `config/message.yml` |
| `config/message.yml` v2 / `config/gui.yml` v2 | 主题、游戏展示目录、领域消息与声明式菜单 |
| `config/rules.yml` v2 | 统一赛程公告及每个游戏的目标、玩法、计分和提示，详见[介绍格式](docs/04-development/06-game-integration.md#游戏介绍的统一格式) |
| `config/scoreboards.yml` v2 | 大厅、地图和 22 项游戏默认侧栏全部用原生 `{...}`，自定义模板可选 PAPI 回退 |
| `games/` | 共享蓝图、题库、房间结构与教学配置 |
| `templates/` | 20 个本地游戏的地图定义、资产、草稿和发布版 |
| `state/` / `logs/` | 持久状态、按需导出和运行日志，详见[资源目录](docs/02-games/03-map-editing.md#资源目录) |

### cc-web 签名配置

接入 cc-web 时，为 AUTH、CORE、BOT 各准备一把独立的随机密钥，每把至少 32 个 UTF-8 字节。各组件自动补齐客户端 ID，部署时只填所属域的一把密钥。

- **AUTH** 在 AuthProxy 和 AuthBridge 填写相同的 `api.hmac-secret`。启用代理票据时，WorldWorker 的 `forwarding-ticket.hmac-secret` 也填此值。
- **CORE** 在 Core 填写 `leaderboard-sync.hmac-secret`，供赛事、榜单和显式开启的无人测试使用。
- **BOT** 给正式监督进程和 cc-web 测试客户端注入 `CC_BOT_HMAC_SECRET`。

固定 ID 和测试租约派生见[签名密钥](docs/03-operations/01-configuration-reference.md#签名密钥)。代理票据默认关闭，按[认证部署](docs/01-getting-started/01-auth-deployment.md#代理转发凭据)分步开启。Bot 运行端部署见[监督进程](harness/protocol-client/README.md#主机部署)。

### 修改与生效

| 变更 | 操作 |
| --- | --- |
| 游戏规则与展示 | 按[游戏指南](docs/02-games/01-games.md)第三列选择 PascalCase 键。名称、颜色与图标取 `catalog.games.<PascalCase>`，菜单复用 `buttons.*`。详见[展示资源](docs/04-development/09-presentation-resources.md) |
| 本地图 | 潜行 + F 打开工作室检查器，`/cc map save` 保存草稿，`/cc map publish` 发布新修订。`--stay` 可继续编辑。已发布内容只读 |
| 坐标 | 仅 `config.yml` 的 `lobby.location` 带世界名。模板点位为 `{x, y, z, yaw, pitch}`，向量为 `{x, y, z}`。位置最多四位小数，角度两位 |
| 世界游戏 | Bingo 读取 `games.Bingo.presets`，速通猎人仅 DAILY。两者按代创建三维度，均不进入工作室 |
| 远端执行 | 配好 Redis、代理与[Worker](world/world-worker/README.md)，再按游戏设置 `world-games.bingo.execution-mode` 或 `world-games.minehunt.execution-mode` 并重启 |
| 版本升级 | YAML v2 由 `ConfigUpgrade` 顺序转换。数据库独立迁移至 v23。升级 Paper 前用 `/cc map upgrade-world --all --dry-run` 核对世界格式，执行[独立副本升级](docs/03-operations/01-deployment-and-migration.md#升级-paper-世界) |

空闲时使用 `/cc admin reload --confirm` 重载可热更新的配置，复核正式池容量告警。数据库连接、远端执行方式和 JAR 变动须按[升级流程](#插件升级)处理。

## 文档

[完整索引](docs/README.md)按角色和任务组织指南。开发时先读[工程规范](docs/04-development/11-engineering-constraints-and-standards.md)，再查[游戏接入表](docs/04-development/06-game-integration.md#游戏接入表)和[验证层次](docs/04-development/02-testing.md)。

## 参与开发与许可证

贡献前按[任务入口](docs/04-development/01-development.md#按任务选择入口)找到对应契约。提交前检查[评审清单](docs/04-development/08-data-and-delivery.md#合并前的评审清单)，说明问题、影响模块、兼容与迁移范围、验证结果和遗漏场景。共享功能需要同时检查 Core 与 Worker。

项目使用 [MIT License](LICENSE)。Bingo 任务机制与图像资源参考上游 [MineBingo](https://gitee.com/chancelethay/minebingo)；任务图像的来源记录见 [SOURCES.md](core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)。
