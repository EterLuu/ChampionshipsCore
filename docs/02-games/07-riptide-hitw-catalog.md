# 激流勇进 HITW 建筑目录

新建激流勇进地图时，`RiptideRushConfig` 会读取随包资源 `riptiderush/map.yml` 和 `riptiderush/hitw-walls.json`，为这张图生成一份独立的 `course.pool` 快照。不同来源的墙体归属清晰分开：

| 检查对象 | 数据来源 | 维护方式 |
| --- | --- | --- |
| 新图默认墙体 | 内置 JSON 目录 | 更新资源文件并运行目录测试 |
| 编辑中的墙体 | 当前地图草稿 | 在 Map Studio 校验洞口和碰撞空间 |
| 比赛实际墙体 | 本轮加载的发布修订与冻结计划 | 发布新修订后另开一局测试，不直接改已发布文件 |

## 目录规格与来源

内置目录 [hitw-walls.json](../../core/core-games/src/main/resources/riptiderush/hitw-walls.json) 的目录格式为 v6（与地图 YAML 的 v2 和模板修订号相互独立），共收录 **379 面墙体**：

- 354 面改编自 [MCC Island Wiki Hole in the Wall](https://mccisland.wiki/Hole_in_the_Wall)（修订 32764，涵盖 13 个子地图，保留 E/D/X 来源标签）。
- 25 面 ChampionshipsCore 原创墙体。

内置建筑快照统一宽 15 格、高 5 格，保存完整 BlockData 与通行元数据；管理员自建墙体按编辑器尺寸校验。已保存的旧地图池是独立快照，插件不会自动覆写；如需给旧图补入新增原创墙体，仅补缺失 ID 并保留原有权重、启停和布局，完成后将 `course.hitw-catalog-version` 设为 `6`。

## 有效通行面积与难度评级

内置目录的评级标准为：在 7 格甲板宽、脚面以上 3 格高的有效区域内统计可通行截面积（洞宽 ≥ 0.6 格；平地或半砖可用 1.5 格潜行洞，1 格门槛需至少 1.8 格净高；高窗与窄缝不计，重叠去重，厚墙取各面最小值）：

| 有效通行面积 | 默认难度 |
| --- | --- |
| ≥ 6 格² | 1（简单） |
| 3 至 6 格²（不含 6） | 2（中等） |
| < 3 格² | 3（困难） |

运行时直接读取关卡池里保存的 `difficulty`（1–3），在编辑器里手动修改建筑后不会自动重算难度，需要作者重新评估并试玩。只有快照与内置目录完全一致的墙体才复用目录洞口元数据参与连续墙换位校验；修改过或自建的墙体仅作为单面墙出现。

## 原创墙体清单

以下 25 面原创墙体均进入穿越与侧向共用的 PASS 池（每局同一建筑最多出现一次），洞口均在 7 格甲板内且支持左右镜像：

| ID | 名称 | 难度 | 通行面积（格²） | 通行方式 |
| --- | --- | --- | --- | --- |
| `riptide_tidal_arch` | 潮汐拱廊 | 1 | 9 | 中央三格高通道直行 |
| `riptide_twin_harbor` | 双港分流 | 1 | 10 | 两侧不同净高平走口 |
| `riptide_offset_steps` | 错阶航道 | 1 | 6 | 半格台阶配合一格跳口 |
| `riptide_split_levels` | 高低岔口 | 1 | 6 | 平走口配合双格跳口 |
| `riptide_low_bridge` | 低桥伏行 | 2 | 4.5 | 中央潜行通过 |
| `riptide_harbor_notch` | 半阶舷窗 | 2 | 3.0 | 登半格台阶后潜行 |
| `riptide_jump_fork` | 双礁跃门 | 2 | 4 | 左右单格跳口 |
| `riptide_duck_or_jump` | 俯跃双选 | 2 | 3.5 | 潜行或跳跃任选 |
| `riptide_needle_step` | 窄阶潜口 | 3 | 1.5 | 半阶潜行 |
| `riptide_low_keyhole` | 偏心锁眼 | 3 | 1.5 | 偏侧潜行 |
| `riptide_delta_locks` | 三汊船闸 | 1 | 7 | 左侧直行、中线平走或右侧跳槛 |
| `riptide_quay_steps` | 顺岸石阶 | 1 | 9 | 左侧平走，往右可踏上半格台阶 |
| `riptide_sail_loft` | 风帆高阁 | 1 | 11 | 左边跳槛，中央三格直行 |
| `riptide_mangrove_roots` | 红树盘根 | 1 | 8 | 两边潜行，内圈半格高窗 |
| `riptide_fish_market` | 鱼市连廊 | 1 | 7 | 左侧双门直行，右侧双门潜行 |
| `riptide_weir_bridge` | 堰桥双孔 | 2 | 5.5 | 靠左双格跳槛，靠右单格潜行 |
| `riptide_signal_box` | 信号亭 | 2 | 4.5 | 左外侧登阶潜行或中央高门直行 |
| `riptide_ballast_hold` | 压舱水仓 | 2 | 5 | 相邻三孔依次为潜行、平走和登阶潜行 |
| `riptide_oyster_beds` | 牡蛎浅滩 | 2 | 4 | 两侧各一个半格门槛站立窗口 |
| `riptide_sluice_wheel` | 闸轮轴孔 | 2 | 3.5 | 中央潜行，右邻单格跳跃 |
| `riptide_gangway_lip` | 舷梯踏口 | 3 | 2 | 左内侧踏半格穿两格净高舷口 |
| `riptide_capstan_eye` | 绞盘轴眼 | 3 | 2 | 右外侧单格跳过一格木槛 |
| `riptide_cabin_hatch` | 船舱检修口 | 3 | 1.5 | 正中登半格台阶潜行 |
| `riptide_lee_scupper` | 背风排水口 | 3 | 1.5 | 贴左舷过低矮排水口 |
| `riptide_lookout_slit` | 瞭望侧窗 | 3 | 2.5 | 右内侧单格踏半格穿高窗 |

## 回归与试玩

修改内置目录后在仓库根目录跑自动测试，再到真实 Paper 试玩验证半砖、楼梯、潜行洞、门槛和左右镜像的实际碰撞手感：

```bash
mvn -B -ntp -pl core/core-plugin -am test
```
