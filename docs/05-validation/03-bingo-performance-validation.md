# Bingo 容量与性能验证

正式容量基线为 16 队 × 4 人，共 64 个真实参赛连接。先在隔离环境做小规模基线，再做满编、多轮和双槽测试。记录硬件、Folia 版本、地图和插件组合。逻辑移动者只能定位区块或实体瓶颈。

测完单槽基线后按[双槽轮换](06-lifecycle-regression.md#速通猎人与双槽轮换)追加速通猎人。两槽依次换代，按世界 UUID 记录玩家、区块、实体、预生成进度和磁盘峰值。区分比赛所在区域的延迟与后台排队时间，同时检查另一槽的时钟与登录。

先按[功能回归](07-bingo-regression.md)验证判题、计分与世界交还，确认无遗留占用再做容量试验。部署前先阅读 [Worker README](../../world/world-worker/README.md) 和 [跨服架构](../01-getting-started/02-world-remote-architecture.md)。

## 测试准备

记录可复现的环境信息：Core/Worker 的版本或提交、Java 与 Folia 版本、代理与插件列表、CPU 配额、JVM 内存/GC、磁盘与网络、世界边界、预生成范围及脱敏配置。

使用可丢弃的独立世界，准备停止和清理流程。正式世界先完成三维度预生成；重置创建新世界后应重新准备，不能依赖上一局的区块缓存。

Worker 世界边界默认为 16000×16000 格。预生成范围应覆盖允许活动区域、视距边缘及维度传送需求；按实际 world border 核对，不照搬其他部署的半径。

## 两层验证

对照[会话与实体线程](../04-development/10-bingo-development.md#会话与实体线程)记录跨区域移动、重连与退场时的调度拒绝和迟到回调。

| 层次 | 方法 | 覆盖范围 |
| --- | --- | --- |
| 区块和实体压力 | [LoadTest](../../world/world-loadtest/README.md) 的逻辑加载者 | 加载窗口、移动、AI 实体、region 热点和清理 |
| 端到端比赛 | 真实协议客户端或真人 | 网络、追踪、背包/统计观察、UI、代理、Redis、数据库、结算和重置 |

逻辑加载者不是实际玩家，不覆盖完整任务与网络成本。先从低压力阶梯测试起，再运行目标人数的完整比赛。每轮从相同干净地图开始，每次只调整一类参数。

## 调整方向

| 方向 | 操作与判断依据 |
| --- | --- |
| 世界 | 优先预生成，检查安全散布和边界外生成；比赛中不运行预生成工具 |
| 视距 | 在玩法可接受范围内比较 `view-distance` 与 `simulation-distance`；记录任务和飞行体验 |
| 区块 I/O | 查看加载 P95/P99、pending 和磁盘延迟；队列持续增长时先查吞吐瓶颈 |
| Folia 线程 | 按可用 CPU 分配 tick、chunk、I/O、网络和 GC 预算；多 region 饱和才有增加 tick 线程的依据 |
| 空间布局 | 使用实际队伍布局，模拟队友传送、集中采集和重新分散，观察 region 合并 |
| 实体 | 同时查看各 region 数量、AI、掉落物与投射物；不以世界总数替代热点判断 |
| Worker 观察 | 检查每玩家每 tick 合并、已完成任务跳过、UI 刷新合并和心跳 |

视距为 10 时，理想方形窗口为 `(2×10+1)²=441` 区块；视距为 8 时为 289，理论面积减少约 34.5%。实际加载量还取决于重叠、服务端加载规则与区块票据，应以采样为准。

本仓库的 LoadTest 默认使用 8 个宏观锚点、8/32/64 加载者阶梯和 4000/8000/16000 世界实体目标。这些是压测参数，不是正式比赛的推荐实体数，也不代表已达到目标人数的验收结果。

## 必须采集的指标

- Folia：region 数、活跃玩家所在 region 的 TPS/MSPT、chunks、entities 和利用率。
- 区块：load/generate rate、P95/P99、失败、pending、过期请求和票据。
- Worker：任务观察合并率、UI 更新、心跳、outbox、事件序列与 completion 序列。
- Redis/数据库：pending、reclaim、DLQ、重放、事务时延与重复积分。
- 系统：CPU 配额、GC pause、heap/direct memory、磁盘延迟和网络吞吐。

LoadTest 把结果追加到插件数据目录的 `results.jsonl`，日志输出 `CHUNK_STRESS`。保存配置、结果与 profiler 报告，比较同一版本同一场景的重复运行。

## 多轮与回厅后的资源对照

每轮记录开局前、全员到达、峰值、回厅、旧代交还后的同口径样本。比较多轮稳定值，区分暂时峰值、仍在使用的引用和持续增长。

| 进程 | 观测量 | 异常定位 |
| --- | --- | --- |
| Folia | 各区域 tick、加载区块、实体、票据、旧代 UUID 与堆 | 玩家离开后旧代无法退役，先查票据和待完成传送 |
| Node 24 队伍进程 | RSS、堆外缓冲、`WorkerChunkPool` 引用与缓存条目 | 核对 `detachChunkBytes` 分离切片，换维释放列，回厅清空无引用条目 |
| Core / Redis | pending、lag、重试间隔、消费恢复与交还延迟 | 控制超时与阻塞读分别采样，瞬断不得持续刷屏或重复落分 |
| 客户端 | 移动纠正、载具控制重置、投票点击和分批退场 | 过快移动与载具重置为零，同窗口修订不能反复点击 |

## 端到端验收

正式容量和正确性逐项验收。性能数字为初始目标，按实际硬件和已批准的赛事要求记录最终阈值。

| 项目 | 检查目标 |
| --- | --- |
| 时长 | 完整配置比赛时长，加准备、结算和回收。地图未覆盖时默认取 `games.Bingo.rules.default-timer` 的 15 分钟，DAILY 按难度和奇遇取值 |
| 玩家 | 满编必须使用 16 队 × 4 人的真实连接，外部观众单列 |
| Tick | 活跃 region 尽量保持 20 TPS，记录持续低于 18 TPS 的窗口与原因 |
| 区块 | 预生成范围内 P95 小于 1 秒、P99 小于 3 秒，队列不持续增长 |
| 错误 | 无 Watchdog、Folia ownership 错误、加载或生成失败 |
| 开局与到达 | 分别覆盖名册制开局有缺席或晚到成员，以及日常或测试局必需玩家触发到达超时 |
| 玩法 | 卡片、菜单、散布、队友传送、进度、重生、跨维度、旁观与完整 Tab 正常 |
| 积分 | completion 序列连续，重投不重复计分，结果哈希验证成功 |
| 故障 | Redis、Worker、Core、数据库与代理故障可按设计中止或恢复 |
| 回收 | 玩家返回 Core，临时任务/实体/票据释放，本槽进程内换代，三维度全部排空后回收 |
| 第二局 | 重新开局无旧 ownership、旧回调、残留资源或脏世界污染 |

通过逻辑压测后仍需完成此层验收。完成后移除 LoadTest JAR，冻结正式版本和配置。原生包、线程与旁观验证另遵守 [旁观契约](../04-development/03-spectator-visibility-contract.md)。

## 参考资料

- [Folia FAQ](https://docs.papermc.io/folia/faq/)
- [Folia region overview](https://docs.papermc.io/folia/reference/overview/)
- [Paper global configuration](https://docs.papermc.io/paper/reference/global-configuration/)
- [Paper world configuration](https://docs.papermc.io/paper/reference/world-configuration/)
- [Paper profiling](https://docs.papermc.io/paper/profiling/)
