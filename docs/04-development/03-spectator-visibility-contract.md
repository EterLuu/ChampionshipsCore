# 旁观、实体显隐与 Tab 契约

本契约统一约束 ChampionshipsCore（Paper）和 World Worker（Folia）全部 23 项游戏的观赛身份、实体显隐、客户端模式呈现、Blink-Cut 传送和 Tab 列表。四层职责互相独立：服务端决定游戏资格，协议层投影模式与元数据，显隐管理器按查看者决定玩家实体可见性，Tab 列表始终保留全部在线玩家。

## 观赛身份与资格

| 场景 | 归属关系 | 是否具备玩法资格 |
| --- | --- | --- |
| 玩家主动 `/cc spectate` | 外部观众，持有当前观赛会话 | 否 |
| 参赛者被淘汰、等待复活或进入受管介绍旁观 | 保留本局名册，按游戏规则决定何时恢复 | 恢复为正常参赛者前为否 |
| 断线重连或轮间留场 | 重新核对原会话与当前连接 | 由本轮权威角色决定 |
| 管理员原版 `/gamemode spectator` | 不自动接入比赛观赛、不发控件、不改原版模式包和附身相机 | 否 |

## 离场原因

参赛者转为旁观时必须提供明确的 `SidelineReason`，与角色保存在同一份 `ActorPresence.sideline()` 快照中（`COMPETITOR_SPECTATING` 必填，外部观众为空）：

| `SidelineReason` | 含义 | 常见场景 | 展示标签 |
| --- | --- | --- | --- |
| `RESPAWNING` | 本轮还会复活回来 | 激光方盒、龙蛋狂欢死亡冷却（霜冻决斗仅回场失败等待重试） | 待复活 |
| `ELIMINATED` | 本轮已出局（含断线判负） | 躲避箭、TNT 飞跃、空岛乱斗、激流勇进 | 已出局 |
| `FINISHED` | 已完成本轮赛程 | 王牌竞速、去到另一边、跑路战士完赛 | 已完成 |
| `WAITING` | 既未出局也未完赛 | 斗战方框胜负已定、规则介绍、轮间留场 | 等待中 |

规则约束：

- 游戏统一调用 `RespawnAndSpectateTrait.sideline` 或 `deferSideline` 转旁观并传入原因（`deferSideline` 在事件内立即记账，下一 tick 复核连接和会话后先原生复活再传送）。
- 角色决定资格，原因只用于解释和展示，不要拿 `SidelineReason` 写玩法、显隐或计分分支，也不要用它替代各游戏自己的淘汰/完赛账本。
- 展示标签统一取自 `SidelineLabels`，供 Tab 后缀、侧栏、传送菜单和 `/cc admin visibility` 共用。Worker 侧由 `WorkerSeats.sideline` 根据席位状态读取冻结文案（见 [跨服任务与卡片资源](09-presentation-resources.md#跨服任务与卡片资源)）。

## 玩家可见性与 Tab 规则

实体隐藏和 Tab 名单完全解耦，绝不能通过删除 Tab 玩家信息来隐藏实体（人机验证第二关按人隐藏拼图展示实体属于非玩家展示实体，与玩家显隐无关）：

| 查看者 | 正常选手实体 | 旁观者实体 | Tab 列表 |
| --- | --- | --- | --- |
| 旁观者（含已转旁观参赛者） | 允许查看全部玩家（覆盖队友、距离、冲刺、会话隔离和隐身效果） | 允许查看其他旁观者 | 保留全部在线玩家及完整头像、名称、比分、延迟、排序和签名 |
| 正常游戏选手 | 遵守该游戏原有队友、距离、冲刺或隐身策略 | 不可见（含原参赛者转成的旁观者） | 保留全部在线玩家及完整资料 |

注意保留跑路战士队友显示、王牌竞速开场/距离/冲刺隐藏和激流勇进隐藏等原有正常选手策略，不能图省事把所有选手都改成全可见。真实下线必须及时从 Tab 移除，重连完整恢复。

## 静默视角

由于原版脚步、落地和入水声使用只带坐标的 `SOUND_EFFECT`，Paper 仅靠实体隐藏无法过滤被隐藏玩家的声音。启用 `PlayerVisibilityState.discreetly()` 后，`PlayerVisibilityManager` 会经 `SpectatorProtocolGateway.setDiscreet` 开启静默视角（当前仅激流勇进启用）：

- 丢弃发给该查看者的 `PLAYER` 类别坐标音效（`MASTER` 等玩法提示音照常，新增玩法音效不要用 `PLAYER` 类别）。
- 清空其他玩家发给该查看者的主副手装备包（保留护甲，自己的装备与非玩家实体不变），进出静默视角或进出旁观时按需补发手持物。
- 旁观视角优先于静默视角，淘汰转旁观后立即恢复完整视听。

## 旁观者音效边界

外部观众、已淘汰选手和等待复活选手共用同一音效原则：只保留淘汰瞬间在原位的一次死亡音，不发出任何脚步、落水或换装世界音效（依赖服务端真实 `GameMode.SPECTATOR`）；接收方面保留镜头附近环境音、`arenaSound` 公共倒计时、自己的复活倒计时和关注队伍提示，不接收只对局内选手有意义的玩法提示音。

## 烫手鳕鱼与跑酷追击定位栏

仅这两项游戏开启分区定位栏（大厅、其他游戏和 World Worker 均关闭），`ArenaSlot` 将 `LocatorBarProvider` 委托给活动会话：

| 会话 | 启用条件 | 分区归属规则 |
| --- | --- | --- |
| `HotyCodyDuskySession` | 会话进行中 | 参赛者按分配盆号，外部观众按当前位置匹配 `activeSubArenas` 内的盆（找不到返回 -1） |
| `ParkourTagSession` | `PROGRESS` 且对局已建立 | 0 组为左队追击者 + 右队逃生者，1 组为右队追击者 + 左队逃生者，名册外（含外部观众）返回 -1 |

Paper 和 Folia 均关闭世界原生定位栏全服计算，改为每 5 tick 由 `ScopedLocatorBar` 按 `PlayerVisibilityManager.locatorAudiences()` 增量同步新增、变更和移除标记（过滤潜行、隐身和距离，Paper 在主线程采样发送，Folia 在目标实体线程采样、查看者实体线程发送）。

## 真实模式与客户端投影

任何比赛旁观者在服务端都必须是真实 `GameMode.SPECTATOR`（禁止用 Adventure 拼飞行/无敌/无碰撞/隐身药水模拟）。Core 与 Worker 共用 `SpectatorStateService` 管理真实状态与快照，共用 `SpectatorProtocolGateway` 在发包层向自己和其他人投影 `GameMode.ADVENTURE`（覆盖 `PLAYER_INFO_UPDATE`、`CHANGE_GAME_STATE`、`JOIN_GAME` 和 `RESPAWN`）。

客户端元数据投影同时移除旁观视角下其他隐身玩家的隐身位，确保旁观者看得到隐身选手，退出旁观后重新同步真实元数据，中途加载时主动修正已缓存状态。旁观状态统一开启飞行、免伤、无碰撞、不可拾取、不干扰刷怪和睡眠，禁止附身其他实体；恢复有限药水效果时必须扣除已经过时长，不能重置满时长。

## Blink-Cut 与追踪快照

同世界服务端传送距离达到 3 格及以上时（`BLINK_DISTANCE_SQUARED = 9.0`），Folia 经 `SpectatorProtocolGateway.teleportAsync` 触发 Blink-Cut（短距离沿用原版，跨世界自然重建）：

| 阶段 | 协议层动作 | 避免的问题 |
| --- | --- | --- |
| 传送前 | 为目标连接和原本追踪它的查看者登记 `Reveal`，发送 `WrapperPlayServerDestroyEntities` | 误删在线 Tab 或向自己销毁自身实体 |
| 移动中 | `VisibilityMatrix` 拦截 `ENTITY_TELEPORT`、`ENTITY_POSITION_SYNC`、相对移动和速度包 | 客户端 `lerpTo` 插值造成 3 tick 穿墙残影 |
| 到达后 | 目标实体线程捕获 `PlayerTrackingSnapshot`，查看者线程复核当前连接、可见性和请求 | 用旧实体 ID、跨世界重建或暴露隐藏目标 |
| 恢复追踪 | 发送 `WrapperPlayServerSpawnEntity` 并补全元数据、装备和头部朝向 | 缺装备、隐身位污染或旧请求顶掉新请求 |

## 死亡、原子复活与连接退休

1. `PlayerDeathEvent` 内同步记下死亡归因、淘汰或冷却截止时间，绝不记录尸体坐标。
2. 定时复活走 `RespawnAndSpectateTrait.restore` 和 `SpectatorManager.respawnParticipant`：保持隐藏并清速度 → 传至有效复活点 → 设置模式与装备 → 最后解除旁观、协调显隐并刷新 `TimedPlayerGlow`。
3. 断线时游戏与旁观清理先行，`SpectatorProtocolGateway` 在 `EventPriority.MONITOR` 退休连接（PacketEvents 断开事件兜底），连接替换、实体 ID 回收和 `VisibilityMatrix` 清理共用同一把锁（只按连接对象匹配，锁内不调 Bukkit 或发包）。
4. 重连前检查 `PlayerStateService.needsRespawn`，先原生复活再按 [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) 恢复；`SpectatorSnapshot` 通过 `PlayerStateService.markedInvulnerable` 区分显式持久无敌和 Paper 换维度临时保护。

## 统一所有者与接入限制

| 组件 | 唯一职责 |
| --- | --- |
| Core `SpectatorManager`（含 `SpectatorRouting`） | Core 观赛身份、状态快照、控件、传送、轮间保留（经 `ActorPresenceRegistry` 维护唯一归属） |
| Core `PlayerVisibilityManager` | 按策略计算并应用 Core 玩家实体显隐 |
| Worker `WorkerRoster` / `WorkerMatchRegistry` / `WorkerVisibilityManager` | Worker 角色、动态观赛版本校验和玩家实体显隐 |
| 平台 `SpectatorStateService` / `SpectatorSnapshot` / `SpectatorProtocolGateway` | 两端共享的状态快照、模式与元数据投影、追踪过滤和控件路由 |

接入约束：

- 严禁在 `ArenaSlot`、`<Game>Session`、`EventScope`、GUI 或命令里另建隐藏名单或直接对玩家调用 `hidePlayer`、`showPlayer`、`hideEntity`、`showEntity`。
- 所有玩法判定统一查 `isGameplayParticipant` 或 Worker 等价接口，不靠无队伍、手持控件或客户端模式推断身份。
- `GameManager` 持有 `ScopedEventRouter`，`EventScope` 按 `ActorPresenceRegistry` 分发并由 `MatchProtectionTrait` 在 `attach` 时统一注册被动保护；除事件拦截外，所有直接入口、周期扫描和延迟回调都必须复核游戏资格。
- 旁观传送先异步预热目标区块，真正传送前在正确线程复核连接、会话、场地和最新请求；Folia 严格遵守目标实体线程采样、查看者实体线程发包，多人同时切模式时合并补发，避免 O(N³) 全服广播。

## 静态检查与原生验证

改动旁观、显隐或发包代码后，先跑静态边界检查：

```bash
python3 scripts/check-spectator-contract.py --strict
```

随后按 `GameTypeEnum` 逐游戏排查入口，并在 Paper 26.3 和 Folia 26.3（PacketEvents 2.14.0）上对照 [旁观与玩家可见性验证](../05-validation/02-spectator-visibility-validation.md) 完成四视角原生验收。
