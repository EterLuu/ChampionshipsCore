# ChampionshipsCore

ChampionshipsCore 是用于 Minecraft 团队锦标赛的 Paper 插件，统一管理队伍、地图、赛程、计分和观战。它支持管理员手动开局、正式多轮赛事与自助自由游玩，可将 Bingo 和速通猎人交给独立 Folia Worker 并发执行。

开发者可从[世界游戏包结构](docs/04-development/01-development.md#世界游戏包结构)定位跨服协议、DAILY、Worker 与共享玩法实现。

## 目录

- [主要功能](#主要功能)
- [运行要求](#运行要求)
- [快速开始](#快速开始)
- [构建与安装](#构建与安装)
- [配置](#配置)
- [文档](#文档)
- [参与开发与许可证](#参与开发与许可证)

## 主要功能

- 22 个游戏项目，包含速通猎人、Bingo、BuildMart、Crafting Feast、跑酷、团队对抗和最终决赛；完整列表见 [游戏指南](docs/02-games/01-games.md)。
- CC 2.0 将常驻 `ArenaSlot` 与每局新建的 `MatchSession` 组合，`EventScope` 随阶段或会话退出清理订阅。详见[游戏架构矩阵](docs/04-development/06-game-integration.md#二十二项游戏场地与会话架构矩阵)。
- 队伍少于 16 支时，四种网格玩法默认按本轮队数和可用区数[自动缩放分区](docs/02-games/02-game-start.md#选图与场地编号)。四区可用时，8 队开两区，12 队开三区。
- 20 个游戏使用[版本化地图模板](docs/04-development/05-world-templates-and-virtualization.md)，编辑、发布与比赛世界隔离，多轮地图可在同一世界切换。
- 队伍管理、投票、多轮赛程与排行榜。四种数据库共用积分预写日志和幂等重放机制。
- 统一观战保护、玩家实体显隐、完整 Tab 列表和可配置侧栏。
- `DAILY` 自由游玩：匹配队列、同行小队和独立战绩。
- 可选的 Redis 跨服同步、远程世界游戏与身份认证连接器。
- 独立测试会话、64 Bot Harness、resident 长驻和多轮 Test Event，详见 [无人测试设计](docs/06-unattended-testing/01-game-test-research.md)。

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

以下步骤从单服 Core 开始。仓库提供配置模板，需要自行准备游戏地图并通过编辑器发布。

1. 准备符合上述要求的 Paper 服务端和数据库。以数据库管理员身份执行以下 SQL，将示例密码替换为实际密码；示例适用于数据库与 Core 在同一主机的部署：

   ```sql
   CREATE DATABASE championships CHARACTER SET utf8mb4;
   CREATE USER 'championships'@'localhost' IDENTIFIED BY 'CHANGE_ME';
   GRANT ALL PRIVILEGES ON championships.* TO 'championships'@'localhost';
   ```

2. 从仓库根目录构建 Core 及依赖：

   ```bash
   mvn -B -ntp -pl core/core-plugin -am clean package
   ```

3. 首次安装时，将 `core/core-plugin/target/ChampionshipsCore-2.0.0-SNAPSHOT.jar` 与上表列出的三个必需插件放入服务端 `plugins/`，启动一次生成配置，再停止服务端。
4. 编辑 `plugins/ChampionshipsCore/config.yml`，填写数据库凭据、身份模式和大厅位置。下方配置是需要合并到生成文件中的示例，保留其他生成项：

   ```yaml
   database:
     type: MARIADB
     address: 127.0.0.1
     port: 3306
     name: championships
     username: championships
     password: CHANGE_ME
   identity:
     mode: OFFLINE
   world-games:
     worker-id: world-1
     worker-server: world
     bingo:
       execution-mode: LOCAL
     minehunt:
       execution-mode: LOCAL
   lobby:
     location:
       world: world
       x: 0.5
       y: 80.0
       z: 0.5
       yaw: 0.0
       pitch: 0.0
   ```

   `database.type` 可填 `MARIADB`、`MYSQL`、`POSTGRESQL`（别名 `POSTGRES`）或 `SQLITE`。切换数据库前另行迁移历史数据，修改数据库配置后重启 Core。

   - PostgreSQL 通常使用 `port: 5432`。预先创建 `schema`（默认 `public`），名称仅含 ASCII 字母、数字和下划线，以字母或下划线开头，最多 63 个字符。
   - SQLite 使用 `sqlite-file: state/championships.db`，相对路径从插件数据目录开始，也支持绝对路径。父目录自动创建。SQLite 使用单连接和 WAL，适合单个 Core 实例的本地磁盘。多节点共享数据请使用数据库服务器。
   - 网络数据库的 `connect-timeout-seconds` 和 `socket-timeout-seconds` 默认分别为 20 和 30，最小为 1。`ssl-mode` 的可选值 为 `disable`、`prefer`、`require`、`verify-ca`、`verify-full`。默认值为 `disable`，请明确指定模式。远程连接建议使用 `verify-full`。可用 `ssl-root-cert` 指定 PostgreSQL 或 MariaDB 的 CA 文件路径，MySQL 使用 PKCS12 信任库路径。

   Core 的数据库独立于 cc-web。跨主机部署只配置 [赛事同步](docs/03-reference/01-commands.md#正式赛事建议流程)的 HTTPS 地址和 HMAC 凭据，不需要访问网页端数据库。

   大厅世界必须已加载，坐标应是实际安全落点。`OFFLINE` 仅用于离线登录链路；正版服应使用 `PROFILE_UUID` 并设置 `identity.profile-api-base-url: https://api.mojang.com`。代理或自建档案服务须遵守 [UUID 契约](docs/04-development/04-player-uuid-contract.md)。

5. 再次启动，核对 `[Bootstrap] 启动 | 加载完成` 及依赖、数据库和跨服服务状态。数据库连接成功后插件自动创建表。拥有 `cc.admin` 权限的玩家执行 `/cc team`，能打开队伍管理菜单即可检查基础加载；普通玩家需授予 `cc.player`。
6. 创建队伍并添加已上线的玩家，执行 `/cc map` 打开 [CC 2.0 Map Studio](docs/02-games/03-map-editing.md)。选择 20 项可编辑游戏之一，也可用 `/cc map create <游戏> <地图>` 新建或 `/cc map edit <游戏> <地图>` 直达。设置点位，核对参数和副本，校验后用 `/cc map publish` 发布。
7. 退出编辑后，用 `/cc game start <游戏> <地图> <队伍...>` 测试一局。核对局内结果、退场和场地恢复，正式榜应保持不变。
8. 需要验证正式积分时，在隔离环境选用普通计分项目，执行 `/cc event start <游戏> <地图> <队伍...>`。等待赛程结束与写入完成，用 `/cc rank playerboard` 和 `/cc rank teamboard` 核对增量。选择语义见[比赛启动指南](docs/02-games/02-game-start.md)。

若只想运行速通猎人，可跳过手动建队与发布地图，执行 `/cc switch daily` 后由至少两名玩家通过 `/cc play` 排队。详见[自由游玩](docs/02-games/04-daily-mode.md#速通猎人日常局)。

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

构建并测试受影响的模块。共享协议或玩家可见行为改变时，Core 与 Worker 使用配套构建。配置按模板增量调整，保留自定义值。

| 平台 | 插件 | 更新方式 |
| --- | --- | --- |
| Paper | Core、AuthBridge | 将同名 JAR 放入 `plugins/update/` |
| Folia | World Worker | 将同名 JAR 放入 `plugins/update/` |
| BungeeCord | AuthProxy | 直接替换 `plugins/` 根目录中已安装的 AuthProxy JAR |

Paper 和 Folia 的 `bukkit.yml` 应设置 `settings.update-folder: update`。保留这两类实例的运行 JAR 和其他插件的待更新文件。BungeeCord 不会自动应用更新目录中的插件，AuthProxy 无需暂存。

全套升级按 `cc-bingo` → `cc-core` → `cc-bungeecord` 进行，每次先核实在线人数、比赛与交还状态。详见[三服滚动升级](docs/03-operations/01-deployment-and-migration.md#三服滚动升级)。在空闲时重启受影响的实例。通过本次启动日志确认插件加载成功、服务就绪。Paper 和 Folia 还要核对暂存包是否已处理，BungeeCord 则要核对 `proxy.log.0` 中的 AuthProxy 启用记录和代理监听状态。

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

游戏配置键取[游戏指南](docs/02-games/01-games.md)第三列的 PascalCase 名称。`config/message.yml` 的 `catalog.games.<PascalCase>` 统一名称、图标与简介。MiniMessage 使用 `ThemePalette` 的语义色、`<brand>` 和 `<prefix:cc>` 等前缀。消息按用途命名，`%...%` 只展开一次。`config/gui.yml` 通过 `use:` 复用 `buttons.*`，单项覆盖只写差异。详见[展示资源](docs/04-development/09-presentation-resources.md)。

速通猎人仅在[自由游玩](docs/02-games/04-daily-mode.md#速通猎人日常局)开放。它自动生成主世界、下界和末地，无须发布地图。管理员可用 `/cc admin world border minehunt 6000 2000 4000 384 192 0` 为后续场次设置边界与预生成半径。

在 Map Studio 中，20 项本地游戏自动进入独立沙盒，直接使用局部坐标。潜行 + F 打开四页检查器，`/cc map save` 保存留场，`/cc map publish` 发布退出，追加 `--stay` 发布后继续编辑。Bingo 和速通猎人从游戏目录读取世界参数，Bingo 使用具名预设。详见[工作室命令](docs/03-reference/01-commands.md#map-studio)。

大厅和 Bingo 的位置按 `{world, x, y, z, yaw, pitch}` 顺序填写，`world` 使用 Bukkit 世界名。本地点位按 `{x, y, z, yaw, pitch}` 写入，位置与角度分别四舍五入至最多四位和两位小数。方块向量只写 `{x, y, z}`。

内置地图均使用 `<game_slug>/map.yml` v2。BuildMart 的源蓝图在 `games/buildmart/blueprints/`，编译缓存位于 `state/cache/buildmart-blueprints/`。AuthBridge、AuthProxy 和 World Worker 在各自插件目录读取 `config.yml` v2，认证插件共用五个准入消息键。

所有版本化配置、模板清单和材料清单统一使用 `dont-edit-this.version: 2`。结构变更由 `ConfigUpgrade` 按文件逐版转换并原子替换。模板的 `current-revision` 选择内容修订 `rev_<N>`，`world` 记录世界布局、区块 DataVersion 范围及 Paper 配置版本。升级 Paper 后先用 `/cc map upgrade-world --all --dry-run` 检查。世界落后时自动禁用区域硬链接，按[世界升级流程](docs/03-operations/01-deployment-and-migration.md#升级-paper-世界)发布新版。

配置变更可在空闲时执行 `/cc admin reload --confirm`；数据库连接等需要重启的变更由命令提示。JAR 更新必须重启。游戏世界、选区和地图资源配置见 [地图编辑指南](docs/02-games/03-map-editing.md)。

远程世界游戏还需 Redis、代理路由、Folia 双槽世界与双槽空闲时的监督重启流程。先阅读 [跨服架构](docs/01-getting-started/02-world-remote-architecture.md) 和 [Worker 安装说明](world/world-worker/README.md)，再按游戏切换 `world-games.bingo.execution-mode` 或 `world-games.minehunt.execution-mode` 并重启。升级旧服前按[升级与回退](docs/01-getting-started/02-world-remote-architecture.md#升级与回退)排空旧局，核对数据库迁移至 v21、语言 v2 和世界监督流程。

## 文档

[文档索引](docs/README.md) 按安装与运行、游戏与地图、参考手册、开发与契约、检查与验证、无人测试分类组织完整说明。常用入口：

- [游戏与玩法](docs/02-games/01-games.md)、[命令参考](docs/03-reference/01-commands.md)、[比赛启动](docs/02-games/02-game-start.md)
- [Map Studio 地图编辑与发布](docs/02-games/03-map-editing.md)、[自由游玩](docs/02-games/04-daily-mode.md)
- [积分、观战与展示](docs/02-games/05-presentation.md)
- [无人测试设计](docs/06-unattended-testing/01-game-test-research.md)、[测试矩阵](docs/06-unattended-testing/02-game-test-matrix.md)
- [cc-world 跨服架构](docs/01-getting-started/02-world-remote-architecture.md)、[Bingo 开发准则](docs/04-development/10-bingo-development.md)、[回归与排障](docs/05-validation/07-bingo-regression.md)、[容量验证](docs/05-validation/03-bingo-performance-validation.md)
- [开发指南](docs/04-development/01-development.md)、[游戏接入表](docs/04-development/06-game-integration.md#游戏接入表)、[比赛生命周期](docs/04-development/07-match-lifecycle.md)
- [数据一致性与交付](docs/04-development/08-data-and-delivery.md)、[界面与资源](docs/04-development/09-presentation-resources.md)、[旁观契约](docs/04-development/03-spectator-visibility-contract.md)
- [测试组织](docs/04-development/02-testing.md)、[多场并发与计分回归](docs/05-validation/06-lifecycle-regression.md)

## 参与开发与许可证

贡献前按[任务入口](docs/04-development/01-development.md#按任务选择入口)找到对应契约。提交前检查[评审清单](docs/04-development/08-data-and-delivery.md#合并前的评审清单)，说明问题、影响模块、兼容与迁移范围、验证结果和遗漏场景。共享功能需要同时检查 Core 与 Worker。

项目使用 [MIT License](LICENSE)。Bingo 任务机制与图像资源参考上游 [MineBingo](https://gitee.com/chancelethay/minebingo)；任务图像的来源记录见 [SOURCES.md](core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)。
