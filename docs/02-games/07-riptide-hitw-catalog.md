# HITW 建筑目录

激流勇进从插件内的 `riptiderush/hitw-walls.json` 读取内置墙体目录；新建地图时 `RiptideRushConfig` 从内置 `riptiderush/map.yml` 初始化参数，加载目录并为该图生成独立的 `course.pool` 快照。发布时快照随[地图版本](../04-development/05-world-templates-and-virtualization.md#编辑沙盒与发布)保存。运行时不访问 Wiki，不自动迁移旧快照，也不覆盖管理员保存的建筑。关卡编排和地图调整见 [Riptide 指南](06-riptide-stage-mechanics.md)。

## 来源与适配

内置 [目录资源](../../core/core-games/src/main/resources/riptiderush/hitw-walls.json) 的 JSON 目录版本为 v6，独立于地图 YAML 的 v2 结构与 `rev_<N>` 内容修订。目录包含 354 条 Wiki 来源记录和 25 个 ChampionshipsCore 原创墙体。Wiki 记录来源于 [MCC Island Wiki 的 Hole in the Wall 页面](https://mccisland.wiki/Hole_in_the_Wall) 修订 32764，覆盖 13 个子地图。来源 E/D/X 标签标识来源分组，目录的难度值按有效通行截面积评级。

内置建筑快照宽 15 格、高 5 格，包含完整 BlockData 与通行元数据。管理员自建建筑按编辑器尺寸校验，不受该内置尺寸描述约束。保存尺寸、木筏内的可通行区域和实体碰撞空间分别处理，不能用建筑外框宽度代替可通行面积。

生产资源位于 `core/core-games/src/main/resources/riptiderush/`。管理员通过地图编辑器修改建筑并重新校验、发布；修改内置墙体时只需更新 `riptiderush/hitw-walls.json`。

## 通行与难度

内置目录的评级口径是在七格甲板范围、脚面以上三格内计算有效通行截面积。洞宽至少 0.6 格；平地或半格台阶可使用 1.5 格潜行洞，一格门槛需要至少 1.8 格净高。高窗和窄缝不计入，重叠洞口去重，厚建筑取各非空墙面的最小值。

| 通行面积 | 难度 |
| --- | --- |
| 至少 6 格² | 1 |
| 至少 3 格²、少于 6 格² | 2 |
| 少于 3 格² | 3 |

运行时读取关卡池保存的 `difficulty`（1–3），编辑器允许管理员调整；保存建筑不会自动重新计算难度。修改后的建筑需要重新评估难度并试玩。

连续墙还需检查换位和动作时间。只有快照完全匹配目录的建筑才使用目录通行元数据，改过的建筑不能沿用原图洞口判断；未知洞口的自建建筑仅单独出现。

## 原创墙体

这 25 个原创墙体同时进入穿越与侧向共用的 PASS 池，每局同一建筑最多使用一次。洞口均位于七格甲板内，支持左右镜像；难度仍按有效通行面积确定。

| ID | 名称 | 难度 | 通行面积（格²） |
| --- | --- | --- | --- |
| `riptide_tidal_arch` | 潮汐拱廊 | 1 | 9 |
| `riptide_twin_harbor` | 双港分流 | 1 | 10 |
| `riptide_offset_steps` | 错阶航道 | 1 | 6 |
| `riptide_split_levels` | 高低岔口 | 1 | 6 |
| `riptide_low_bridge` | 低桥伏行 | 2 | 4.5 |
| `riptide_harbor_notch` | 半阶舷窗 | 2 | 3.0 |
| `riptide_jump_fork` | 双礁跃门 | 2 | 4 |
| `riptide_duck_or_jump` | 俯跃双选 | 2 | 3.5 |
| `riptide_needle_step` | 窄阶潜口 | 3 | 1.5 |
| `riptide_low_keyhole` | 偏心锁眼 | 3 | 1.5 |

潮汐拱廊提供中央三格高通道；双港分流提供两侧不同净高的平走口。错阶航道组合半格台阶与一格跳口，高低岔口组合平走口与双格跳口。低桥伏行需要中央潜行；半阶舷窗需要登上半格台阶后潜行。双礁跃门提供左右单格跳口；俯跃双选可选潜行或跳跃；窄阶潜口与偏心锁眼分别考验半阶潜行和偏侧潜行。

v6 增加了以下 15 个穿越门。

| ID | 名称 | 难度 | 通行面积（格²） | 通行方式 |
| --- | --- | --- | --- | --- |
| `riptide_delta_locks` | 三汊船闸 | 1 | 7 | 左侧直行、中线平走或右侧跳槛 |
| `riptide_quay_steps` | 顺岸石阶 | 1 | 9 | 左侧平走，往右可踏上半格台阶 |
| `riptide_sail_loft` | 风帆高阁 | 1 | 11 | 左边跳槛，中央三格可直行 |
| `riptide_mangrove_roots` | 红树盘根 | 1 | 8 | 两边潜行，内圈走半格高窗 |
| `riptide_fish_market` | 鱼市连廊 | 1 | 7 | 左侧双门直行，右侧双门潜行 |
| `riptide_weir_bridge` | 堰桥双孔 | 2 | 5.5 | 靠左双格跳槛，靠右单格潜行 |
| `riptide_signal_box` | 信号亭 | 2 | 4.5 | 左外侧登阶潜行或中央高门直行 |
| `riptide_ballast_hold` | 压舱水仓 | 2 | 5 | 相邻三孔依次为潜行、平走和登阶潜行 |
| `riptide_oyster_beds` | 牡蛎浅滩 | 2 | 4 | 两侧各有一个半格门槛的站立窗口 |
| `riptide_sluice_wheel` | 闸轮轴孔 | 2 | 3.5 | 中央潜行，右邻单格跳跃 |
| `riptide_gangway_lip` | 舷梯踏口 | 3 | 2 | 左内侧踏上半格，从两格净高的舷口穿过 |
| `riptide_capstan_eye` | 绞盘轴眼 | 3 | 2 | 右外侧单格跳过一格高的木槛 |
| `riptide_cabin_hatch` | 船舱检修口 | 3 | 1.5 | 正中登上半格台阶后潜行 |
| `riptide_lee_scupper` | 背风排水口 | 3 | 1.5 | 贴左舷通过低矮排水口 |
| `riptide_lookout_slit` | 瞭望侧窗 | 3 | 2.5 | 右内侧单格，踏上半格后从高窗穿过 |

已有地图的池是独立快照。加入新设计时，仅添加缺失 ID 的条目，保留原条目、权重、启停、建筑、配额和布局；确认添加后将 `course.hitw-catalog-version` 标为 6。插件不会自动覆盖或补写已保存的池。

## 验证

目录与默认资源的自动回归从仓库根目录执行：

```bash
mvn -B -ntp -pl core/core-plugin -am test
```

在支持的 Paper 上逐关试玩，检查半砖、楼梯、潜行洞、门槛、左右镜像及连续换位，再验证完整赛道。资源解析和尺寸评级不替代原生碰撞与实际游玩验收。
