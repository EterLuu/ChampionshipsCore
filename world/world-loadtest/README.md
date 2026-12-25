# Championships World LoadTest

World LoadTest 在隔离 Folia 上模拟 `cc-world` 的区块窗口和实体压力。逻辑移动者按视距请求区块，驻点按自然刷怪距离分布实体。该模型用于定位区块生成、区域热点和实体 tick 的瓶颈。

| 测试层 | 输入 | 可验证的结论 |
| --- | --- | --- |
| 逻辑负载 | 8、32、64 个移动者与分阶段实体目标 | 同一硬件和地图下的区块延迟与区域压力 |
| 真实协议 | [隔离 Harness](../../harness/protocol-client/README.md) 的 16 队 × 4 人 | 代理、认证、到场、题卡、重连、交还与计分 |
| 多轮双槽 | Bingo 满编后并发 DAILY 速通猎人 | 两槽换代互不阻塞、旧代票据回收与内存稳定性 |

分别报告三个场景。64 个逻辑移动者无法证明正式 64 席准入或客户端的包预算达标。

> 警告：测试会生成并保存大量新区块，最多主动创建数万实体。请在备份完毕、允许丢弃的世界运行；仅在隔离 Folia 实例安装，测试结束后移除。停止测试会清理插件管理的实体和 chunk ticket，测试生成的新区块与地形修改保留在世界中。

模块 `world/world-loadtest` 的验证范围见[测试层次](../../docs/04-development/02-testing.md#验证层次)。容量测试方法和验收边界见 [性能指南](../../docs/05-validation/03-bingo-performance-validation.md)。

源码中，`WorldLoadTestPlugin` 与 `StressSettings` 位于 `loadtest` 根包。区块窗口、驻点和自然生成分布在 `loadtest.layout`，延迟直方图在 `loadtest.metrics`。

## 要求

Java 25、与项目 API 匹配的 Folia 26.3、可丢弃的测试世界（默认 `stress`，用 `world` 指定已加载的测试世界），以及 Maven（构建）。以下命令从仓库根目录执行。

## 构建与使用

```bash
mvn -pl world/world-loadtest -am clean package
```

将 `world/world-loadtest/target/championships-world-loadtest-2.0.0-SNAPSHOT.jar` 临时放进测试服 `plugins/` 后重启。默认 `auto-start: false`，由拥有 `championships.loadtest.admin` 权限的管理员执行：

```text
/chunkstress start
/chunkstress status
/chunkstress stop
```

也可只为下一次重启把 `auto-start` 设为 `true`；插件加载后会立即把它持久化回 `false`。测试结束、清理日志完成后关闭服务并移除 JAR。

首次使用先选择一个低负载阶段，核对世界名与磁盘保护阈值，再逐步增加压力。模板中的大实体目标是压力测试输入，不能作为正式服容量承诺。

## 压力模型

- `stage-walkers` 是逻辑玩家数量，以区块加载和实体观察为模型，重点还原 Folia 的加载与调度压力。
- `mixed` 阶段一半以 `stage-speed-blocks-per-second` 飞行加载新区块，另一半停留或低速分散并承载实体。
- 每分钟可在集中与分散布局间切换，模拟队友菜单传送后再次分头行动。
- 实体按 70/80 怪物、10/80 动物的比例轮换，启用 AI，并分布在停留者的最小/最大生成距离环带。
- 实体目标是整个目标世界的实体数；达到目标后停止补充。
- 区块加载、实体创建和清理分别受并发、每 tick 提交量和批次预算约束。

随 JAR 发布的默认配置用于短阶梯测试（8/32/64，目标 4,000/8,000/16,000）。长时间 10,000 实体稳定性测试单独调整阶段时长和目标，并保留 TPS、失败数、磁盘和 pending 保护线。

## 关键配置

| 配置 | 作用 |
| --- | --- |
| `world` / `view-distance` | 测试目标世界与每个逻辑玩家的区块窗口 |
| `movement-period-ticks` | 移动和窗口更新周期 |
| `team-anchor-radius-blocks` | 八个测试锚点相对世界中心的半径；正式 16 队布局使用 16 个锚点 |
| `stationary-player-separation-blocks` | 同组停留者之间的分散距离 |
| `layout-switch-interval-seconds` | 集中/分散布局切换周期，`0` 为不切换 |
| `stage-walkers` / `stage-duration-seconds` | 各阶段逻辑玩家数与持续时间，列表长度一致 |
| `stage-modes` | `mixed`、`flight` 或 `dwell`；可留空使用默认 `flight` |
| `stage-speed-blocks-per-second` | 各阶段飞行者速度，上限 100 b/s |
| `stage-target-world-entities` | 各阶段整个世界的目标实体数，上限 50,000 |
| `max-concurrent-loads` / `max-submissions-per-tick` | 区块请求并发和提交节流 |
| `entity-spawns-per-tick` | 每 tick 补足实体目标的速率 |
| `limits.*` | 加载总量、pending、失败、磁盘和 scheduler TPS 自动停止线 |

`stage-modes`、速度和实体目标若非空，长度必须与 `stage-walkers` 相同。配置解析拒绝越界值；正式阶梯从低压力开始，先验证 `/chunkstress stop` 和清理流程。

## 指标与结果判读

日志中的 `CHUNK_STRESS STATUS`/`STOP` 报告完成与失败加载、pending、世界/管理实体、加载延迟分位数、scheduler TPS 和磁盘。判读时同时采集 Folia 每个 region 的 TPS/MSPT、chunk 和 entity 数，把整机容量结论拆到具体的 region 热点。

每次运行只指定一个已加载的测试世界。不要把正在使用或等待换代的三维度世界作为压测目标。单图压力数据只能帮助定位热点。还须在隔离的 cc-world 同时启动一场 Bingo 与一场速通猎人，让其中一场换代时另一场继续，并记录三维度预热队列和落盘峰值。详见[双槽验收](../../docs/05-validation/06-lifecycle-regression.md#速通猎人与双槽轮换)。

LoadTest 使用 8 个宏观锚点模拟区块与实体负载。完整生产验收在此基础上使用 64 个协议客户端或真人运行整局远程 Bingo。
