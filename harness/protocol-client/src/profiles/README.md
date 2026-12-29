# 游戏行为脚本（Action Profiles）

`src/profiles/` 根据客户端当前阶段和收到的服务端状态生成操作包（统一走 `src/packets.js`）。阶段识别优先读取 `cc:test_telemetry`，缺少遥测时由 `src/phase.js` 根据标题、ActionBar、聊天和窗口推断。所有规则判定、胜负和计分均归服务端，脚本从不编造坐标或伪造分数。

## 可用运行模式

- `idle`：完成登录、AuthMe 认证和保活，用于常驻连接基线。
- `look`：周期发送视角包测试实体线程与包通道，不移动位置。
- `bingo-walk`：兼容旧脚本，在受限路径发带 `onGround` 的移动包。
- `game`：自动识别或由 `CC_TEST_GAME` 锁定具体游戏，与 `src/matrix.js` 契约合并后执行对应动作（`phaseActions`、`phaseMechanisms`、`signatureActions`）。

## 通用输入与内存边界

- 严格 20 Hz 物理步进：登录未完成、服务端传送未确认、换服或旧连接退休期间绝不发移动包；双座载具只由驾驶者发控制包。
- 只在契约允许的阶段操作；投票按窗口 ID 和 `window.revision` 去重；死亡、冷却和淘汰转旁观立刻停止战斗与改块。
- 正确响应服务端 Blink-Cut（旧实体销毁后从新位置重建，不当作玩家下线）；换世界和回厅及时释放区块引用并清空无引用缓存，结束时错峰退服（正式 Bot 运维见 [协议客户端指南](../../README.md#正式赛纯-bot-参赛守护进程competition-supervisor)）。

## 游戏行为脚本

`PROGRESS` 阶段所有目标完全取自服务端包（实体取自 `spawn_entity`/`sync_entity_position`/`rel_entity_move`/`entity_move_look`/`entity_teleport`，方块取自 `block_change`，物品取自 `window_items`/`set_slot`/`set_player_inventory`）：交互前先查 ≤ 4.5 格距离并计算目标 `yaw/pitch` 瞄准，战斗先切背包 36–44 槽的真实武器，移动按有界步幅与跳跃节奏推进。

| 游戏 | 脚本核心行为 |
| --- | --- |
| BattleBox | 准备期点套件告示牌；开赛选武器、近战和拆放羊毛 |
| LaserShowdown / LaserBox | 从菜单选枪，按枪型瞄准射击与近战 |
| Dodgebolt | 寻箭、瞄准、拉弓蓄力并放箭 |
| SkyWars / SkyBlockle | 开箱核对容量（未确认槽等 12 tick 最多重试一次）、近战与投掷 |
| BuildMart | 按队伍清单分批搜缓存传送门（单次决策最多查 384 块）并采集摆放提交 |
| SulfurSoccer | 锁定 `sulfur_cube` 踢球或掷珍珠 |
| DragonEggCarnival | 走近目标交互，向折跃门掷珍珠等待服务端传送 |
| ParkourTag | 准备期点选人按钮；按羽毛/末影之眼识别追逃角色 |
| TNTRun | 确认胸甲槽有鞘翅才起滑，服务端已确认滑翔后停发 |
| FrostHunter | 和平期出生点附近走动；持弓/冰镐后按侧栏「追猎目标」、队甲和 `spawn_position` 指南针追踪；先救冰壳队友（`ice`）再补刀，拉弓预瞄且遇挡线收弓；逐 tick 算个人边界留 ≥ 4 格余量，奇数组周期停步埋伏。`mechanismPackets` 记 `hunt-shot`/`ice-rescue`/`ice-finish`/`border-retreat`/`wrong-shot`（编号 `%16==14`）/`border-linger`（`%16==15`）；`serverEvidence` 记 `freeze`/`thaw`/`elimination`/`border` |
| FrostbiteConquest | 优先救冰冻队友，按双槽空位与距离认领补给箱，赴开放热点争夺 |
| IAmNotARobot | 通过 [VerificationPickaxe](verification-pickaxe.js) 控制仓库镐与工地刻刀（每连接独立实例，`start` → 每 tick 调用 `tick` → 结束 `cancel`）；工地不可及方块沿叉车楼梯登顶开挖 |
| Bingo | 交互间隙保持走动并节拍用物；优先 4.5 格内实体，无合适实体且获准改世界时才挖可达方块，步骤见 [Bingo 回归](../../../../docs/05-validation/07-bingo-regression.md#受管测试会话) |
| HotyCodyDusky | 看第 5 格判持鱼；逃跑远离持鱼者并顺路拾两格空位道具，持鱼持续追击、打替身并用技能 |
| CraftingFeast | 找点餐顾客右键接单；配菜单且允许改世界时自动备料、制作、上菜与交外卖（详见 [合成盛宴整厨](../../README.md#合成盛宴整厨与运行中发指令)） |

新增或调整游戏脚本时，同步更新 [无人测试游戏矩阵](../../../../docs/06-unattended-testing/02-game-test-matrix.md) 和对应 Harness 单元测试。
