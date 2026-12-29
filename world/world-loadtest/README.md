# Championships World LoadTest

`world/world-loadtest` 是面向隔离 Folia 环境的区块窗口与实体压测插件，用来模拟世界服在多玩家高速探图、分组汇合以及大量活跃生物下的区块生成、region 热点和 tick 调度瓶颈。

> [!WARNING]
> 本插件会在目标世界生成并落盘大量新区块，同时刷出数万带 AI 的实体。**只能装在已备份且随时可以丢弃的隔离 Folia 测试服上，严禁装入生产服。** 停止压测会清理插件生成的实体和 chunk ticket，但新生成的区块和地形会永久留在磁盘上。

完整的容量验证分三层，每层暴露不同类型的问题，出报告时应分开记录（详细标准见 [Bingo 容量与性能验证](../../docs/05-validation/03-bingo-performance-validation.md) 和 [四个验证层次](../../docs/04-development/02-testing.md#四个验证层次)）：

| 验证层 | 测试手段 | 能定位的问题 |
| --- | --- | --- |
| 逻辑压力（本插件） | 8 / 32 / 64 个逻辑移动者配分阶段实体目标 | 同硬件和地图下的区块加载延迟、磁盘 I/O 与单个 region 热点 |
| 64 人真实协议压测 | [协议客户端](../../harness/protocol-client/README.md) 跑 16 队 × 4 个真实连接 | 代理转发、认证、到场、题卡、断线重连、计分和世界交还 |
| 双槽并发换代 | 满编宾果飞速期间并发跑日常速通猎人 | 两槽热换代互不阻塞、旧代区块票据回收和多轮内存稳定 |

64 个逻辑移动者只能压出世界生成和 region 调度瓶颈，**不能替代真实 64 席准入和客户端发包预算验收**。

源码结构很精简：`WorldLoadTestPlugin` 和 `StressSettings` 在 `loadtest` 根包，区块视距窗口、锚点布局与自然刷怪规划在 `loadtest.layout`，加载延迟直方图在 `loadtest.metrics`。

## 环境要求与运行方式

需要 Java 25、与项目 API 匹配的 Folia 26.3、Maven，以及一个已加载且可随时丢弃的测试世界（默认名 `stress`，可在配置里通过 `world` 修改）。

在仓库根目录构建：

```bash
mvn -pl world/world-loadtest -am clean package
```

把产物 `world/world-loadtest/target/championships-world-loadtest-2.0.0-SNAPSHOT.jar` 临时放进隔离测试服的 `plugins/` 并重启。配置默认 `auto-start: false`，由拥有 `championships.loadtest.admin` 权限的管理员手动控制：

```text
/chunkstress start
/chunkstress status
/chunkstress stop
```

如果需要重启后无人值守自动开跑，可以临时把 `auto-start` 改成 `true`。插件启用后会先把它写回 `false`，再按 `start-delay-seconds`（默认 20 秒）延迟开跑，防止下次重启误触发。

第一次用建议先从低负载阶段试起，确认目标世界名、磁盘熔断阈值和 `/chunkstress stop` 清理都正常后再逐步加压。配置模板里的超高实体目标只是压测上限，不代表正式服的容量承诺。测完导出日志后，停服删掉这个 JAR。

## 压力模型与关键配置

插件用 `stage-walkers` 个逻辑玩家驱动视距区块窗口，重点还原 Folia 的异步区块加载和多区域调度压力：

- 在 `mixed` 阶段，一半逻辑玩家以 `stage-speed-blocks-per-second` 高速飞行持续触发新区块生成，另一半停留或低速分散，在自然刷怪环带内承接活跃实体。
- 可以通过 `layout-switch-interval-seconds` 在集中和分散布局间定时切换，模拟真实比赛里队友传送汇合后再次分头探图的波峰。
- 实体按 70/80 怪物与 10/80 动物的比例轮换生成并开启 AI，目标是控制整个测试世界的实体总数，达标后停止补充；区块加载、刷怪和清理分别受并发上限、每 tick 提交数和批次预算节流。
- 随 JAR 附带的默认配置是一组短阶梯压测：8 / 32 / 64 个移动者（全 `mixed` 模式、32 格/秒），持续 120 / 120 / 180 秒，目标实体数为 4,000 / 8,000 / 16,000。做长时间 10,000 实体稳态压测时，把阶段时长调大，并保留 TPS、失败数、磁盘和 pending 熔断线。

完整默认模板见 [config.yml](src/main/resources/config.yml)，主要配置项如下：

| 配置项 | 作用与约束 |
| --- | --- |
| `world`、`view-distance` | 目标测试世界名与每个逻辑玩家的视距窗口（2 到 16，默认 10；`entity-maximum-spawn-distance-blocks` 必须落在 `view-distance * 16` 以内） |
| `movement-period-ticks` | 逻辑移动和区块窗口的更新周期（1 到 100 tick，默认 10） |
| `team-anchor-radius-blocks` | 宏观测试锚点相对世界中心的分布半径（默认 1536 格，8 个锚点；正式 16 队压测使用 16 个锚点） |
| `stationary-player-separation-blocks` | 同组停留者之间的分散间距（默认 384 格） |
| `layout-switch-interval-seconds` | 集中与分散布局的切换周期，设为 `0` 关闭切换 |
| `stage-walkers`、`stage-duration-seconds` | 各阶段逻辑玩家数（1 到 64，非递减）与持续秒数，两个列表长度必须一致 |
| `stage-modes` | 各阶段模式：`mixed`、`flight` 或 `dwell`（`mixed` 要求该阶段人数为偶数） |
| `stage-speed-blocks-per-second` | 各阶段飞行速度（上限 100 格/秒；`flight` 和 `mixed` 必须大于 0） |
| `stage-target-world-entities` | 各阶段整个目标世界的实体总数目标（0 到 50,000） |
| `max-concurrent-loads`、`max-submissions-per-tick` | 异步区块请求并发上限与每 tick 提交节流 |
| `entity-spawns-per-tick` | 每 tick 补足实体目标的刷怪速率 |
| `limits.*` | 加载总量、pending 队列、失败数、剩余磁盘空间、scheduler TPS 和低 TPS 宽限采样次数的自动熔断阈值 |

`stage-modes`、`stage-speed-blocks-per-second` 和 `stage-target-world-entities` 三个列表的长度必须与 `stage-walkers` 完全一致，配置解析器会直接拒绝任何长度不符或越界的参数并禁用插件。

## 指标与结果判读

运行期间控制台按 `status-interval-seconds` 定期输出 `CHUNK_STRESS STATUS`，结束时输出 `CHUNK_STRESS STOP`，并同步追加写入插件数据目录的 `results.jsonl`。日志里包含成功与失败区块数、pending 数量、全图与受管实体数、区块加载延迟分位数、scheduler TPS 和剩余磁盘空间。

分析瓶颈时不要只看全局均值，要同时采集 Folia 各个 region 的 TPS、MSPT、区块数和实体分布，把整机波动落到具体的热点 region 上。

每次压测只能指向单个独立的测试世界，绝不要拿正在运行或等待换代的三维度比赛世界做压测。单图逻辑压测跑完后，再在隔离世界服上补做宾果飞速与速通猎人双槽并发加一槽热换代联调（记录预热队列和落盘峰值，见 [速通猎人与双槽轮换](../../docs/05-validation/06-lifecycle-regression.md#速通猎人与双槽轮换)），最后配合 64 个协议客户端跑端到端实战验收。
