# 比赛启动与分区验证

本手册用于验证比赛启动参数解析、容量校验、动态分区、占用保护和跨轮恢复。命令用法见 [比赛启动指南](../02-games/02-game-start.md)，代码入口见 [游戏接入指南](../04-development/06-game-integration.md)。

## 容量告警与选图验证

在隔离库中准备 16 支 4 人队，并准备三类测试地图：满足 64 席的合规发布图、席位不足的发布图以及一份未发布草稿：

| 验证场景 | 预期结果 |
| --- | --- |
| 空名册、小名册、满编名册分别启动或 `/cc admin reload --confirm` | `FormalMapAudit` 空名册按 16/4/64 模拟，有队按登记名册检查（决赛按两队）；告警不阻断无关游戏 |
| 自动选图、投票和手动 `auto` | 容量不足或未发布图均被拦截；队员暂时离线不降低名册容量要求 |
| 管理员显式点名容量不足图 | 仅允许覆盖容量警告并记录日志，缺图、未发布、占用冲突、非法分区和玩法硬限制依然拦截 |
| 8 对激光方盒并发教学 | 四道均衡分配、出生占位跨对统计，伤害与复活按对隔离，退出一对不影响其余七对 |
| 地图重挂几何检查 | 按 [场地几何验收](../02-games/03-map-editing.md#场地几何验收) 核对四盆机制树、64 格安全出生和四人玻璃笼 |

在配置了大厅 WorldGuard 模式区域的环境验证规则介绍的首入与重连，确认“先传送进目标世界再设模式”，取消传送不会在大厅留下教学状态。

## 全项启动检查清单

| 检查维度 | 核心验证点 |
| --- | --- |
| 统一解析与校验 | 对照 [游戏接入表](../04-development/06-game-integration.md#游戏接入表) 验证 `GameStartArguments`、`GameStartRules` 和 `GameStartService` 覆盖全部 22 项手动/正式项目；速通猎人拒绝非 DAILY 入口 |
| 准入与编号并发 | `GameAdmission` 核对场地状态、编辑锁和预留，经 `ParticipantRegistry` 登记参赛与轮间暂留；同图未预留副本可并发，忙碌或越界副本号准确报错 |
| 双队副本与轮空 | 手动局拒绝奇数队；正式赛 5 队打 5 轮、每队轮空 1 次不重复交手，轮空期间重连与切场保持旁观；点名超额图时分批执行且首批恢复失败则后批不开；启动失败释放本批全部占用 |
| 普通名册与决赛在线 | 19 项普通游戏全员离线时仍按名册开赛；三项决赛在排程和倒计时结束校验双方全员在线（躲避箭 `--force` 允许各队至少 1 人在线） |
| 正式计划与跨轮 | `EventStartSelection` 受理即锁定队伍、地图与副本；首轮等倒计时和计分登记双完成，轮间等全副本结算与恢复；立即重开不残留上一场选枪或追击次数 |
| 停赛、撤销与隔离 | `/cc event stop` 不影响同图手动/日常局；`/cc event undo` 仅撤销最近正式登记并等释放完成；手动局、正式局、DAILY、测试与决赛计分互不串写 |
| 区块与延迟清理 | 重叠副本引用计数释放，reset/dispose 后旧恢复、持鱼、补给和重生回调全部失效 |

## 动态分区与分席

为激光乱斗、霜冻决斗、烫手鳕鱼和 TNT 飞跃各准备 4 个有效分区，每队 4 名登记队员，对照 `PartitionedGridFixture` 比较省略、`--arena auto`、`--arena all` 和 `--arena 2,4`：

| 队数 | `--arena auto` 启用物理区 | 各区总席位 |
| --- | --- | --- |
| 2 | 1 | 8 |
| 4 | 1 | 16 |
| 5 | 1、2 | `10+10` |
| 8 | 1、2 | `16+16` |
| 12 | 1、2、3 | `16+16+16` |
| 16 | 1、2、3、4 | `16+16+16+16` |

验收重点：

1. 上述样本中每队覆盖所有活动区，同队在各区人数差不超过 1，总人数在各区相等；`--arena all` 强制全选 4 区，`--arena 2,4` 保持原物理编号 2、4（对应单测 `LaserShowdownGridTest`、`FrostbiteGridTest`、`HotyCodyDuskyGridTest`、`TNTRunGridTest`）。
2. 清空激光乱斗某个区的出生点后，`auto` 自动跳过该区并保留其余物理编号，`all` 或显式选中该空区则直接报错；检查 `SpectateMenu` 只展示活动分区，未启用区不预热落点、不刷道具、不算有效范围。
3. 核对 `ArenaSlotSessionLifecycleTest`：正常结束、中止和重开时原 `ArenaSlot` 清空 `activeSession`、关闭旧 `MatchSession` 和 `EventScope`，旧移动、预热与复活回调无法干扰新局。

## 原生服验证与回归命令

在隔离 Paper 26.3 上结合 [五客户端隔离回归](06-lifecycle-regression.md) 与 [旁观验证](02-spectator-visibility-validation.md) 用真实客户端核对并发副本、Tab 列表和模式包。全套静态与构建回归命令：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am clean package
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
```
