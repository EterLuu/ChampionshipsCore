# ChampionshipsCore

ChampionshipsCore 是一套面向 Minecraft 团队锦标赛的服务端插件体系，内置 23 个游戏项目。

在整套赛事架构里，ChampionshipsCore 与网站平台 cc-web 各自维护独立数据库，通过带签名的内部 HTTP 接口同步名册、成绩、日常榜和测试租约。游戏侧的服务分工如下：

- Paper 主服上的 **Core** 负责报名名册、正式赛程、地图编辑、实时计分、观战体验以及 21 个本地模板游戏的执行。
- 独立 Folia 节点 `worker` 上的 **World Worker** 通过双槽位并发运行宾果飞速和速通猎人两款动态世界游戏（单服场景下，这两款游戏也可以直接留在 Core 本地运行；速通猎人仅在自由游玩模式开放）。
- **AuthProxy**（BungeeCord）与 **AuthBridge**（Paper）属于可选认证组件，分别负责代理层准入控制和后端 AuthMe 账号同步。
- 正式纯 Bot 队伍由管理员在 cc-web 完成分队与授权，由独立运行在 `bot` 的守护进程接入比赛。

## 常用入口

| 你想做什么 | 推荐阅读 | 完成后能达到的效果 |
| --- | --- | --- |
| 搭建单机或单服环境 | [快速开始](#快速开始) | 插件正常启用、数据库可读写、已发布地图能够顺利开局 |
| 举办手动赛和正式赛 | [比赛启动](docs/02-games/02-game-start.md)、[命令参考](docs/03-reference/01-commands.md) | 队伍名册和地图容量通过校验，正式轮次与决赛计分可核对 |
| 创建、编辑和发布地图 | [Map Studio 地图编辑](docs/02-games/03-map-editing.md) | 在独立沙盒中完成采点与校验，新修订发布后可从磁盘复验 |
| 接入认证组件和远端世界服 | [认证组件部署](docs/01-getting-started/01-auth-deployment.md)、[跨服架构](docs/01-getting-started/02-world-remote-architecture.md) | 全链路 UUID 保持一致，远端双槽能正常交还且回程链路可靠 |
| 参与代码开发或维护协议客户端 | [开发规范与约束](docs/04-development/11-engineering-constraints-and-standards.md)、[完整文档索引](docs/README.md) | 清楚模块边界与核心契约，按影响范围补齐测试与兼容验证 |

## 核心能力

- **三种运行模式**：支持管理员手动开局（用于试赛和排练，不写入正式排行榜）、正式赛程（涵盖投票选图、队伍配对、多轮权重计分和决赛对决）以及自由游玩 DAILY 模式（支持在线队列匹配、小队同行和独立日常战绩）。常规正式赛地图统一按 16 队、每队 4 人（共 64 席）容量设计与验收。
- **统一的旁观与断线重连体验**：规则介绍阶段会先把玩家传送到目标世界，再切换游戏模式，避免切世界时闪烁穿帮。观战期间对所有人保留完整的在线 Tab 列表，同世界远距离传送走 Blink-Cut 协议消除穿墙拖影。赛中死亡或断线重连会延续本轮原有的淘汰或复活冷却状态，不会借重连洗白。
- **完整的 Bot 参赛与无人值守回归链路**：正式赛纯 Bot 队伍在 cc-web 审核分队后，由 `bot` 的守护进程按队拉起和退场。仓库内置的 Node 协议客户端 [Harness](harness/protocol-client/README.md) 可以在隔离环境里驱动 64 名参赛 Bot 与外部观众，完整验证多轮赛程、旁观显隐和故障恢复。

## 运行环境要求

| 组件 | 版本要求 |
| --- | --- |
| Java | 构建和运行均要求 Java 25 |
| Core 服务端 | Paper 26.3（编译依赖 API 为 `26.3.build.171-beta`） |
| 数据库 | MariaDB（默认）、MySQL、PostgreSQL 18 或本地 SQLite。使用网络数据库时需要提前建库，并授予读写与表结构迁移权限 |
| 必需前置插件 | PacketEvents 2.14.0、PlaceholderAPI 2.12.3、FastAsyncWorldEdit 2.16.3 |
| 构建工具 | Maven（具体依赖版本和仓库地址定义在根目录和各子模块的 `pom.xml` 中） |

Core 和 World Worker 统一基于 PacketEvents 处理底层数据包。如果从旧环境升级，只需在各自平台保留对应的 PacketEvents JAR，不需要同时安装 ProtocolLib。

FastAsyncWorldEdit 的 Bukkit 端与 Core API 保持同一版本。Core 本体运行在 Paper 上，不支持直接放进 Folia；宾果飞速和速通猎人的远程世界由独立的 [World Worker](world/world-worker/README.md)（运行在 Folia 26.3 build 5）承载。如果只使用单服 `LOCAL` 模式，不需要部署 Redis、BungeeCord 代理或外部认证平台，装好主服插件即可运行。

## 快速开始

1. 准备好 Paper 26.3、前置插件以及独立的数据库。在仓库根目录打包 Core 插件：
   ```bash
   mvn -B -ntp -pl core/core-plugin -am clean package
   ```
   将生成的 `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` 放进 Paper 的 `plugins/` 目录。
2. 首次启动服务端，待 `plugins/ChampionshipsCore/` 目录生成默认配置文件后停服。对照 [配置参考](docs/03-operations/01-configuration-reference.md) 填写服务器运行模式、身份策略、大厅位置和数据库连接。本地试用可以直接选用 SQLite；使用网络数据库时，需要提前建好库并确保账号具备自动迁移表结构的权限。
3. 再次启动服务端并观察控制台日志，确认前置插件、数据库迁移和内置资源全部正常加载。给管理员授予 `cc.admin` 权限，给普通玩家授予 `cc.player` 权限。进服后可以先运行 `/cc team` 检查队伍服务是否正常，再运行 `/cc map` 打开地图工作室。
4. 仓库内置的是默认配置模板，实际比赛场地需要运营方准备。在 Map Studio 里建图、采点、校验并发布修订，然后创建测试队伍，运行 `/cc game start <游戏> <地图> all` 试跑一局，重点核对出生点、规则介绍、结算回厅以及赛后场地释放是否顺畅。准备接入正式赛池前，另按 [比赛启动验证](docs/05-validation/01-game-start-validation.md) 做一次满编容量检查。
5. 需要跨服世界、统一账号审核或网页办赛时，再按需接入 cc-web、Redis、BungeeCord 代理、AuthProxy、AuthBridge 和 World Worker。Core 与 cc-web 各自独占数据库，所有跨服务同步都走带签名的 HTTP 接口。

## 构建与部署

从仓库根目录运行与 CI 一致的完整构建和单元测试：

```bash
mvn -B clean package
```

仓库会生成以下主要可部署插件产物（文件名中的版本后缀以当前 `pom.xml` 为准）：

| 插件 | 产物路径 | 首次安装目录 |
| --- | --- | --- |
| Core | `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` | Paper 的 `plugins/` |
| World Worker（可选） | `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar` | 独立 Folia 的 `plugins/` |
| AuthBridge（可选） | `auth/auth-bridge/target/championships-auth-bridge-2.0.0-SNAPSHOT.jar` | 安装了 Core 和 AuthMe 的 Paper `plugins/` |
| AuthProxy（可选） | `auth/auth-proxy/target/championships-auth-proxy-2.0.0-SNAPSHOT.jar` | BungeeCord 的 `plugins/` |

共享模块以及 Core 的 SPI、运行时和游戏模块都会在打包阶段打进对应插件 JAR，不需要额外拷贝。压测插件 `world/world-loadtest` 只用于可随时清理的隔离测试服，不要放进生产环境，具体用法见 [LoadTest 说明](world/world-loadtest/README.md)。

### 插件升级

如果本次改动只涉及文档或静态检查脚本，不需要重新打包，也不要重启任何生产服务。

需要更新生产插件时，先暂停新玩家准入，等进行中的比赛、地图编辑和跨服交还全部排空。每次重启任意一台服务端之前，都必须重新确认 `paper` 和 `worker` 的 `list` 以及 `proxy` 的 `glist` 全部为 0，只要任意一处查询失败或仍有人在线就先停下来排查。确认空服后，按 `proxy` → `worker` → `paper` 的顺序逐台更新受影响的节点：

| 节点 | 更新方式 | 启动后的验收标准 |
| --- | --- | --- |
| BungeeCord | 在 `proxy/plugins/` 直接替换同名的 AuthProxy JAR 后重启代理 | 查看 `proxy.log.0`，确认本次启动中 AuthProxy 正常启用并成功监听端口 |
| Folia | 将同名的 World Worker JAR 放入 `worker/plugins/update/` 后重启 Folia | 确认更新包已被消费，双槽均输出就绪日志，且没有残留的未交还旧局 |
| Paper | 将受影响的同名 Core、AuthBridge JAR 放入 `paper/plugins/update/` 后重启 Paper | 确认更新包已被消费，配置加载、数据库迁移、正式地图检查和回程就绪均正常 |

投放更新文件时，必须和目标服务器 `plugins/` 根目录中已安装的 JAR 文件名逐字一致（包括大小写和版本号）。不要直接覆盖、移动或删除正在运行的 Paper/Folia 插件 JAR，不要在插件目录里留备份 JAR，也不要误删无关的待更新文件。只要改动涉及 Core 与 Worker 共享协议或行为，两端就必须配套验证并成对更新。完整步骤见 [三服滚动升级](docs/03-operations/01-deployment-and-migration.md#三服滚动升级)。

## 配置文件与日常维护

Core 的全部运行配置、地图模板和持久状态都保存在 `plugins/ChampionshipsCore/` 目录下。详细字段说明、默认值和约束见 [配置参考](docs/03-operations/01-configuration-reference.md)：

| 文件或目录 | 用途说明 |
| --- | --- |
| `config.yml` | 服务器运行模式、数据库连接、玩家身份策略、队伍限制、大厅位置、轮次权重、榜单同步和跨服世界选项 |
| `config/games.yml` | 23 项游戏的开关、正式地图池、日常榜同步项、自由游玩参数、玩法规则和分值，以及 Bingo 预设与两款世界游戏的三维度边界 |
| `config/rules.yml` | 赛程公告、开场与轮间倒计时、正式投票时长和封盘设置，以及每项游戏的目标、玩法、计分和提示，详见 [游戏介绍格式](docs/04-development/06-game-integration.md#游戏介绍的统一格式) |
| `config/scoreboards.yml` | 大厅、地图状态、地图编辑和 23 项游戏的内置侧栏模板（默认全部使用原生 `{...}` 占位符，自定义模板可选开启 PAPI 回退） |
| `config/message.yml`、`config/gui.yml` | 九种语义色板、23 项游戏展示目录、领域消息文案、运维日志模板以及声明式菜单配置 |
| `games/` | Bingo 题库、标签与难度表、BuildMart 共享蓝图、人机验证房间结构和激流勇进教学配置 |
| `templates/` | 21 个本地模板游戏的地图定义、版本化发布修订、编辑草稿和同版资产 |
| `state/` 与 `logs/` | 持久化运行状态、积分预写日志、赛事导出文件和运行日志，目录约定见 [资源目录](docs/02-games/03-map-editing.md#资源目录) |

### 接入 cc-web 的三域密钥

接入 cc-web 时，需要分别为 AUTH、CORE、BOT 三个安全域准备一把独立的随机密钥，每把密钥至少 32 个 UTF-8 字节。各组件会自动补齐固定的客户端 ID，部署时只需给每个组件填写自己所属域的那一把密钥：

- **AUTH 域**：AuthProxy 和 AuthBridge 在各自的 `api.hmac-secret` 中填写同一把 AUTH 密钥。启用代理转发票据后，World Worker 的 `forwarding-ticket.hmac-secret` 也填写这把密钥。
- **CORE 域**：Core 在 `leaderboard-sync.hmac-secret` 中填写 CORE 密钥，统一用于赛事阵容同步、日常榜上传以及显式开启的自动化测试租约。
- **BOT 域**：正式赛 Bot 守护进程和 cc-web 测试客户端通过环境变量 `CC_BOT_HMAC_SECRET` 注入 BOT 密钥。

各域固定客户端 ID 与测试租约密钥的派生规则见 [签名密钥](docs/03-operations/01-configuration-reference.md#签名密钥)，代理转发凭据的分步开启方式见 [代理转发凭据](docs/01-getting-started/01-auth-deployment.md#代理转发凭据)，Bot 主机部署说明见 [协议客户端主机部署](harness/protocol-client/README.md#主机部署)。

### 常见运营操作

| 运维场景 | 推荐做法 |
| --- | --- |
| 调整游戏规则、图标和文案 | 按 [游戏指南](docs/02-games/01-games.md) 第三列使用准确的 PascalCase 键名。游戏显示名、颜色和图标统一维护在 `catalog.games.<PascalCase>`，菜单共享按钮复用 `buttons.*`，详见 [展示资源契约](docs/04-development/09-presentation-resources.md) |
| 编辑和发布本地地图 | 通过 `/cc map` 进入 Map Studio，潜行按 F 打开四页检查器完成设置。`/cc map save` 只保存草稿且不退出编辑，`/cc map publish` 发布不可变的新修订（附加 `--stay` 可在发布后留在原地继续调整）。严禁直接手工修改已发布目录 |
| 编写配置文件坐标 | 只有 `config.yml` 中的 `lobby.location` 需要填写世界名。本地模板点位统一写为 `{x, y, z, yaw, pitch}`，区域边界和向量写为 `{x, y, z}`；坐标最多保留 4 位小数，角度最多保留 2 位 |
| 管理两款世界游戏 | Bingo 的具名预设和边界配置在 `games.Bingo.presets` 与 `games.Bingo.world`，速通猎人仅支持自由游玩。两款游戏均按代动态创建主世界、下界和末地三个维度，不进入 Map Studio |
| 切换远端世界执行 | 配置好 Redis、代理路由和 [World Worker](world/world-worker/README.md) 后，在空闲窗口调整 `config.yml` 中的 `world-games.bingo.execution-mode` 或 `world-games.minehunt.execution-mode`，然后完整重启 Core |
| 升级 Paper 地图世界 | 升级 Paper 主版本前先运行 `/cc map upgrade-world --all --dry-run` 盘点所有旧区块，确认范围后再按 [升级 Paper 世界](docs/03-operations/01-deployment-and-migration.md#升级-paper-世界) 在独立副本中完成转换并发布新修订 |

在空闲窗口执行 `/cc admin reload --confirm` 可以热重载常规配置文件，并自动重新检查正式赛地图池的容量。数据库连接变更、远端执行模式切换以及插件 JAR 更新都需要按 [插件升级](#插件升级) 重启生效。

## 文档与参与开发

全部运维、玩法、命令、设计和验证文档都汇总在 [docs/README.md](docs/README.md)。准备修改代码前，建议先读 [开发规范与约束](docs/04-development/11-engineering-constraints-and-standards.md)，再结合 [游戏接入表](docs/04-development/06-game-integration.md#游戏接入表) 和 [测试体系](docs/04-development/02-testing.md) 明确影响范围。

贡献代码时，可以通过 [按任务查找开发文档](docs/04-development/01-development.md#按任务查找开发文档) 快速定位对应契约。提交评审前请对照 [合并前的评审清单](docs/04-development/08-data-and-delivery.md#合并前的评审清单)，说清解决的问题、涉及模块、兼容与迁移范围、已完成的验证和尚未覆盖的场景；涉及 Core 与 Worker 共享逻辑的改动必须同时核对两端。

## 许可证与致谢

本项目基于 [MIT License](LICENSE) 开源。宾果飞速的任务机制和部分任务图标参考了上游项目 [MineBingo](https://gitee.com/chancelethay/minebingo)，全部任务图像的来源与版权记录见 [SOURCES.md](core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)。
