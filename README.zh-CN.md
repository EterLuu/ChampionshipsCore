# ChampionshipsCore

[English](README.md) · [文档索引](docs/README.md) · [游戏指南](docs/02-games/01-games.md)

ChampionshipsCore 是一套运行在 Paper 上的 Minecraft 团队锦标赛插件，内置 23 个游戏项目。赛事组织者可以手动开局试赛、发起投票、按轮次加权计分，再让晋级的两队争夺冠军。玩家也可以在自由游玩大厅（DAILY）自行排队，战绩单独记录。

地图作者用 `/cc map` 在游戏内搭建场地、标记出生点并测试布局。每次发布都会生成一个只读修订，出现问题可以回滚。常规正式赛地图必须通过 16 队、每队 4 人的满编测试。实际开赛时，Core 按登记名册分配场地。

观众可以跟随任意选手，选手看不到观众。掉线重连后，Core 会恢复选手本轮的状态，淘汰结果和复活倒计时仍然有效。赛事组织者可以为纯 Bot 队伍报名，开发者可以用[协议客户端](harness/protocol-client/README.md)建立 64 个真实连接，跑完整场比赛。

## 选择部署方式

一台 Paper 服务器和一个数据库就能运行全部 23 个游戏。其中 21 个游戏使用地图工作室制作的场地，宾果飞速和速通猎人动态生成世界。速通猎人仅在自由游玩模式开放。

| 插件 | 安装位置 | 作用 |
| --- | --- | --- |
| Core | Paper 主服 | 管理队伍、赛程、游戏、积分、观战和地图。所有部署都需要它。 |
| [World Worker](world/world-worker/README.md) | 独立的 Folia 服务器 | 分担主服生成世界的负载。宾果飞速和速通猎人可以同时各开一场。需要 Redis 和 BungeeCord 代理。 |
| AuthBridge | 安装了 Core 和 AuthMe 的 Paper | 将 cc-web 上的账号同步到 AuthMe。 |
| AuthProxy | BungeeCord 代理 | 在玩家进服前检查账号资格，提供统一的 UUID。 |

接入 cc-web 和认证插件后，可以在网页上报名、审核账号、确认阵容和发布成绩。

## 运行环境

使用 Maven 和 [pom.xml](pom.xml) 指定的 JDK 与依赖构建插件。运行 Paper 时使用相同的 Java 环境。安装 PacketEvents、PlaceholderAPI 和 FastAsyncWorldEdit。FastAsyncWorldEdit 的 Bukkit 插件和 Core API 要保持一致。PacketEvents 负责发包，无需安装 ProtocolLib。要在世界服运行游戏，请在 Folia 上安装 World Worker 和 PacketEvents，Core 仍安装在 Paper 上。

Core 支持 MariaDB（默认）、MySQL、PostgreSQL 和 SQLite。本地试用可以选 `SQLITE`。使用网络数据库时，先建库并授予账号修改表结构的权限。

## 快速开始

1. 在仓库根目录构建 Core。

   ```bash
   mvn -B -ntp -pl core/core-plugin -am clean package
   ```

2. 把 `core/core-plugin/target/` 下的 Core 插件 JAR 和三个前置插件放进 Paper 的 `plugins/` 目录。
3. 启动 Paper，等 `plugins/ChampionshipsCore/` 生成默认配置后停服。在 [config.yml](docs/03-operations/01-configuration-reference.md) 中填写数据库连接、大厅位置和身份模式。
4. 重启 Paper，查看控制台，确认前置插件、数据库和内置资源都加载成功。给管理员授予 `cc.admin`，给玩家授予 `cc.player`。进服后试用 `/cc team` 和 `/cc map`。
5. 仓库提供空白配置模板。用[地图工作室](docs/02-games/03-map-editing.md)建图、采点、校验并发布。
6. 建好测试队伍，用[游戏命令名](docs/02-games/01-games.md)和地图注册名运行 `/cc game start <game> <map> all`。检查出生点、计分、返回大厅和场地复用。手动局会跳过规则介绍。

正式使用前，按[比赛启动验证](docs/05-validation/01-game-start-validation.md)做满编测试。小规模试跑无法确认场地能容纳 64 名选手。

## 构建与部署

在仓库根目录运行 `mvn -B clean package`，执行单元测试并构建所有插件。[CI](.github/workflows/maven.yml) 还会借助 Redis 做集成测试。首次安装时，按下表中的文件名模式查找插件。

| 插件 | 构建产物 | 首次安装目录 |
| --- | --- | --- |
| Core | `core/core-plugin/target/ChampionshipsCore-*.jar` | Paper 的 `plugins/` |
| World Worker | `world/world-worker/target/championships-world-worker-*.jar` | Folia 的 `plugins/` |
| AuthBridge | `auth/auth-bridge/target/championships-auth-bridge-*.jar` | Paper 的 `plugins/` |
| AuthProxy | `auth/auth-proxy/target/championships-auth-proxy-*.jar` | BungeeCord 的 `plugins/` |

其他模块会自动打包进这几个插件，不用单独安装。[LoadTest](world/world-loadtest/README.md) 是压测工具，只能装在可以随时清空的测试服上。

### 插件升级

暂停玩家进入，等比赛、地图编辑和跨服返回全部结束。每次重启前，在主服和世界服执行 `list`，在代理服执行 `glist`。只要有一处查不到结果或人数不为零，就停止升级。按下表顺序更新受影响的服务器。

| 服务器 | 新文件放在哪里 | 重启后检查什么 |
| --- | --- | --- |
| BungeeCord | 直接替换 `plugins/` 里的同名文件 | `proxy.log.0` 显示 AuthProxy 已启用，端口监听成功 |
| Folia | 放进 `plugins/update/` | 更新文件已被取走，两个游戏槽位都输出就绪日志 |
| Paper | 放进 `plugins/update/` | 更新文件已被取走，配置、数据库、正式地图和跨服返回都正常 |

新文件名必须与已安装的文件名完全一致，包括大小写和后缀。不要覆盖、移动或删除 Paper 和 Folia 上正在运行的插件文件。备份存放在插件目录之外。修改共享规则或协议后，Core 和 World Worker 要用同一次构建的产物一起更新。只修改文档或静态检查脚本时，无需打包或重启。详见[三服滚动升级](docs/03-operations/01-deployment-and-migration.md#rolling-upgrade)。

## 配置与日常维护

以下路径均相对于 `plugins/ChampionshipsCore/`。

| 位置 | 内容 |
| --- | --- |
| `config.yml` | 数据库、身份模式、大厅位置、队伍人数、轮次权重、Redis 和跨服设置 |
| `config/games.yml` | 按[游戏配置名](docs/02-games/01-games.md)设置开关、正式地图池、自由游玩人数、玩法参数和分值 |
| `config/rules.yml` | 游戏规则介绍、赛程公告、倒计时和投票时长 |
| `config/message.yml` | 主题颜色、提示和日志。`catalog.games` 为菜单、投票和战绩页提供游戏名称与图标。 |
| `config/gui.yml` | 菜单布局和按钮样式 |
| `config/scoreboards.yml` | 大厅、投票、地图编辑和各游戏的侧栏 |
| `games/` | 宾果题库、建筑蓝图和教学场地等共用素材 |
| `templates/` | 地图草稿和已发布的只读修订 |
| `state/`、`logs/` | 运行状态、赛事导出文件和日志，升级和迁移时要保留 |

用 `/cc map save` 保存草稿，`/cc map publish` 发布新修订。加上 `--stay` 可在发布后继续编辑。没有比赛时运行 `/cc admin reload --confirm` 重载配置。修改数据库、Redis 或跨服连接后需要重启。

用 `/cc admin world border` [调整世界大小](docs/03-operations/01-configuration-reference.md#world-game-tuning)。把世界游戏移到 Folia 时，先[准备 Redis、代理和 World Worker](docs/01-getting-started/02-world-remote-architecture.md)，再修改执行模式并重启 Core。升级 Paper 大版本前，先运行 `/cc map upgrade-world --all --dry-run`，再按[世界升级步骤](docs/03-operations/01-deployment-and-migration.md#upgrade-paper-worlds)处理。

### 接入 cc-web

Core 和 cc-web 各用各的数据库，两边通过带签名的 HTTP 接口交换名册、成绩和排行榜。接入时要准备三把互不相同的随机密钥，每把至少 32 个 UTF-8 字节。

| 密钥 | 填在哪里 | 用途 |
| --- | --- | --- |
| AUTH | AuthProxy 和 AuthBridge 的 `api.hmac-secret` | 账号同步和进服检查。启用代理转发凭据时，World Worker 也要填写 |
| CORE | Core 的 `leaderboard-sync.hmac-secret` | 同步参赛阵容、上报成绩和日常榜，申请测试名额 |
| BOT | Bot 主机的环境变量 `CC_BOT_HMAC_SECRET` | 正式 Bot 和测试账号登录 |

具体填写方法见 [签名密钥](docs/03-operations/01-configuration-reference.md#signing-keys)，认证插件的安装步骤见 [可选认证组件部署](docs/01-getting-started/01-auth-deployment.md)，Bot 主机的部署方法见 [主机部署](harness/protocol-client/README.md#host-setup)。

## 接下来看什么

| 你的角色 | 推荐阅读 |
| --- | --- |
| 赛事组织者 | [比赛启动指南](docs/02-games/02-game-start.md)、[命令参考](docs/03-reference/01-commands.md)、[积分、观战与展示](docs/02-games/05-presentation.md) |
| 地图作者 | [地图编辑与发布](docs/02-games/03-map-editing.md)、[游戏指南](docs/02-games/01-games.md) |
| 服务器管理员 | [配置参考](docs/03-operations/01-configuration-reference.md)、[部署、世界升级与回滚](docs/03-operations/01-deployment-and-migration.md) |
| 开发者 | [架构总览与开发指南](docs/04-development/01-development.md)、[开发规范与约束](docs/04-development/11-engineering-constraints-and-standards.md)、[测试体系](docs/04-development/02-testing.md) |

全部文档都收录在 [文档索引](docs/README.md) 里。提交代码前，请对照 [合并前的评审清单](docs/04-development/08-data-and-delivery.md#merge-checklist)，写清楚解决了什么问题、影响哪些模块、做过哪些验证，以及还有什么没有覆盖到。

## 许可证与致谢

本项目使用 [MIT License](LICENSE)。宾果飞速的任务机制和部分图标参考了 [MineBingo](https://gitee.com/chancelethay/minebingo)，全部任务图片的出处和版权说明见 [SOURCES.md](core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)。
