# 无人测试支持范围

本页定义各层证据能支持的结论。按[会话设计](01-game-test-research.md)选择身份，按[游戏矩阵](02-game-test-matrix.md)确定输入和断言。单次运行的日志、计数和失败样本保存在 `/tmp`，不得把不同版本的结果合并为当前通过记录。

## 支持的能力

| 能力 | 说明 |
| --- | --- |
| Core 单局 `TEST` | 测试会话、16 队×4 名册、临时队伍、签名 lease、开发者入队/离队/旁观和统一清理 |
| Core `TEST_EVENT` | 按 profile 顺序推进多轮，轮间保留测试名册和 standings，进入 `COMPLETED` 后读取结果并显式关闭会话 |
| [自动控制](01-game-test-research.md#受管命令协议) | 创建回执绑定会话，等异步签发和全部就绪，开赛、等待完成、收齐报告、关闭原会话 |
| resident Harness | 无限等待窗口、stop file、8 个 worker 承载 64 Bot，输出完整连接报告 |
| 阶段感知动作 Harness | 识别等待/投票/准备/倒计时/进行/结束，覆盖全部游戏 profile；动作按服务端实体、方块和背包状态驱动，先瞄准和距离判定再出手，战斗类选择真实武器槽 |
| 可执行游戏矩阵契约 | 每个游戏声明动作族、机制动作（signature）、机制检查、阶段掉线点、服务端证据和积分信号，作为报告校验依据 |
| 阶段与重连契约 | 每个 profile 声明各阶段动作边界、服务端证据，以及每个掉线阶段重连后应保留的身份、队伍、世界、模式和回合/结算状态 |
| 场景测试 | `npm run test:scenarios` 在无网络条件下对全部 profile 验证阶段、投票点击、动作包、重连、计分板和结束状态 |
| cc-web Bot 身份 | provision、`CUSTOM_UUID` profile、`lease web`、CIDR 同步与 AuthMe/UUID 校验 |
| 离线隔离夹具 | 按 `OfflinePlayer:<name>` 生成签名 lease，适合没有 cc-web 的临时环境 |
| 远程 Bingo | `TEST` 与 `TEST_EVENT` 共用到场、计分与世界交还流程，测试会话在轮间等待回厅和重新认证 |
| 正式功能兼容 | 没有活动测试会话时，正式 `GAME`、`EVENT`、`DAILY` 继续使用原有队伍、赛程、计分和 Redis 路径 |

## 推荐的验证顺序

1. 用 `resident + idle` 验证连接、认证、队伍、传送、旁观和退出。
2. 用真实游戏实例验证准备、比赛、死亡/重生、结算和第二场解锁。
3. 用 `game` profile 与 `CC_TEST_GAME`，为需要操作的游戏验证阶段动作、机制和重连。
4. 对远程 Bingo 核对同一场次的 `READY`、`STARTED` 与终态。中止可能早于开局。终局要先验三维度 UUID 换新，再查 `RELEASED` 和 Core 的 `workerReleased`。会话完成后读取成绩，显式停止，再核对临时队伍已清理且下一场解锁。步骤见[受管测试会话](../05-validation/07-bingo-regression.md#受管测试会话)。

## 协议级与原生验证

`npm run test:scenarios` 为全部 profile 提供客户端模拟阶段、动作、重连、计分包和结束场景证据，可在没有运行服务端的环境执行。它证明 Harness 能按契约产生动作并核对报告，不替代真实地图上的原生验收。

原生机制、积分、阶段掉线、第二场和远程世界重建必须在对应地图上实际开局验证。未完成该验收的游戏在矩阵中保持“可执行 profile；原生行为待验收”，不标记为已完成。

## Bingo 原生验收范围

Node 24 的 `harness/protocol-client` 从 `cc:test_telemetry` 记录比赛阶段、轮次和角色。逐连接核对 AuthMe 确认与租约，分别保留[遥测](01-game-test-research.md#结构化遥测)、代理路由、Worker 事件、Core 计分和世界交还证据。

| 场景 | 核对项 |
| --- | --- |
| LOCAL | 普通玩家手动开局，外部观众不计分。验证投影、采集、重连及退场 |
| TEST 与 TEST_EVENT | 单轮与连续两轮分别核对实际到场、临时队伍、个人与团队卡、测试积分、回程和下一轮解锁 |
| 掉线与交接 | 准备、进行、结算分别断线。重连复核当前 UUID、角色、题面、位置和已冻结的成绩，旧回调不能清理新连接 |
| 判题与成绩 | 同格并发只接受一次，双线奖励按规则核算。核对完成序号、结果摘要、逐人交易与正式榜隔离 |
| 中断与重置 | 在隔离环境注入散落失败、转服中止、进程退出与签发失败，验证原租约撤销、待发重放、三维度换新和 `RELEASED` |

详细步骤见[Bingo 回归与排障](../05-validation/07-bingo-regression.md)。直连、签名替身和复用世界分别列明，真实账号预配、代理切服与外部重置另行验收。

## 代码与配置入口

Core 会话、名册、身份和命令位于 `core/core-runtime` 的 `core/test` 与 `core/command/game` 包；默认 Event profile 位于 `core/core-runtime/src/main/resources/test/events/`。Harness 位于 `harness/protocol-client`，不打包进任何生产插件。Core 与 Worker 的 `test.enabled` 默认关闭；生产与调试共用时可显式开启，但测试写入属于当前数据域，远程 Worker 仍受单自然世界 slot 限制。

扩展测试时保持上述顺序，并在以下位置同步修改：

- 游戏动作与阶段边界：`harness/protocol-client/src/matrix.js`、`src/profiles/`；
- 报告校验：`harness/protocol-client/src/validation.js`；
- Core 会话与命令位于 `core/core-runtime` 的 `core/test`、`core/command/game`，预设位于 `core/core-runtime/src/main/resources/test/events/`；
- 文档：本页、[游戏矩阵](02-game-test-matrix.md) 和 Harness README。

协议和部署升级见 [cc-world 跨服架构](../01-getting-started/02-world-remote-architecture.md) 与 [认证部署](../01-getting-started/01-auth-deployment.md)。

## 隔离服实测边界

| 层次 | 需要保留的证据 | 仍需另验 |
| --- | --- | --- |
| Node 离线测试 | 客户端阶段、包预算、模拟动作和断言结果 | 实际分区调度、网络与地图 |
| Maven 定向回归 | 测试类、执行数、跳过条件和失败原因 | 原生协议、真实传送与落盘 |
| 隔离 Paper | 角色、位置、实体追踪包、菜单与计分流水 | 跨服到达、Folia 所有权与交还 |
| 代理 + Core + Worker | 身份一致性、两槽代次、回程与交还 | 实际部署版本、硬件容量和正式凭据生命周期 |

## 阶段验证记录

每个场景独立填写版本、地图修订、名册、运行模式、阶段、刺激、预期、观测和结论。未执行、失败、观察器辅助和正常通过分列。普通开局成功不能推断重连成功。

| 检查点 | 证据与判定 |
| --- | --- |
| 赛前 | 16 队 × 4 人逐席确认，外部观众另计。记录正式池容量、队伍类型和副本数 |
| 介绍 | 从大厅退出后在目标世界设置模式。激光方盒八对并发，四道共享占位，不能跨对触发事件 |
| 倒计时 | 核对首次受理、实际到场和队伍归属。断线再进不能重复生成装备或抢用另一场地 |
| 进行中 | 同步记录死亡，等待期和淘汰状态按[恢复表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)恢复。对照动作、服务端反馈和成绩增量 |
| 追踪与复活 | 四视角核对 Blink-Cut、冷却后隐藏传送、目标点装备与最后显身，保留完整 Tab |
| 轮间与终局 | 等待者沿用归属，新轮旧回调无效。退出后重连大厅无受管残留。核对计分与交还分别完成 |

## 套件选择与判读

- **队伍规模**。四队、八队、五队轮空与非满员阵容分别检查票数、副本、赛道、餐厅和追击次数。决赛另核对双方在线与暂停条件。速通猎人用 DAILY 不同人数验证阵营。
- **旁观和恢复**。按[原生场景](../05-validation/02-spectator-visibility-validation.md)验证外部观众、淘汰参赛者、原版旁观和隐身选手。`genericProtection` 可包含临时出生保护，`dirtyLobby` 必须为零。
- **成绩**。逐笔比对交易 ID、撤销前后榜单与重赛结果。人工授予进度只证明结算入口，观察器注入操作只证明对应机制。禁止据此宣称 Bot 独立通关。
- **多轮压力**。记录每轮回厅后的 Node RSS、无引用区块、Folia 区域耗时和 Redis pending。要求过快移动及载具控制重置均为零，不能用断线掩盖资源增长。

## 正式 Bot 验收边界

cc-web 负责参赛与分队。`cc-botctl status` 核对监督进程、活动队和休眠队，抽查唤醒、换服、退场与临时凭据停用。保留脱敏的状态时间线。正式环境禁止导入测试名册、重置计分、注入故障或执行隔离套件。
