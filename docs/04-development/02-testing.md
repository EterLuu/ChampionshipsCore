# 测试体系与验证层次

项目从静态检查到真实服务器共有四个验证层次。每一层能发现的问题不同，离线测试通过并不表示玩家在游戏中看到的结果一定正确。

日常修改先运行受影响模块的测试，涉及数据包、线程、传送或跨服流程时再进行原生服验收。合并前的完整要求见 [提交与发布检查清单](11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## 四个验证层次

| 层次 | 执行方式 | 能证明什么 | 不能证明什么 |
| --- | --- | --- | --- |
| 静态检查 | `scripts/` 中的检查脚本 | 模块归属、文档链接、机器解析的表格和旁观调用符合约定 | 功能能够正确运行 |
| Java 测试 | `mvn test` | 规则、配置、状态机、数据库和 Redis 逻辑正确 | Bukkit 替身与真实服务器完全一致 |
| 协议客户端离线测试 | `npm test` 与 `npm run test:scenarios` | 客户端能解析消息、执行动作并生成报告 | 真实服务器接受这些动作 |
| 原生服验收 | 连接隔离的 Paper、Folia 和 BungeeCord | 网络、线程、地图、登录、旁观和跨服流程符合预期 | 未覆盖场景没有问题 |

名称中带有 `test` 的代码不一定只用于单元测试。`world/world-loadtest` 是可运行的压测插件，Core 的测试会话和 World Worker 的世界交还也属于运行时功能，不能当作废弃测试删除。

## 按改动选择测试

| 改动 | 建议验证 |
| --- | --- |
| 游戏规则或计分 | 所属模块测试，加上对应玩法的原生场景 |
| 场地、会话或 `--arena` | [场地、会话与动态分区回归](#场地会话与动态分区回归) |
| SQL、事务或 UUID 迁移 | [隔离数据库与 Redis 集成测试](#隔离数据库与-redis-集成测试) |
| 数据包、传送、旁观或 Folia 线程 | Java 测试，加上 [原生服验收](#协议客户端与原生服验收) |
| 协议客户端 | 两组 Node 离线测试，再连接隔离服务器 |
| 文档中的游戏表格 | [文档与契约测试](#文档与契约测试) |
| 仅修改普通文档 | `python3 scripts/check-docs.py` |

## 文档与契约测试

部分文档会被测试直接读取。修改后要立即执行对应检查。

| 内容 | 检查入口 | 要求 |
| --- | --- | --- |
| [游戏指南](../02-games/01-games.md) | `GameTypeEnumTest`、`check-docs.py` | 三列表与枚举、命令和默认显示名一致 |
| [游戏接入表](06-game-integration.md#游戏接入表) | `FormalEventMapResolverTest`、`check-docs.py` | 七列表与场地结构、正式轮次和自由游玩支持一致 |
| [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) | `check-docs.py` | 完整包含 23 项游戏，不重复 |
| 容量和场地几何 | `FormalCapacityTest`、`StartCellsTest`、`BasinMechanismsTest` | 满编容量、起始格和机制实体满足要求 |

游戏接入表从 `## 游戏接入表` 开始，到下一个二级标题结束。这个范围内不能放入其他表格。

## 模块测试归属与夹具组织

测试放在所属模块的 `src/test/java` 同名包中，类名以 `Test` 结尾。需要多个模块共同参与时，放在 `core/core-plugin` 的根包或 `integration` 包。

| 模块 | 主要验证内容 |
| --- | --- |
| `shared/common` | 消息编解码、不可变快照、状态机和确定性标识 |
| `shared/platform-bukkit` | 玩家状态、文字模板、调度和任务观察 |
| `shared/redis` | 消费组、重试、确认和死信 |
| `world/bingo-rules` | 判题、计分、排名、重放和结果校验 |
| `world/minehunt-rules` | 分队、追踪方向、淘汰和结算 |
| `world/world-worker` | 清单准入、事件发送、实体线程和世界交还 |
| `world/world-loadtest` | 压测配置、统计和资源清理 |
| `core/core-spi` | 游戏类型、运行模式和公共接口 |
| `core/core-runtime` | 赛程、分区、数据库、积分、身份和管理命令 |
| `core/core-games` | 23 项玩法、地图模板、编辑器和占位符 |
| `core/core-plugin` | 启动、依赖顺序和跨模块集成 |
| `auth/auth-bridge`、`auth/auth-proxy` | 签名、同步进度、离线缓存和维护任务 |

`core-runtime` 和 `core-games` 会为下游模块生成测试夹具 JAR。夹具只在测试中使用，不会进入生产插件。

### 编写测试

- **从生产入口开始。** 调用实际方法，检查返回值和产生的副作用。不要在测试中复制一遍算法，再用副本验证自己。
- **夹具保持简单。** 普通模型直接使用构造方法。只有需要绕过 Bukkit 启动过程时，才使用 `TestObjects` 分配对象，并由测试明确设置状态。
- **合并同类输入。** 边界值和角色组合适合参数化测试。失败回滚、取消和重试应保留独立用例，方便定位。
- **控制计算成本。** 同一组配置和种子只生成一次规划，再检查多项结果。仍要覆盖不同种子和生成失败的情况。
- **恢复全局状态。** 替换静态配置时使用 `ConfigurationStateExtension`。应替换整个集合，不要直接修改原集合。Bukkit 注册表等状态在 `finally` 或 `@AfterEach` 中恢复。

移动或重命名测试后执行干净构建，避免 Surefire 运行旧字节码。参数化测试的数量不代表覆盖范围，评审时应看实际行为和场景。

## 场地、会话与动态分区回归

修改场地分配、会话生命周期或 `--arena` 后，先运行以下测试：

| 模块 | 测试 | 重点 |
| --- | --- | --- |
| `core-runtime` | `SubArenaScalingPolicyTest` | 按队伍数启用分区，落点和旁观不会进入未启用区域 |
| `core-runtime` | `ArenaSlotManagerTest` | 注册、扩缩容、重命名、失败回滚和赛事预留 |
| `core-runtime` | `ArenaSlotSessionLifecycleTest` | 结束和中止只清理当前会话，换名单后归属正确 |
| `core-runtime` | `ArenaSlotWaitingTest` | 加载、介绍、轮间和结算期间的重连 |
| `core-runtime` | `MatchProtectionTraitTest` | 教学保护、倒计时冻结和坠落救援 |
| `core-runtime` | `MultiBoutMatchFlowTest` | 多回合计时、旧任务失效和延迟结算 |
| `core-games` | `LaserShowdownGridTest` | 出生点分配和副本编号 |
| `core-games` | `FrostbiteGridTest` | 四区分席、落点和观赛入口 |
| `core-games` | `HotyCodyDuskyGridTest` | 分盆、活动边界和人数不足时的合并 |
| `core-games` | `TNTRunGridTest` | 塔楼轮转和活动边界 |

四项网格测试共用 `PartitionedGridFixture`。它以每队 4 人为基础，覆盖 2、4、5、8、12、16 支队伍，以及省略参数、`auto`、`all` 和 `2,4`。测试要求各区总人数均衡，每支队伍在各区的人数最多相差 1 人。

离线测试不能检查真实区块、菜单和机制。原生步骤见 [动态分区与分席](../05-validation/01-game-start-validation.md#动态分区与分席)。

## 隔离数据库与 Redis 集成测试

> [!WARNING]
> 这些测试会真实创建和删除数据库。只能连接本机临时实例，绝不能指向生产库、共享开发库或线上 Redis。

SQLite 测试不需要额外参数。其他测试通过 Maven 属性启用，没有设置时会跳过。

| Maven 属性 | 环境要求 | 验证内容 |
| --- | --- | --- |
| `-Dtest.postgres.port` | 本机 PostgreSQL，当前系统用户可以创建数据库 | `DatabaseFoundationTest`，包括默认模式和 `cc_core_test` 模式 |
| `-Dtest.mariadb.port` | 可以创建和删除临时库的 MariaDB | 建表、重复启动、结构升级和业务读写 |
| `-Dtest.mysql.port` | 可以创建和删除临时库的 MySQL | 同上 |
| `-Dtest.mariadb.uri` | 已初始化 Core 表结构的隔离库 | `PlayerIdentityConcurrencyTest`，包括并发登录、改名和 UUID 迁移 |
| `-Dtest.mariadb.scoring.uri` | 可以创建和删除临时库的 MariaDB 连接 | `ScoreRunIntegrationTest`、`DailyMatchWriterTest`、`RemoteWorldStoreTest` |
| `-Dtest.redis.uri` | 本机 Redis | `RedisStreamConsumerTest`、`RedisMatchTransportTest` |

MariaDB 和 MySQL 的账号通过环境变量 `CC_TEST_DB_USER` 和 `CC_TEST_DB_PASSWORD` 提供。不要把密码写进命令、脚本或日志。

准备好隔离实例后，执行完整集成测试：

```bash
mvn -B -ntp clean test \
  -Dtest.postgres.port="$PG_PORT" \
  -Dtest.mysql.port="$MYSQL_PORT" \
  -Dtest.mariadb.port="$MARIADB_PORT" \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"
```

两个 JDBC 地址可以指向同一个 MariaDB 实例，格式为 `jdbc:mariadb://...`。结束后检查 Surefire 报告，确认集成测试没有被跳过。测试异常中断时，只清理能够确认属于本次运行的临时库和进程。

比赛数据的核对方法见 [生命周期回归](../05-validation/06-lifecycle-regression.md#核对数据库)，双服故障场景见 [Bingo 回归与排障](../05-validation/07-bingo-regression.md)。

## 协议客户端与原生服验收

先运行不需要服务器的测试：

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

场景测试使用本地构造的输入和计分消息，只能验证客户端自身。协议客户端的安装和参数见 [使用说明](../../harness/protocol-client/README.md)。

以下改动必须在隔离的 Paper、Folia 和 BungeeCord 中验收：

- 数据包、反射或 Folia 线程。
- AuthMe、UUID 或代理转发。
- 传送、死亡、重生、旁观和实体显隐。
- 跨服入场、重连、结果回传和世界交还。

验收时按以下步骤进行：

1. 创建测试会话，确认本次会话标识和全部租约已经登记。
2. 用 `resident` 模式和 `idle` 动作连接 64 个 Bot，先确认登录和连接稳定。
3. 按 [无人测试游戏矩阵](../06-unattended-testing/02-game-test-matrix.md) 选择玩法动作并开始比赛。
4. 根据 `cc:test_telemetry` 判断阶段、轮次和角色，不要从标题或聊天文字推断。字段见 [结构化遥测](../06-unattended-testing/01-game-test-research.md#结构化遥测)。
5. 收齐所有客户端报告，再用同一会话标识停止测试。
6. 确认会话已经清理，并抽查 Core 名册、积分、Redis 消费组和世界状态。

自动化程序调用 Core 时遵守 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)。总体断言通过后，仍要抽查单个玩家在各轮的状态，避免总数正确而个别席位出错。

## 常用 Maven 测试命令

检查游戏指南和接入表：

```bash
mvn -B -ntp test -pl core/core-spi,core/core-runtime -am \
  -Dtest="GameTypeEnumTest,FormalEventMapResolverTest" \
  -Dsurefire.failIfNoSpecifiedTests=false
```

测试 Core、World Worker 和上游依赖：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test
```

只运行一个测试类：

```bash
mvn -B -ntp -pl core/core-plugin -am test \
  -Dtest=GameStartServiceTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

`-Dsurefire.failIfNoSpecifiedTests=false` 可以避免上游模块因没有同名测试而失败。执行后要确认目标模块的测试数量大于 0，否则可能是类名写错了。

需要反复测试 `core-runtime` 或 `core-games` 时，可以先把依赖安装到本地仓库。上游代码变化后需要重新安装。

```bash
mvn -B -ntp -DskipTests -pl core/core-games -am install
mvn -B -ntp test -pl core/core-runtime
mvn -B -ntp test -pl core/core-games
```

合并前运行全部 Java 测试和静态检查：

```bash
mvn -B -ntp clean test
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
```

只有准备交付插件时才需要执行 `mvn -B -ntp clean package`。
