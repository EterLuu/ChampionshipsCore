# ChampionshipsCore

ChampionshipsCore 是一套用来举办 Minecraft 团队锦标赛的服务端插件，内置 23 个游戏项目。它负责开赛、计分、观战、地图制作和正式赛程，也可以当作平时的小游戏大厅，让玩家自由排队。

最小的部署只需要一台 Paper 服务器和一个数据库。比赛规模变大后，可以再接入独立的世界服、统一账号认证和办赛网站 cc-web，这些都是可选的。

## 主要功能

- **三种玩法入口**：管理员可以手动开一局来试赛；正式赛支持投票选图、多轮计分和最终对决；自由游玩（DAILY）让玩家自己排队，战绩单独记录，不影响正式排名。
- **地图工作室**：在游戏里用 `/cc map` 建图、采点、校验和发布。每次发布都会生成一个新修订，出问题可以退回上一版。
- **观战与断线重连**：观众看得到场上所有人，选手看不到观众。选手掉线后重连，会回到本轮原来的状态，不会因此复活或跳过冷却。
- **Bot 参赛与自动化测试**：正式赛可以加入纯 Bot 队伍。仓库还带了一个 [协议客户端](harness/protocol-client/README.md)，能用 64 个真实连接跑完整场比赛来做回归测试。

常规正式赛地图按 16 队、每队 4 人（64 席）的规模设计和验收。

## 选择部署方式

| 部署方式 | 需要的服务 | 适合的场景 |
| --- | --- | --- |
| 单服 | 一台 Paper 和一个数据库 | 试用、排练和中小型活动。全部 23 个游戏都能在这台服务器上运行 |
| 加上世界服 | 再加 Redis、BungeeCord 代理和一台 Folia | 宾果飞速和速通猎人需要不断生成新世界，把它们移到 Folia 上可以减轻主服压力 |
| 加上账号与办赛网站 | 再加 cc-web 和两个认证插件 | 需要网页报名、账号审核、阵容确认和成绩发布 |

宾果飞速和速通猎人使用动态生成的世界，其余 21 个游戏使用地图工作室制作的地图。速通猎人只在自由游玩模式开放。

仓库里一共有四个可以部署的插件：

| 插件 | 安装位置 | 作用 |
| --- | --- | --- |
| Core | Paper 主服 | 名册、赛程、计分、观战和地图编辑，所有部署都需要它 |
| World Worker | 独立的 Folia 服务器 | 运行宾果飞速和速通猎人，两款游戏可以同时各开一场 |
| AuthBridge | 安装了 Core 和 AuthMe 的 Paper | 把网站上的账号同步到 AuthMe |
| AuthProxy | BungeeCord 代理 | 在玩家进服前检查账号资格，并提供统一的 UUID |

## 运行环境

| 组件 | 版本 |
| --- | --- |
| Java | 25，构建和运行都需要 |
| 服务端 | Paper 26.3，编译使用的 API 为 `26.3.build.171-beta` |
| 数据库 | MariaDB（默认）、MySQL、PostgreSQL 18 或 SQLite |
| 前置插件 | PacketEvents 2.14.0、PlaceholderAPI 2.12.3、FastAsyncWorldEdit 2.16.3 |
| 构建工具 | Maven，依赖版本和仓库地址都写在 `pom.xml` 里 |

Core 不能直接放进 Folia，Folia 上要安装的是 [World Worker](world/world-worker/README.md)，对应版本为 Folia 26.3 build 5。底层发包统一由 PacketEvents 处理，不需要安装 ProtocolLib。FastAsyncWorldEdit 的 Bukkit 端和 Core API 要保持同一版本。

## 快速开始

下面的步骤会搭好一台单服，并跑完第一场试赛。

1. 在仓库根目录构建 Core：

   ```bash
   mvn -B -ntp -pl core/core-plugin -am clean package
   ```

   把 `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` 和三个前置插件放进 Paper 的 `plugins/` 目录。

2. 启动一次服务器，等 `plugins/ChampionshipsCore/` 生成默认配置后停服。打开其中的 `config.yml`，填写数据库连接、大厅位置和身份模式。本地试用把数据库类型设为 `SQLITE` 最省事；使用网络数据库时要先建好库，并允许账号修改表结构。各字段的含义见 [配置参考](docs/03-operations/01-configuration-reference.md)。

3. 再次启动，看一遍控制台日志，确认前置插件、数据库和内置资源都加载成功。给管理员授予 `cc.admin` 权限，给普通玩家授予 `cc.player` 权限。进服后运行 `/cc team` 和 `/cc map`，两条命令都有响应就说明基本功能正常。

4. 准备一张地图。仓库只提供配置模板，不带比赛场地，所以需要在 [地图工作室](docs/02-games/03-map-editing.md) 里建图、采点、校验，然后发布。

5. 建好测试队伍，运行 `/cc game start <游戏> <地图> all` 试跑一局。重点看出生点、规则介绍、结算、返回大厅，以及结束后场地能不能再次使用。

地图要用于正式赛之前，再按 [比赛启动验证](docs/05-validation/01-game-start-validation.md) 做一次满编检查。小队伍试跑没有问题，不代表 64 人也坐得下。

## 构建与部署

在仓库根目录运行完整构建和单元测试，CI 用的也是这条命令：

```bash
mvn -B clean package
```

构建完成后会得到以下插件，文件名里的版本号以当前 `pom.xml` 为准：

| 插件 | 构建产物 | 首次安装目录 |
| --- | --- | --- |
| Core | `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` | Paper 的 `plugins/` |
| World Worker | `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar` | Folia 的 `plugins/` |
| AuthBridge | `auth/auth-bridge/target/championships-auth-bridge-2.0.0-SNAPSHOT.jar` | Paper 的 `plugins/` |
| AuthProxy | `auth/auth-proxy/target/championships-auth-proxy-2.0.0-SNAPSHOT.jar` | BungeeCord 的 `plugins/` |

其他模块会自动打包进这几个插件，不用单独安装。[LoadTest](world/world-loadtest/README.md) 是压测工具，只能装在可以随时清空的测试服上。

### 插件升级

升级前先暂停玩家进入，等比赛、地图编辑和跨服返回全部结束。**每重启一台服务器之前，都要重新确认三处在线人数全部为 0**：在主服和世界服执行 `list`，在代理服执行 `glist`。有一处查不到结果，或者还有人在线，就先停下来找原因。

需要更新多台时，按代理服、世界服、主服的顺序进行，没有改动的可以跳过：

| 服务器 | 新文件放在哪里 | 重启后检查什么 |
| --- | --- | --- |
| BungeeCord | 直接替换 `plugins/` 里的同名文件 | `proxy.log.0` 显示 AuthProxy 已启用，端口监听成功 |
| Folia | 放进 `plugins/update/` | 更新文件已被取走，两个游戏槽位都输出就绪日志 |
| Paper | 放进 `plugins/update/` | 更新文件已被取走，配置、数据库、正式地图和跨服返回都正常 |

放置文件时注意三点：

- 新文件名要和已安装的文件名完全一致，包括大小写和版本号，否则更新可能不生效，或者留下两个版本。
- 不要覆盖、移动或删除 Paper 和 Folia 上正在运行的插件文件，也不要在插件目录里存放备份。
- Core 和 World Worker 共用通信协议和部分规则。改动涉及这些共享内容时，两边要用同一次构建的产物一起更新。

只改了文档或检查脚本时，不需要重新打包和重启。完整的检查清单见 [三服滚动升级](docs/03-operations/01-deployment-and-migration.md#三服滚动升级)。

## 配置与日常维护

Core 的所有文件都在 `plugins/ChampionshipsCore/` 下：

| 位置 | 内容 |
| --- | --- |
| `config.yml` | 数据库、身份模式、大厅位置、队伍人数、轮次权重、Redis 和跨服设置 |
| `config/games.yml` | 每个游戏的开关、正式地图池、自由游玩人数、玩法参数和分值 |
| `config/rules.yml` | 游戏规则介绍、赛程公告、倒计时和投票时长 |
| `config/message.yml` | 主题颜色、游戏名称与图标、提示文字和日志文字 |
| `config/gui.yml` | 菜单布局和按钮样式 |
| `config/scoreboards.yml` | 大厅、投票、地图编辑和各游戏的侧栏 |
| `games/` | 宾果题库、建筑蓝图和教学场地等共用素材 |
| `templates/` | 地图的草稿和已发布修订 |
| `state/`、`logs/` | 运行状态、赛事导出文件和日志，升级和迁移时要保留 |

常见的维护操作如下：

| 想做的事 | 怎么做 |
| --- | --- |
| 修改玩法参数或分值 | 编辑 `config/games.yml` 中对应游戏的条目，键名见 [游戏指南](docs/02-games/01-games.md) 的第三列 |
| 修改游戏名称、颜色或图标 | 编辑 `config/message.yml` 的 `catalog.games`，菜单、投票和战绩页会一起更新 |
| 修改地图 | 用 `/cc map` 打开工作室。`/cc map save` 保存草稿，`/cc map publish` 发布新修订，加上 `--stay` 可以在发布后继续编辑 |
| 让配置生效 | 在没有比赛的时候执行 `/cc admin reload --confirm`。数据库、Redis 和跨服连接的改动需要重启 |
| 调整宾果或速通猎人的世界大小 | 执行 `/cc admin world border`，用法见 [世界游戏执行与调参](docs/03-operations/01-configuration-reference.md#世界游戏执行与调参) |
| 把世界游戏移到 Folia | 按 [跨服架构](docs/01-getting-started/02-world-remote-architecture.md) 准备好 Redis、代理和 World Worker，再修改执行模式并重启 Core |
| 升级 Paper 大版本 | 先用 `/cc map upgrade-world --all --dry-run` 检查已有地图，再按 [升级 Paper 世界](docs/03-operations/01-deployment-and-migration.md#升级-paper-世界) 处理 |

已发布的地图目录是只读的，不要直接改里面的文件。

### 接入 cc-web

Core 和 cc-web 各用各的数据库，两边通过带签名的 HTTP 接口交换名册、成绩和排行榜。接入时要准备三把互不相同的随机密钥，每把至少 32 个 UTF-8 字节：

| 密钥 | 填在哪里 | 用途 |
| --- | --- | --- |
| AUTH | AuthProxy 和 AuthBridge 的 `api.hmac-secret` | 账号同步和进服检查。启用代理转发凭据时，World Worker 也要填写 |
| CORE | Core 的 `leaderboard-sync.hmac-secret` | 同步参赛阵容、上报成绩和日常榜，申请测试名额 |
| BOT | Bot 主机的环境变量 `CC_BOT_HMAC_SECRET` | 正式 Bot 和测试账号登录 |

具体填写方法见 [签名密钥](docs/03-operations/01-configuration-reference.md#签名密钥)，认证插件的安装步骤见 [可选认证组件部署](docs/01-getting-started/01-auth-deployment.md)，Bot 主机的部署方法见 [主机部署](harness/protocol-client/README.md#主机部署)。

## 接下来看什么

| 你的角色 | 推荐阅读 |
| --- | --- |
| 赛事组织者 | [比赛启动指南](docs/02-games/02-game-start.md)、[命令参考](docs/03-reference/01-commands.md)、[积分、观战与展示](docs/02-games/05-presentation.md) |
| 地图作者 | [地图编辑与发布](docs/02-games/03-map-editing.md)、[游戏指南](docs/02-games/01-games.md) |
| 服务器管理员 | [配置参考](docs/03-operations/01-configuration-reference.md)、[部署、世界升级与回滚](docs/03-operations/01-deployment-and-migration.md) |
| 开发者 | [架构总览与开发指南](docs/04-development/01-development.md)、[开发规范与约束](docs/04-development/11-engineering-constraints-and-standards.md)、[测试体系](docs/04-development/02-testing.md) |

全部文档都收录在 [文档索引](docs/README.md) 里。提交代码前，请对照 [合并前的评审清单](docs/04-development/08-data-and-delivery.md#合并前的评审清单)，写清楚解决了什么问题、影响哪些模块、做过哪些验证，以及还有什么没有覆盖到。

## 许可证与致谢

本项目使用 [MIT License](LICENSE)。宾果飞速的任务机制和部分图标参考了 [MineBingo](https://gitee.com/chancelethay/minebingo)，全部任务图片的出处和版权说明见 [SOURCES.md](core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)。
