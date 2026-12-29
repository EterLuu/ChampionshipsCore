# Championships World LoadTest

`world/world-loadtest` 是面向隔离 Folia 环境的区块窗口与实体压力测试插件，用于模拟 `worker` 在多玩家高速探图、分组聚集与大量生物活跃下的区块生成、region 热点和 tick 调度瓶颈。

> [!WARNING]
> 本插件会在目标世界生成并落盘大量新区块，并主动刷出数万带 AI 的实体，**只能在已备份且可随时丢弃的隔离 Folia 测试世界中运行，严禁装入任何生产服**。停止压测会清理插件生成的实体和 chunk ticket，但压测过程中新生成的区块与地形会永久留在磁盘上。

完整的容量验证分为三层，每层解决不同的问题，报告结果时应分开记录（详细验收标准见 [Bingo 容量与性能验证](../../docs/05-validation/03-bingo-performance-validation.md) 和 [四个验证层次](../../docs/04-development/02-testing.md#四个验证层次)）：

| 验证层 | 测试手段 | 能定位的问题 |
| --- | --- | --- |
| 逻辑压力（本插件） | 8 / 32 / 64 个逻辑移动者配合分阶段实体目标 | 同硬件与地图下的区块加载延迟、磁盘 I/O 与单个 region 热点 |
| 64 人真实协议压测 | [协议客户端](../../harness/protocol-client/README.md) 模拟 16 队 × 4 名真实连接 | 代理转发、认证、到场、题卡、断线重连、计分与世界交还 |
| 双槽并发换代 | 满编 Bingo 期间并发运行 DAILY 速通猎人 | 两槽热换代互不阻塞、旧代区块票据回收与多轮内存稳定 |

需要明确的是，64 个逻辑移动者只能暴露世界生成与 region 调度瓶颈，**不能替代真实 64 席准入和客户端发包预算验收**。

源码结构非常精简：`WorldLoadTestPlugin` 与 `StressSettings` 位于 `loadtest` 根包，区块视距窗口、锚点布局与自然刷怪分布位于 `loadtest.layout`，加载延迟直方图位于 `loadtest.metrics`。

## 环境要求与运行方式

需要 Java 25、与项目 API 匹配的 Folia 26.3、Maven，以及一个已加载且可随时丢弃的测试世界（默认名称 `stress`，可在配置中通过 `world` 指定）。

从仓库根目录构建：

```bash
mvn -pl world/world-loadtest -am clean package
```

将产物 `world/world-loadtest/target/championships-world-loadtest-2.0.0-SNAPSHOT.jar` 临时放进隔离测试服的 `plugins/` 并重启。默认 `auto-start: false`，由拥有 `championships.loadtest.admin` 权限的管理员通过命令手动启停：

```text
/chunkstress start
/chunkstress status
/chunkstress stop
```

如果需要重启后无人值守开跑，可以把 `auto-start` 临时改为 `true`；插件启动加载后会自动把它写回 `false`，避免后续误触发。首次使用建议先从低负载阶段开始，确认目标世界名、磁盘熔断阈值和 `/chunkstress stop` 清理都正常后再逐步加压。配置模板里的超高实体目标是压测输入上限，不代表正式服的容量承诺。测试结束并导出日志后，停服删除该 JAR。

## 压力模型与关键配置

插件通过 `stage-walkers` 个逻辑玩家模拟视距区块窗口，重点还原 Folia 的异步区块加载与多区域调度负载：

- 在 `mixed` 阶段，一半逻辑玩家以 `stage-speed-blocks-per-second` 高速飞行持续触发新区块生成，另一半停留或低速分散，在自然刷怪环带内承接活跃实体。
- 可以通过切换周期在“集中”与“分散”布局间交替，模拟真实对局中队友菜单传送汇合后再次分头探索的波峰。
- 实体按 70/80 怪物与 10/80 动物的比例轮换生成并开启 AI，目标是控制整个测试世界的总实体数，达标后停止补充；区块加载、刷怪和清理分别受并发上限、每 tick 提交数和批次预算节流。
- 随 JAR 附带的默认配置是一组短阶梯测试（8 / 32 / 64 移动者，对应 4,000 / 8,000 / 16,000 实体）。做长时间 10,000 实体稳态压测时，单独调大阶段时长并保留 TPS、失败数、磁盘和 pending 熔断线。

| 配置项 | 作用与约束 |
| --- | --- |
| `world`、`view-distance` | 目标测试世界名与每个逻辑玩家的区块视距窗口 |
| `movement-period-ticks` | 逻辑移动和区块窗口的更新周期（tick） |
| `team-anchor-radius-blocks` | 8 个宏观测试锚点相对世界中心的分布半径（正式 16 队压测使用 16 个锚点） |
| `stationary-player-separation-blocks` | 同组停留者之间的分散间距 |
| `layout-switch-interval-seconds` | 集中与分散布局的切换周期，设为 `0` 关闭切换 |
| `stage-walkers`、`stage-duration-seconds` | 各阶段逻辑玩家数与持续秒数，两个列表长度必须一致 |
| `stage-modes` | 各阶段模式：`mixed`、`flight` 或 `dwell`（留空默认全 `flight`） |
| `stage-speed-blocks-per-second` | 各阶段飞行者移动速度（上限 100 格/秒） |
| `stage-target-world-entities` | 各阶段整个目标世界的实体总数上限（最大 50,000） |
| `max-concurrent-loads`、`max-submissions-per-tick` | 异步区块请求并发上限与每 tick 提交节流 |
| `entity-spawns-per-tick` | 每 tick 补足实体目标的刷怪速率 |
| `limits.*` | 加载总量、pending 队列、失败数、剩余磁盘空间和 scheduler TPS 的自动熔断阈值 |

`stage-modes`、`stage-speed-blocks-per-second` 与 `stage-target-world-entities` 只要非空，长度就必须与 `stage-walkers` 严格一致；解析器会直接拒绝任何越界值。

## 指标与结果判读

运行期间控制台会定期输出 `CHUNK_STRESS STATUS` 与结束时的 `CHUNK_STRESS STOP`（同时追加写入插件数据目录的 `results.jsonl`），涵盖成功与失败区块数、pending 数量、全图与受管实体数、区块加载延迟分位数、scheduler TPS 和磁盘占用。分析瓶颈时不要只看全局均值，应同步采集 Folia 各个 region 的 TPS、MSPT、区块数与实体分布，把整机波动落到具体的热点 region 上。

每次压测只能指向单个独立的已加载测试世界，绝不要把正在运行或等待换代的三维度比赛世界当成压测目标。单图逻辑压测完成后，还需在隔离 `worker` 中补做“Bingo 与速通猎人双槽并发 + 一槽热换代”的联调（记录预热队列与落盘峰值，见 [速通猎人与双槽轮换](../../docs/05-validation/06-lifecycle-regression.md#速通猎人与双槽轮换)），最后再配合 64 个协议客户端跑完端到端实战验收。
