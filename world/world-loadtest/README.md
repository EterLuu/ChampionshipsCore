# Championships World LoadTest

`world/world-loadtest` 是面向隔离 Folia 环境的区块与实体压力测试插件，用于模拟 `worker` 在多玩家分散/集中移动与大量实体下的区块生成、region 热点和 tick 瓶颈。

> 警告：压测会生成并保存大量新区块并主动刷出数万实体，只能在备份完毕、可随时丢弃的隔离 Folia 测试世界运行，严禁装入生产服。停止测试会清理插件生成的实体和 chunk ticket，但已生成的新区块和地形会留在磁盘上。

三层容量验证分工如下（详细方法见 [Bingo 容量与性能验证](../../docs/05-validation/03-bingo-performance-validation.md) 和 [测试层次](../../docs/04-development/02-testing.md#四个验证层次)）：

| 验证层 | 手段 | 能定位的问题 |
| --- | --- | --- |
| 逻辑压力（本插件） | 8 / 32 / 64 个逻辑移动者 + 分阶段实体目标 | 同硬件与地图下的区块加载延迟、磁盘 I/O 与单 region 热点 |
| 64 人协议实战 | [协议客户端](../../harness/protocol-client/README.md) 16 队 × 4 真实连接 | 代理、认证、到场、题卡、重连、计分和世界交还 |
| 双槽并发换代 | Bingo 满编同时并发 DAILY 速通猎人 | 两槽热换代互不阻塞、旧代票据回收与内存稳定 |

源码入口：`WorldLoadTestPlugin` 与 `StressSettings` 位于 `loadtest` 根包，区块窗口与实体布局位于 `loadtest.layout`，延迟直方图位于 `loadtest.metrics`。

## 环境要求与运行方式

需要 Java 25、Folia 26.3 和一个已加载的可丢弃测试世界（默认 `stress`）。从仓库根目录构建：

```bash
mvn -pl world/world-loadtest -am clean package
```

将 `world/world-loadtest/target/championships-world-loadtest-2.0.0-SNAPSHOT.jar` 放进隔离 Folia 的 `plugins/` 并重启（默认 `auto-start: false`）。拥有 `championships.loadtest.admin` 权限的管理员通过以下命令控制：

```text
/chunkstress start
/chunkstress status
/chunkstress stop
```

也可以将 `auto-start` 设为 `true` 让下次启动自动开跑（加载后会自动改回 `false`）。测试结束后停服并删除该 JAR。

## 压力模型与核心配置

插件通过 `stage-walkers` 个逻辑玩家模拟视距区块窗口，并在 `mixed` 阶段让一半高速飞行加载新区块、另一半低速分散承接自然刷怪距离内的实体（70/80 怪物、10/80 动物，开启 AI），周期切换集中与分散布局模拟队友传送。默认配置跑 8 / 32 / 64 移动者与 4,000 / 8,000 / 16,000 实体短阶梯测试。

| 配置项 | 说明 |
| --- | --- |
| `world`、`view-distance`、`movement-period-ticks` | 目标测试世界、每名逻辑玩家的区块视距窗口和移动更新周期 |
| `team-anchor-radius-blocks`、`stationary-player-separation-blocks` | 锚点分布半径与同组停留者间距 |
| `layout-switch-interval-seconds` | 集中与分散布局切换周期（`0` 关闭切换） |
| `stage-walkers`、`stage-duration-seconds`、`stage-modes` | 各阶段移动者数、时长与模式（`mixed`/`flight`/`dwell`，默认 `flight`） |
| `stage-speed-blocks-per-second`、`stage-target-world-entities` | 飞行速度（上限 100 b/s）与全图目标实体数（上限 50,000） |
| `max-concurrent-loads`、`max-submissions-per-tick`、`entity-spawns-per-tick` | 区块加载并发、每 tick 提交节流和刷怪速率 |
| `limits.*` | 加载总量、pending、失败数、磁盘空间和 scheduler TPS 自动熔断阈值 |

## 指标判读

运行日志输出 `CHUNK_STRESS STATUS` / `STOP`（并追加到数据目录 `results.jsonl`），包含加载成功/失败数、pending、实体数、加载延迟分位数、scheduler TPS 和磁盘占用。分析时结合 Folia 各 region 的 TPS/MSPT、区块和实体分布定位具体热点，并按 [双槽轮换回归](../../docs/05-validation/06-lifecycle-regression.md#速通猎人与双槽轮换) 单独补充双槽热换代验证。
