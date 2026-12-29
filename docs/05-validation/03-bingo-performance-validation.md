# Bingo 容量与性能验证

正式容量基线为 16 队 × 4 人（64 个真实连接）。建议先在隔离环境跑通 [Bingo 功能回归](07-bingo-regression.md) 确保无功能或交还缺陷，再用逻辑压测定位区块和实体瓶颈，最后执行 64 人满编多轮及双槽并发验证。跨服拓扑见 [worker 跨服架构](../01-getting-started/02-world-remote-architecture.md) 与 [World Worker 说明](../../world/world-worker/README.md)。

## 两层压测分工

| 层次 | 工具 | 验证目标 |
| --- | --- | --- |
| 区块与实体压力 | [World LoadTest](../../world/world-loadtest/README.md) 逻辑加载者（8 / 32 / 64 阶梯，4000 / 8000 / 16000 实体目标） | 定位单 region 热点、区块加载 P95/P99、磁盘 I/O 与实体 AI 负载 |
| 64 人端到端比赛 | `harness/protocol-client` 或真人连接（满编后叠加 [双槽速通猎人](06-lifecycle-regression.md#速通猎人与双槽轮换)） | 验证真实网络追踪、背包/统计扫描、UI 合并、代理转服、Redis、数据库和双槽热换代 |

逻辑加载者不产生真实网络发包和任务扫描，不能代替 64 连接端到端验收。每次调优只改一类参数，从同一干净预热世界起跑并记录硬件、Folia 版本、JVM/GC 和脱敏配置。

## 关键调优方向

- **世界与视距**：开赛前完成三维度预生成（Bingo 默认边界 16000×16000），比赛期间不跑预生成；在玩法可接受范围内对比 `view-distance` 和 `simulation-distance`（例如视距从 10 降到 8 理论窗口区块从 441 降至 289，减少约 34.5%）。
- **Folia 线程与空间分布**：按可用 CPU 合理划分 tick、chunk、I/O、网络和 GC 线程；注意 Folia 并行收益依赖玩家空间分散，单 region 扎堆热点无法靠单纯加 tick 线程解决。
- **采集指标**：同步采集 Folia 各 region 的 TPS/MSPT/chunks/entities、区块加载 P95/P99 与 pending、Worker 观察合并率与 outbox 序号、Redis pending/DLQ、数据库事务耗时、JVM GC 与堆外内存，以及 Node 客户端的 RSS、`detachChunkBytes` 和 `WorkerChunkPool` 引用数（每轮开局前、到达后、峰值、回厅后和换代后同口径对比）。

## 满编端到端验收标准

| 指标 | 验收目标 |
| --- | --- |
| 规模与时长 | 16 队 × 4 人完整连接跑完默认 15 分钟（`games.Bingo.rules.default-timer`）加准备、结算和回收 |
| 服务端帧率 | 活跃 region 保持接近 20 TPS，无 Watchdog、Folia ownership 报错或区块加载失败 |
| 区块加载 | 预生成范围内 P95 < 1 秒、P99 < 3 秒，pending 队列不持续堆积 |
| 客户端与协议 | `moved too quickly` 和载具控制重置均为 0，多轮回厅后 Node 内存与共享块池无持续泄漏 |
| 完整性与双槽 | 完成序号连续、结果哈希一致、重投不重复加分；一槽换代时另一槽比赛流畅无卡顿，旧三维度排空回收、第二局干净启动 |

完成压测后从服务器卸载 LoadTest JAR。更多性能调优参考 [Folia FAQ](https://docs.papermc.io/folia/faq/)、[Folia region overview](https://docs.papermc.io/folia/reference/overview/)、[Paper global configuration](https://docs.papermc.io/paper/reference/global-configuration/)、[Paper world configuration](https://docs.papermc.io/paper/reference/world-configuration/) 与 [Paper profiling](https://docs.papermc.io/paper/profiling/)。
