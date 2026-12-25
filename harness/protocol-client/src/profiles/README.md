# Action profiles

Profile 根据当前连接的阶段和可见状态选择动作。游戏规则、判定和计分归服务端。`src/packets.js` 统一生成动作包。有效遥测优先，缺少遥测时 `src/phase.js` 使用标题、ActionBar、系统消息和窗口包判断阶段。

- `idle`：完成连接、AuthMe 对话和保持在线，适合 resident 基线；
- `look`：周期发送视角包，检查动作包和实体线程，不改变位置；
- `bingo-walk`：兼容旧脚本，在受限路径发送带 `onGround` 标志的移动包；
- `game`：根据游戏标题和开赛提示选择玩法。也可以通过 `CC_TEST_GAME` 固定玩法。profile 可组合移动、跳跃、冲刺、投票窗口点击、物品使用、实体交互、攻击、视角和机制记录。

## 输入与资源边界

- 物理步进 20 Hz。登录未完成、传送未确认、换服或旧连接退休时禁止发移动包。双座载具仅由驾驶者控制。
- 只在矩阵允许的阶段执行动作。投票使用窗口 ID 与 `window.revision` 去重。死亡、冷却和淘汰旁观立即停止战斗与世界修改，等待角色和落点重新确认。
- 服务端 Blink-Cut 会先销毁旧实体，再从新位置重建。清理过期目标、重新读取元数据和装备，不能把实体移除当作玩家离线。
- 释放旧世界的区块引用。回厅核对无引用缓存，结束时错峰退出。正式 Bot 的监督与排空见[客户端指南](../../README.md#正式赛纯-bot-参赛守护进程competition-supervisor)。

每个 profile 都与 `src/matrix.js` 中的可执行契约合并。`phaseActions` 和 `phaseMechanisms` 分别列出各阶段允许的动作与机制标签。22 项场景测试逐阶段核对两类记录。`actions` 是 `PROGRESS` 的合法动作词汇，其中 `signatureActions` 是 `validateReport` 默认要求实际触发的子集。契约还声明掉线阶段、重连保留项、服务端证据、积分信号和生命周期检查项。

人机验证的场景驱动使用 [VerificationPickaxe](verification-pickaxe.js) 操作仓库镐和工地刻刀。每个连接创建一个实例，选定目标后调用 `start(方块坐标, 'WAREHOUSE' 或 'JOINT')`，随后每个客户端 tick 在移动结算前调用 `tick(位置和视角)`。工地目标在当前位置不可见或超出刻刀距离时，bot 会沿实际碰撞面换位，可经灰块叉车正面的楼梯走到车顶。自动游戏模式在工地看板显示当前轮次、已获刻刀且允许世界修改时，从灰块与白块完全推进后重叠的位置选块。仓库连续采掘同一目标时保留进度，用背包材料增长确认采集。分组存入木桶时逐次核对来源槽与桶内总数，多余材料放回背包，数量准确才广播完成。工地挖掘以服务端发回的灰块变空气为准。场景结束时调用 `cancel()`。

## 游戏行为脚本

`PROGRESS` 阶段根据已收到的方块、实体、装备与冷却决定下一步动作。

- 目标来自服务端：实体位置取自 `spawn_entity`/`sync_entity_position`/`rel_entity_move`/`entity_move_look`/`entity_teleport`，方块取自 `block_change`，物品取自玩家背包 `window_items`/`set_slot`/`set_player_inventory`；Harness 从不凭空编造坐标或目标。
- 攻击/交互先做**距离判定**：超出 4.5 格不挥空，改为转向并朝目标移动；进入范围才 `attack`/`use_entity`。
- 出手前**瞄准**：按目标实际坐标计算 yaw/pitch 并先发 `look`，而不是随机扫视角。
- 战斗类先**选武器**：从背包 36–44 槽位挑选剑/斧/弓/三叉戟等并发送 `held_item_slot`，没有背包信息时安全跳过。
- 移动类按 profile 的 `stride`/`jumpEvery` 做有界跑动、冲刺和跳跃；追击类朝目标三维位置推进。

| 游戏 | 动作与确认条件 |
| --- | --- |
| BattleBox | 选武器、近战及拆放羊毛。 |
| LaserShowdown / LaserBox | 准备或开赛后从菜单选枪，再按枪型瞄准射击。 |
| Dodgebolt | 找箭、瞄准、拉弓并松手放箭。 |
| SkyWars / SkyBlockle | 开箱后检查背包容量。未确认的槽位等待 12 tick 后最多重试一次。 |
| BuildMart | 根据队伍材料清单采集，分批搜索并缓存传送门，每次决策最多查询 384 个传送门候选方块。仅非竞赛的合成测试夹具可对最近方块变化交替挖掘和放置。 |
| SulfurSoccer | 只锁定 `sulfur_cube` 并踢球或掷珍珠。 |
| DragonEggCarnival | 走近目标实体后交互。向折跃门投掷珍珠后等待服务端传送或世界切换。 |
| ParkourTag | 用羽毛或末影之眼识别角色，追击者拍人，逃脱者避开追击者。 |
| TNT Run | 胸甲槽确认鞘翅后才尝试滑翔，服务端已确认滑翔时停止重发。 |
| Frostbite Conquest | 优先救援队友，再按可用道具格、换装条件和距离认领一个补给箱。 |

Bingo 在交互间保持走动，按节拍使用物品。其他交互优先选择 4.5 格内可达的实体。没有合适实体、已允许修改世界且服务端给出可达方块时才尝试挖掘，否则继续走动。回归要让队友整场停在附近，确认 `PROGRESS` 仍有 `move-ground`、`entity-interact` 和 `use-item`，并核对服务端返回的物品与计分板更新。任务、连线与真实积分按[回归步骤](../../../../docs/05-validation/07-bingo-regression.md#受管测试会话)核实。

HotyCodyDusky 根据第五格、其他玩家及替身的头盔、道具展示物与交互实体做决定。空闲时分散跑动，接近持鱼人时逃跑，持鱼后追人并使用第五格技能。拾取前检查两个道具格，已穿戴背心的标记占一格。CraftingFeast 会走近正在点餐的顾客并右键接单。提供菜单并允许修改世界后，它按服务端下发的配方完成备料、制作、上菜和外卖。同一场次、队伍和场地的厨师重连后复用订单状态。转移材料逐步核对槽位与光标，超时关闭窗口并重新同步。配置见[合成盛宴整厨](../../README.md#合成盛宴整厨)。

准备阶段的方块交互使用服务端已观察到的坐标，可覆盖 BattleBox 套件告示牌和 ParkourTag 追逐按钮。比赛中按游戏、阶段和授权检查挖掘与放置能力。纯等待不增加动作计数。客户端动作计数与按阶段的 `serverEvidence` 分开，服务端证据用于确认机制结果。

CI 可设置 `CC_TEST_DISCONNECT_PHASE` 在阶段转换后注入一次断线，使用 `CC_TEST_RECONNECT_ATTEMPTS` 检查重连身份、队伍、模式、装备和当前回合。报告包含 `phaseTransitions`、`mechanismPackets`、`injectedDisconnects`、死亡和重生计数。

```text
CC_TEST_ACTION=game \
CC_TEST_GAME=buildmart \
CC_TEST_DISCONNECT_PHASE=PROGRESS \
npm run connect
```

profile 不判断胜负，也不创建或伪造分数。积分、淘汰、世界变化和结算必须由 Core/Worker 的事件、存储、Redis 或正式结果状态核对。新增或细化游戏动作时，同步更新 [无人测试游戏矩阵](../../../../docs/06-unattended-testing/02-game-test-matrix.md) 和对应的 Harness 单测。
