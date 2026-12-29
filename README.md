# ChampionshipsCore

ChampionshipsCore 是一套面向 Minecraft 团队锦标赛的服务端插件体系，内置 23 个游戏项目。主服 Paper 上的 Core 负责报名名册、正式赛程、地图编辑、计分和旁观；其中 21 个本地游戏使用版本化的地图模板，宾果飞速和速通猎人既可以在 Core 本地运行，也可以放到独立的 Folia 节点 `worker` 上分槽并发运行（速通猎人仅在自由游玩模式开放）。

## 常用入口

| 目的 | 推荐文档 |
| --- | --- |
| 搭建单机或单服环境 | [快速开始](#快速开始) |
| 举办手动赛和正式赛 | [比赛启动](docs/02-games/02-game-start.md)、[命令参考](docs/03-reference/01-commands.md) |
| 创建、编辑和发布地图 | [Map Studio 地图编辑](docs/02-games/03-map-editing.md) |
| 接入认证组件与远端世界服 | [认证组件部署](docs/01-getting-started/01-auth-deployment.md)、[跨服架构](docs/01-getting-started/02-world-remote-architecture.md) |
| 参与代码开发或维护协议客户端 | [开发规范与约束](docs/04-development/11-engineering-constraints-and-standards.md)、[完整文档索引](docs/README.md) |

## 核心特性

- **三种运行模式**：支持管理员手动开局（不写正式榜）、正式赛程（投票、配对、多轮计分与决赛）以及自由游玩 DAILY 模式（在线匹配与独立排行榜）。正式常规地图按 16 队、每队 4 人（64 席）容量设计。
- **统一的旁观与重连体验**：规则介绍先传送到目标世界再切换游戏模式；观战保持完整在线 Tab 列表，同世界远距离传送采用 Blink-Cut 消除穿墙拖影；赛中死亡或掉线重连沿用本轮淘汰或复活倒计时。
- **完整的 Bot 参赛与测试链路**：正式纯 Bot 队伍在 cc-web 分队，由独立守护进程在 `bot` 运行；协议客户端 [Harness](harness/protocol-client/README.md) 支持在隔离环境用 64 名参赛 Bot 和外部观众跑完多轮回归。

## 环境要求

| 组件 | 版本要求 |
| --- | --- |
| Java | 构建与运行均需 Java 25 |
| Core 服务端 | Paper 26.3（编译 API 为 `26.3.build.171-beta`） |
| 数据库 | MariaDB（默认）、MySQL、PostgreSQL 18 或本地 SQLite；使用网络数据库时需提前建库并授予读写与表结构迁移权限 |
| 必需前置插件 | PacketEvents 2.14.0、PlaceholderAPI 2.12.3、FastAsyncWorldEdit 2.16.1 |
| 构建工具 | Maven（依赖版本和仓库地址定义在根目录和各子模块的 `pom.xml`） |

Core 和 World Worker 统一使用 PacketEvents 处理数据包，不需要同时安装 ProtocolLib。FAWE 的 Bukkit 与 Core API 保持同一版本。Core 本体运行在 Paper 上；宾果飞速和速通猎人的远程世界由独立的 [Folia Worker](world/world-worker/README.md)（Folia 26.3 build 5）承载。单服 `LOCAL` 模式无需 Redis、代理或认证平台即可直接运行。

## 快速开始

1. 准备好 Paper 26.3、前置插件和数据库。在仓库根目录打包 Core：
   ```bash
   mvn -B -ntp -pl core/core-plugin -am clean package
   ```
   把 `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` 放进 `plugins/` 目录。
2. 首次启动生成 `plugins/ChampionshipsCore/` 后先停服。参考 [配置参考](docs/03-operations/01-configuration-reference.md) 填写服务器模式、大厅位置和数据库连接（本地试用可直接选 SQLite）。
3. 再次启动并查看控制台日志，确认前置插件、数据库迁移和资源加载无报错。管理员授予 `cc.admin`，普通玩家授予 `cc.player`。用 `/cc team` 检查队伍系统，用 `/cc map` 打开地图工作室。
4. 在工作室建好地图并发布，创建测试队伍后执行 `/cc game start <游戏> <地图> all` 试跑一局，确认出生、介绍、结算回厅和场地清理正常。准备上线正式赛池前参考 [比赛启动验证](docs/05-validation/01-game-start-validation.md) 做满编检查。
5. 需要跨服世界、统一账号或网页办赛时，再按需接入 cc-web、Redis、AuthProxy、AuthBridge 和 World Worker。Core 与 cc-web 各自独立维护数据库，通过签名 HTTP 接口同步。

## 构建与部署

从仓库根目录执行完整构建和测试：

```bash
mvn -B clean package
```

主要可部署插件产物（版本号以当前 `pom.xml` 为准）：

| 插件 | 产物路径 | 首次安装目录 |
| --- | --- | --- |
| Core | `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` | Paper 的 `plugins/` |
| World Worker（可选） | `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar` | 独立 Folia 的 `plugins/` |
| AuthBridge（可选） | `auth/auth-bridge/target/championships-auth-bridge-2.0.0-SNAPSHOT.jar` | 安装了 Core 和 AuthMe 的 Paper `plugins/` |
| AuthProxy（可选） | `auth/auth-proxy/target/championships-auth-proxy-2.0.0-SNAPSHOT.jar` | BungeeCord 的 `plugins/` |

共享模块以及 Core 的 SPI、运行时和游戏模块都会打包进对应插件，不需要单独安装。压力测试插件 `world/world-loadtest` 只用于隔离测试服，见 [LoadTest 说明](world/world-loadtest/README.md)。

### 插件升级

升级生产节点前先暂停玩家准入，排空进行中的比赛与世界交还。每次重启前都确认 `paper` 和 `worker` 的 `list` 以及 `proxy` 的 `glist` 全部为 0，然后按 `proxy` → `worker` → `paper` 的顺序逐台更新：

| 节点 | 更新方式 | 启动核对项 |
| --- | --- | --- |
| BungeeCord | 在 `proxy/plugins/` 直接替换同名 AuthProxy JAR | 检查 `proxy.log.0` 中 AuthProxy 正常启用并监听端口 |
| Folia | 把同名 Worker JAR 放入 `worker/plugins/update/` | 确认双槽均输出就绪日志，旧局已交还 |
| Paper | 把同名 Core、AuthBridge JAR 放入 `paper/plugins/update/` | 确认配置、数据库、地图和回程心跳均正常 |

投放文件时严格匹配目标服务器 `plugins/` 下已安装的精确文件名，不要直接覆盖运行中的 Paper/Folia JAR，也不要在插件目录里留备份 JAR。完整流程见 [部署、世界升级与回滚](docs/03-operations/01-deployment-and-migration.md#三服滚动升级)。

## 配置文件总览

Core 的全部运行文件位于 `plugins/ChampionshipsCore/`，完整字段说明见 [配置参考](docs/03-operations/01-configuration-reference.md)：

| 文件或目录 | 用途 |
| --- | --- |
| `config.yml` v2 | 运行模式、数据库、玩家身份、队伍、大厅、赛事权重、榜单同步和跨服选项 |
| `config/games.yml` v2 | 23 项游戏的开关、正式地图池、榜单同步、自由游玩参数、玩法规则和分值 |
| `config/rules.yml` v2 | 赛程公告、投票时长以及每个游戏的目标、玩法、计分和提示，详见 [游戏介绍格式](docs/04-development/06-game-integration.md#游戏介绍的统一格式) |
| `config/scoreboards.yml` v2 | 大厅、地图编辑和 23 项游戏的原生 `{...}` 侧栏模板（支持自定义模板回退 PAPI） |
| `config/message.yml` v2 / `config/gui.yml` v2 | 语义色板、游戏展示目录、消息文案和声明式菜单配置 |
| `games/` | Bingo 题库、BuildMart 共享蓝图、人机验证结构文件和激流教学配置 |
| `templates/` | 本地游戏的地图草稿、不可变发布修订和同版资产 |
| `state/` 与 `logs/` | 持久化状态、积分日志、赛事导出和运行日志，目录说明见 [资源目录](docs/02-games/03-map-editing.md#资源目录) |

### 接入 cc-web 的三域密钥

接入 cc-web 时，为 AUTH、CORE、BOT 三个域分别准备一把独立的随机密钥（至少 32 个 UTF-8 字节）。程序会自动补齐默认客户端 ID，每个组件只需配置自己所属域的那把密钥：

- **AUTH**：AuthProxy 和 AuthBridge 填写相同的 `api.hmac-secret`；如果开启代理转发票据，World Worker 的 `forwarding-ticket.hmac-secret` 也填这把密钥。
- **CORE**：Core 填写 `leaderboard-sync.hmac-secret`，同时用于赛事同步、日常榜上传和显式开启的自动化测试租约。
- **BOT**：正式 Bot 守护进程和 cc-web 测试客户端通过环境变量 `CC_BOT_HMAC_SECRET` 注入。

固定 ID 与租约派生规则见 [签名密钥](docs/03-operations/01-configuration-reference.md#签名密钥)，代理票据开启顺序见 [代理转发凭据](docs/01-getting-started/01-auth-deployment.md#代理转发凭据)，Bot 主机部署见 [协议客户端指南](harness/protocol-client/README.md#主机部署)。

### 常见运营修改

| 修改内容 | 操作方式 |
| --- | --- |
| 游戏规则、图标与文案 | 按 [游戏指南](docs/02-games/01-games.md) 第三列选用 PascalCase 键名；名称、颜色和图标在 `catalog.games.<PascalCase>`，共享按钮在 `buttons.*`，详见 [展示资源契约](docs/04-development/09-presentation-resources.md) |
| 本地图与草稿 | 进入 Map Studio 后潜行按 F 打开检查器，`/cc map save` 保存草稿，`/cc map publish` 发布新修订（加 `--stay` 发布后留场）。已发布修订只读 |
| 坐标写法 | 只有 `config.yml` 的 `lobby.location` 带世界名；地图模板统一用局部 `{x, y, z, yaw, pitch}`，向量用 `{x, y, z}`，坐标最多保留 4 位小数，角度最多 2 位 |
| 世界游戏 | Bingo 预设写在 `games.Bingo.presets`，速通猎人仅支持自由游玩；两者均按代动态创建三维度世界，不进 Map Studio |
| 切换远端世界 | 配置好 Redis、代理和 [World Worker](world/world-worker/README.md) 后，在 `config.yml` 调整 `world-games.bingo.execution-mode` 或 `world-games.minehunt.execution-mode` 并重启 |
| 升级 Paper 世界 | 升级前先跑 `/cc map upgrade-world --all --dry-run` 盘点旧区块，再按 [升级 Paper 世界](docs/03-operations/01-deployment-and-migration.md#升级-paper-世界) 逐图转换发布 |

在空闲窗口执行 `/cc admin reload --confirm` 可以热重载常规配置并重新检查正式地图池容量；数据库连接、远端执行模式以及 JAR 更新需要按 [插件升级](#插件升级) 重启生效。

## 文档与开发

全部文档按角色和专题汇总在 [docs/README.md](docs/README.md)。动手改代码前建议先读 [开发规范与约束](docs/04-development/11-engineering-constraints-and-standards.md)，再对照 [游戏接入表](docs/04-development/06-game-integration.md#游戏接入表) 和 [测试体系](docs/04-development/02-testing.md)。提交代码前参考 [开发指南](docs/04-development/01-development.md#按任务查找开发文档) 和 [评审清单](docs/04-development/08-data-and-delivery.md#合并前的评审清单)。

## 许可证与致谢

本项目基于 [MIT License](LICENSE) 开源。Bingo 任务机制和部分图标参考上游项目 [MineBingo](https://gitee.com/chancelethay/minebingo)，任务图标的来源与版权信息记录在 [SOURCES.md](core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)。
