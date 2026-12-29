# 命令参考

本文档列出 ChampionshipsCore 全部玩家命令、队伍管理命令、管理员命令、Map Studio 命令和正式赛事命令。语法中 `<参数>` 为必填，`[参数]` 为可选；输入到任意中间子命令时会自动列出该节点下的用法帮助。

## 权限说明

持有 `cc.admin` 的管理员自动具备玩家命令权限：

| 权限节点 | 用途 |
| --- | --- |
| `cc.player` | `/cc spawn`、`vote`、`spectate`、`rank`、`play`、`party` 等常规玩家功能 |
| `cc.admin` | 队伍、单局、正式赛、Map Studio、世界管理、禁言与裁判操作（含全部玩家功能） |
| `cc.test` | 管理员手工准备常驻 Bot 测试队伍（`/cc team test`），`cc.admin` 可用 |
| `cc.test.automation` | 自动化测试会话、租约、运行与 `--json` 控制入口（不随 `cc.admin` 继承，控制台也需显式校验） |
| `cc.refuge` | 开启严格观战规则时，允许参赛队员以裁判/替补身份观战 |

Core 和 Worker 的 `test.enabled` 默认均为 `false`，任何权限节点和 OP 都不能绕过该开关。

## 常见命令约定

- `<队伍>` 使用建队时的内部名称（或 `#ID`），多数名称区分大小写，推荐统一用小写英文、数字和下划线；含空格的参数用英文双引号包裹。
- 涉及位置、朝向或 WorldEdit 选区的命令必须在游戏内执行。
- 地图内容修改一律走 `/cc map edit` 和草稿发布，不要手工改发布目录；专用批量扩容只在控制台执行 `cc admin map-upgrade`；世界格式升级先执行 `/cc map upgrade-world --all --dry-run`。
- 正式 Bot 进程通过 `bot` 上的 [cc-botctl](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor) 管理，不要在正式赛期间执行测试名册重置。

## 玩家与通用命令

| 命令 | 说明 |
| --- | --- |
| `/cc spawn` | 传送回大厅 `lobby.location` |
| `/cc vote [配置名称]` | 打开投票菜单，或直接为指定游戏投票（取 [游戏指南](../02-games/01-games.md) 第三列配置名，不区分大小写，仅限当前 [投票池](../02-games/05-presentation.md#投票与计分) 内可投项目） |
| `/cc spectate <游戏> <场地> [实例]` | 观战指定游戏（Tab 补全自动隐藏全局关闭的游戏；TNT 飞跃和激光乱斗可在菜单继续选分区） |
| `/cc spectate leave` | 退出观战返回大厅（支持远程 Bingo，不允许参赛选手借此退赛） |
| `/cc rank playerboard` / `/cc rank teamboard` | 查看个人前 10 名 / 队伍总积分榜 |
| `/cc rank info` / `/cc rank recap` | 查看动态归一化权重 / 重看最近一次结算和总榜 |
| `/cc play [join <game>\|leave\|leaderboard]` | 打开自由游玩菜单；`join` 按命令名排队，`leave` 退出日常匹配、对局或观战，`leaderboard` 打开日常榜 |
| `/cc party <invite\|accept\|leave\|disband\|info> [玩家]` | 管理自由游玩内存同行小队 |
| `/cc daily <leave\|stats> [游戏]` | 兼容命令：退出日常局或查看个人统计 |

## 队伍与成员管理

游戏内持有 `cc.admin` 的管理员可直接输入 `/cc team` 打开图形界面，支持建队、删队、查在线状态、增删在线/离线成员、批量传送和“快速调队”（选在线玩家跨队原子迁移）。命令行同样适用于控制台和自动化脚本：

### 创建队伍与管理成员

```text
/cc team add <内部队伍名> <颜色名> <聊天颜色代码>
/cc team member add <队伍名> <玩家名>
/cc team member delete <队伍名> <玩家名>
```

示例：

```text
/cc team add red_rabbits red #ff5555
/cc team member add red_rabbits Steve
```

颜色名支持 Minecraft 16 种标准羊毛色：`white`、`orange`、`magenta`、`light_blue`、`yellow`、`lime`、`pink`、`gray`、`light_gray`、`cyan`、`purple`、`blue`、`brown`、`green`、`red`、`black`。队名和颜色名应保持唯一，数据库 ID 自动生成。

每名玩家只能加入一支队伍（受 `team.max-members` 限制）。离线加队时，`OFFLINE` 模式按 `OfflinePlayer:<玩家名>` 计算 UUID，`PROFILE_UUID` 模式请求 `identity.profile-api-base-url` 档案接口（查询失败或冲突直接拒绝，绝不回退离线 UUID，详见 [UUID 契约](../04-development/04-player-uuid-contract.md)）。

正式赛从受理到释放全程锁定受保护队伍与成员，不能删队、换人或转队。

### 测试队伍重建与查询

常驻 Bot 全部上线后，可执行 `/cc team test --confirm` 将 `autobot00`–`autobot63` 重建为 16 支 4 人测试队（`test01`–`test16`，会替换当前正式队伍并清空旧积分，仅在隔离测试环境且无正式赛占用时使用）。

| 命令 | 说明 |
| --- | --- |
| `/cc team list` | 列出全部正式队伍 |
| `/cc team info <队伍名>` | 查看该队成员列表 |
| `/cc team tphere <队伍名\|all>` | 将指定或全部队伍传送到管理员所在位置 |
| `/cc team delete <队伍名>` | 删除队伍及其成员关系 |

## 管理员操作

### 比赛启动命令

速通猎人仅通过 [自由游玩](../02-games/04-daily-mode.md#速通猎人日常局) 启动，其余 22 项游戏均使用统一入口（详见 [比赛启动指南](../02-games/02-game-start.md)）：

```text
/cc game start <游戏> <地图|auto> [all|队伍...] [--arena auto|all|编号]
/cc event start <游戏> [地图|auto] [all|队伍...] [--arena auto|all|编号]
```

`--arena` 编号从 1 开始：独立副本类游戏选副本，单实例多分区类游戏选物理区（`auto` 按本轮队数自动缩放，`all` 强制全选并校验，逗号列表按输入顺序启用）。

### 常用管理、投票池、世界与测试命令

| 命令 | 说明 |
| --- | --- |
| `/cc game stop <游戏> <场地> <实例> --confirm` | 精确结束单个运行实例（本地填副本号，远程填比赛 UUID 前 8 位；已开赛按进度结算，未开赛无分撤回） |
| `/cc game test single start <游戏> <地图> [profile] [difficulty] [remix]` | 创建单局测试会话（Bingo 可选难度和奇遇，其余游戏忽略变体参数） |
| `/cc game test event start <event-profile> [difficulty] [remix]` | 按测试赛程 YAML 创建多轮测试会话（命令行难度/奇遇会覆盖全部轮次） |
| `/cc game test lease <signed-token\|web>` | 登记单个签名租约，或用 CORE 密钥向 cc-web 批量补签缺席测试 Bot 租约 |
| `/cc game test status` / `/cc game test run` | 查看测试会话绑定状态 / 核对全员就绪后开赛 |
| `/cc game test --json <操作>` | 自动化控制端专用 JSON 协议入口，详见 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议) |
| `/cc game test join <1-16>` / `/cc game test leave` | 准备阶段让管理员替补进指定测试队 / 归还测试席位 |
| `/cc game test spectate [leave]` | 通过统一 `SpectatorManager` 观战运行中的测试赛（不占 64 席） |
| `/cc game test stop --confirm` | 撤销租约、停止所持比赛，等待场地恢复和远程交还后清理临时队与身份 |
| `/cc admin world border <bingo\|minehunt> <主世界直径> [下界直径] [末地直径] [主世界预热半径] [下界预热半径] [末地预热半径]` | 设置并保存世界游戏的三维度边界与预生成半径，见 [世界游戏调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参) |
| `/cc admin reload minehunt` | 仅重载速通猎人三维度边界与预热半径（不影响进行中比赛） |
| `/cc admin reload --confirm` | 空闲时增量重载配置并停止活动赛程（数据库连接、Redis、远端模式与部分并发数变更仍需重启，见 [热重载](../04-development/07-match-lifecycle.md#热重载与卸载)） |
| `/cc admin map-upgrade <目标> [--status\|--audit]` | 控制台专用批量扩容命令（`--status` 查状态，`--audit` 演练刷盘复验，无标志发布），见 [正式赛九图扩容](../02-games/03-map-editing.md#正式赛九图扩容) |
| `/cc admin set-max-player <数量>` | 调整服务器最大人数上限 |
| `/cc admin mute\|tempmute\|unmute <玩家> [时长] [原因...]` | 永久/限时（如 `30m`、`2h`、`1d`、`1h30m`）或解除公共聊天禁言（持久化在 `cc_public_chat_mutes`，跨重启与跨服生效，不影响 `/teammsg`） |
| `/cc admin sudo <队伍名\|all> <命令...>` | 让指定或全部在线参赛者执行命令 |
| `/cc admin teleport <gameplayers\|spectators>` | 将全部在赛选手或全部观众传送到管理员当前位置 |
| `/cc admin vote start` / `/cc admin vote end` | 按配置时长开启正式投票 / 提前截止并公布结果 |
| `/cc admin vote pool [list\|set\|add\|remove\|sync\|all]` | 查看或调整正式投票池：`set/add/remove` 按输入顺序定制计分池（至少留 1 项），`sync` 从当前未归档赛事恢复，`all` 持续开放全部全局启用计分项目 |
| `/cc admin world list\|create\|rename\|delete\|teleport\|unload` | 管理独立世界（`delete` 须加 `confirm` 且拒绝大厅、托管世界及被地图引用的世界；`/cc world tp` 为传送别名） |
| `/cc admin visibility [玩家]` | 查看玩家当前实体显隐与离场状态 |
| `/cc switch <championship\|daily>` | 在正式赛与自由游玩大厅模式间切换 |

测试身份状态保存在 `plugins/ChampionshipsCore/state/test/lease-nonces.tsv`（已消费 nonce）和 `identity-reservations.tsv`（测试身份预留），重启与停会均保留。

## Map Studio

以下全部命令要求 `cc.admin`，游戏参数填命令名，地图填注册名（完整界面交互见 [Map Studio 指南](../02-games/03-map-editing.md)）：

| 命令 | 执行者 | 说明 |
| --- | --- | --- |
| `/cc map` | 玩家 | 打开 Studio Hub；编辑中则重新打开四页检查器 |
| `/cc map edit <游戏> [地图]` | 玩家 | 打开该游戏地图列表或直接进入编辑（优先恢复草稿） |
| `/cc map create <游戏> <地图> [--clone <源地图> \| --from-world <世界目录>]` | 玩家或控制台 | 新建空白图（自动建 5×1×5 起始平台）、克隆已有图或从未加载维度复制地形 |
| `/cc map save`（或 `/cc map draft save`） | 编辑者 | 保存当前草稿并继续编辑 |
| `/cc map publish [--stay]` | 编辑者 | 自动同步生成副本、校验通过后发布新修订（默认退出，加 `--stay` 留场） |
| `/cc map exit` / `/cc map tool` | 编辑者 | 保存草稿退出并恢复状态 / 补发指南针与沙盒木斧 |
| `/cc map discard [游戏] [地图]` | 编辑者或控制台 | 丢弃修改并删除本地草稿（支持 `draft discard`，不能抢他人编辑锁） |
| `/cc map upgrade-world <游戏> <地图> [--dry-run]` | 玩家或控制台 | 检查或离线升级单图区块格式并发布新修订（`--dry-run` 放末尾） |
| `/cc map upgrade-world --all [--dry-run]` | 玩家或控制台 | 串行检查或升级全部已发布本地模板（含教学图），见 [升级 Paper 世界](../03-operations/01-deployment-and-migration.md#升级-paper-世界) |
| `/cc map rollback <游戏> <地图>` | 玩家或控制台 | 无人编辑时交换当前修订与上一修订（保留独立草稿） |
| `/cc map import <游戏> <地图> <世界目录>` | 玩家或控制台 | 复制未加载且空闲维度到新图或无人编辑的已有图草稿（覆盖草稿地形） |
| `/cc map rename <游戏> <旧名> <新名>` | 玩家或控制台 | 按 [地图重命名契约](../04-development/05-world-templates-and-virtualization.md#地图重命名契约) 迁移模板、配置和数据库历史 |

匹配赛建蓝图子命令（`/cc map blueprints` 与 `/cc map blueprint` 等价）：

| 命令 | 说明 |
| --- | --- |
| `/cc map blueprints create <蓝图名> [星级]` | 用 WorldEdit 选区导出蓝图（省略星级自动评定，可填 1–5） |
| `/cc map blueprints audit <蓝图名\|all> [地图] [页码]` | 校验材料覆盖并写入 `state/audits/buildmart/latest.json`（每页 10 项） |
| `/cc map blueprints preview <蓝图名\|all> [地图] [页码]` | 仅向执行者展示蓝图校验摘要 |

## 比赛流程

### 手动测试赛

1. 确认队伍名册和地图发布版就绪、副本空闲且无冲突占用。
2. 执行 `/cc game start ...` 开局，观众通过 `/cc spectate` 入场观战。
3. 如需中途精确终止某副本，执行 `/cc game stop <游戏> <场地> <实例> --confirm`（World Worker 控制台可执行 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm`）。

### 正式赛事建议流程

在 Core 的 `config.yml` 配置 `leaderboard-sync.base-url` 和 CORE 域密钥 `leaderboard-sync.hmac-secret`（客户端 ID 固定 `cc-core`；受信任内网用非回环 HTTP 时需设 `leaderboard-sync.allow-insecure-private-http: true`）：

1. 在 cc-web 完成队伍分队、阵容确认并生成导入链接（路径 `/api/internal/championships/team-import/<令牌>` 或 40–80 位令牌）。
2. 执行 `/cc event teams import <链接或令牌> --confirm` 导入阵容和投票池：切换新赛事 ID 会在同一事务内使旧积分失效并重建队伍；同届重复导入或赛中执行 `/cc event sync` 只更新名单和投票池，保留已有积分和轮次进度。
3. 每轮用 `/cc admin vote start` 和 `/cc admin vote end` 投票决定项目，再用 `/cc event start <游戏>` 启动正式赛程（未导入赛事时可直接用本服现有队伍；已导入赛事时即使不在投票池的项目也能开赛，仅提醒导出前去网页补全池）。
4. 全部项目完赛且无赛程运行后，执行 `/cc event export [冠军队伍]` 导出 JSON 到 `plugins/ChampionshipsCore/state/exports/<赛事标识>-results.json`：不传冠军仅生成本地预览；传冠军且配置了签名凭据会自动上传并在成功后归档（失败时本地文件保留，可安全重试）。

正式赛结算时会为开赛或结算时在线但未得分的参赛队员写入 0 分参赛记录，保证导出文件中的 `players` 完整反映实际出场人员（`teams` 汇总全队含换下队员的得分，`games` 按实际启动顺序编号 1..n 且不含决赛）。

## 正式赛事命令

| 命令 | 说明 |
| --- | --- |
| `/cc event teams import <链接或令牌> --confirm` | 导入 cc-web 已确认阵容、轮次倍率和投票池（新届清旧分建队，同届保分更新） |
| `/cc event sync` | 赛程空闲时通过 HMAC 同步当前未归档赛事最新名单、替补和投票池 |
| `/cc event start <游戏> [地图\|auto] [all\|队伍...] [--arena auto\|all\|编号]` | 启动正式赛程（同项目进行中再次执行则紧急停止） |
| `/cc event export [冠军队伍]` | 导出整届加权成绩 JSON；指定冠军且有凭据时自动上传并归档 |
| `/cc finale dragoneggcarnival\|sulfursoccer start <场地> [队伍1 队伍2]` | 启动龙蛋狂欢或硫方足球决赛（省略队伍取总榜前二） |
| `/cc finale dodgebolt start <场地> [队伍1 队伍2] [--force]` | 启动躲避箭决赛（`--force` 仅用在线子阵容，双方至少各 1 人） |
| `/cc finale <游戏> cancel` | 取消决赛准备或中止进行中的决赛 |
| `/cc event stop <游戏>` | 停止目标正式赛（已开赛走结算，未开赛中止，不影响手动/日常局） |
| `/cc event reset --confirm` | 空闲时重置正式赛程轮次与顺序（旧分保留在库中，不再计入新榜） |
| `/cc event undo --confirm` | 停止最近一次正式登记的比赛并撤销该次登记下的全部轮次成绩 |
