# 测试体系与验证层次

ChampionshipsCore 的验证分为静态检查、Java 单元测试、隔离数据库/Redis 集成测试、协议客户端回归和原生服验收五个层次。不同层次解决不同问题，上层测试通过不代表可以省略下层真机验证。完整发布命令见 [提交与发布检查清单](11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## 四个验证层次

| 层次 | 执行入口 | 能验证的内容 |
| --- | --- | --- |
| 静态检查 | `scripts/check-source-layout.py`、`check-docs.py`、`check-spectator-contract.py --strict` | 模块依赖方向、包布局、文档链接、机器读取表和旁观源码边界 |
| Java 回归 | 根目录 `mvn test` | 规则算法、配置解析与升级、赛程状态机、隔离数据库和 Redis 流 |
| Harness 离线回归 | `harness/protocol-client` 下 `npm test` 与 `npm run test:scenarios` | 协议包解析、23 项游戏动作脚本和报告断言（不连真实服务端） |
| 原生服验收 | Harness 连接隔离 Paper 26.3 / Folia 26.3 / BungeeCord | 真实网络发包、线程归属、地图机制、身份链路、旁观和跨服交还 |

注意 `world/world-loadtest` 是独立压测插件，Core 的测试会话和 Worker 的资源交还也都是正式运行功能，不属于废弃测试代码。

## 文档与契约测试

以下文档表格直接受自动化测试校验，修改后务必重跑：

| 文档 | 自动化校验 | 约束 |
| --- | --- | --- |
| [游戏指南](../02-games/01-games.md) | `GameTypeEnumTest` 与 `check-docs.py` | 三列表必须与 `GameTypeEnum` 枚举、命令名及 `message.yml` 显示名一一对应 |
| [游戏接入表](06-game-integration.md#游戏接入表) | `FormalEventMapResolverTest` 与 `check-docs.py` | `## 游戏接入表` 下七列表必须匹配拓扑、内部分区、轮换和 DAILY 适配器（其他表另起二级标题） |
| [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) | `check-docs.py` | 必须完整覆盖全部 23 个枚举且无重复行 |
| 容量与几何 | `FormalCapacityTest`、`StartCellsTest`、`BasinMechanismsTest` | 验证满编容量、安全起点和机制实体白名单 |

跨模块跑定向 `-Dtest=` 时加上 `-Dsurefire.failIfNoSpecifiedTests=false`，并确认目标模块的 Surefire 报告实际执行数大于 0。

## 模块测试归属与编写约定

JUnit 测试与夹具统一放在所属模块的 `src/test/java` 同包下（命名 `*Test.java`），跨模块集成测试放在 `core/core-plugin` 根包或 `integration` 包，测试夹具不进入生产 JAR。Core 和 Worker 各自在测试 support 包提供 `TestObjects`（能正常构造的对象直接 `new`，仅在绕过 Bukkit 构造器时使用 `allocate`）。Harness 测试位于 `src/__tests__/`，共享模拟输入位于 `src/__tests__/support/`。

| 模块 | 测试重点 |
| --- | --- |
| `shared/common` | 二进制协议编解码、不可变快照、状态机和确定性 ID |
| `world/bingo-rules` / `world/minehunt-rules` | 计分、排名、重放哈希、阵营分队、方向量化和结算 |
| `shared/platform-bukkit` | 共享玩家状态、文本模板、跨平台调度和任务观察 |
| `shared/redis` | 流编解码、消费组、重投次数和死信流 |
| `core/core-spi` / `core-runtime` / `core-games` / `core-plugin` | 枚举契约、赛程与分区、四方言数据库、积分 WAL、日常战绩、身份并发、玩法和插件装配 |
| `world/world-worker` | 清单准入、事件 outbox、实体线程、世界轮换与交还 |
| `auth/auth-bridge` / `auth/auth-proxy` | HMAC 签名、账号事件、ACK 游标、准入回退和维护任务 |
| `world/world-loadtest` | 压测配置、逻辑移动者、统计指标和清理 |

编写测试时的几条实用准则：

- 边界值、非法输入和角色组合尽量写成参数化输入表并附带清晰错误提示，必要时用 `assertAll`。
- 直接调用生产入口验证真实返回值和副作用，不写绕过生产入口的假计算；失败回滚、超时、迟到回调和重入单独成例。
- 替换静态配置时使用 `ConfigurationStateExtension` 保护状态（替换引用而非原地修改原集合）；Bukkit 或其他全局夹具在 `finally` / `@AfterEach` 恢复。
- 移动或重命名测试类后跑 `mvn clean test`，防止旧 `.class` 干扰。

## 场地、会话与动态分区回归

| 模块 | 测试套件 | 覆盖重点 |
| --- | --- | --- |
| `core/core-runtime` | `SubArenaScalingPolicyTest` | 队数与网格/队道对应、活动区边界与旁观选择 |
| `core/core-runtime` | `ArenaSlotManagerTest` | 注册快照、扩容缩容、改名回滚、删除与正式赛预留 |
| `core/core-runtime` | `ArenaSlotSessionLifecycleTest` | 完赛、中止与重入只清理原局回调，换名单后对手归属准确 |
| `core/core-runtime` | `ArenaSlotWaitingTest` | 结算留场、各阶段重连与旧连接失效 |
| `core/core-runtime` | `MatchProtectionTraitTest` | 交互教学保护、倒计时三轴冻结与 Bingo 坠落救援 |
| `core/core-runtime` | `MultiBoutMatchFlowTest` | 连续赛段时钟、旧 tick 失效和决赛延迟结算 |
| `core/core-games` | `LaserShowdownGridTest`、`FrostbiteGridTest`、`HotyCodyDuskyGridTest`、`TNTRunGridTest` | 共用 `PartitionedGridFixture` 覆盖 2/4/5/8/12/16 队与 `auto`/`all`/`2,4` 组合的分席均衡和落点 |

## 隔离数据库与 Redis 集成测试

以下集成测试会真实建表、写入和删库，只能指向本机隔离实例（严禁连线上或共享库）。MariaDB / MySQL 凭据通过环境变量 `CC_TEST_DB_USER` 和 `CC_TEST_DB_PASSWORD` 注入：

| Maven 属性 | 前置环境 | 验证套件 |
| --- | --- | --- |
| `-Dtest.postgres.port` | 本机隔离 PostgreSQL 18（当前系统用户可连 `postgres` 并建库） | `DatabaseFoundationTest`（分别测 `public` 和 `cc_core_test`） |
| `-Dtest.mariadb.port` / `-Dtest.mysql.port` | 本机隔离 MariaDB / MySQL（可建删临时库） | 四方言建库、升级与幂等写入 |
| `-Dtest.mariadb.uri` | 按当前 schema 初始化的隔离库 | `PlayerIdentityConcurrencyTest`（并发建档、同名冲突、改名、替补与迁移） |
| `-Dtest.mariadb.scoring.uri` | 可建删 `ccrun_` 临时库的隔离实例 | `ScoreRunIntegrationTest`、`DailyMatchWriterTest`、`RemoteWorldStoreTest` |
| `-Dtest.redis.uri` | 本机隔离 Redis | `RedisStreamConsumerTest`、`RedisMatchTransportTest` |

`DatabaseFoundationTest` 默认自带 SQLite 文件库与 WAL 验证。完整四方言加 Redis 集成测试命令示例：

```bash
mvn -B -ntp clean test \
  -Dtest.postgres.port="$PG_PORT" -Dtest.mysql.port="$MYSQL_PORT" \
  -Dtest.mariadb.port="$MARIADB_PORT" \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"
```

注意检查 Surefire 报告确认没有因缺少属性而悄悄跳过目标集成测试。

## 协议客户端与原生验收

协议客户端离线测试：

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

在隔离 Paper 26.3、Folia 26.3 和 BungeeCord 联调时，先用 `resident + idle` 验证 64 连接基础链路，再按 [无人测试游戏矩阵](../06-unattended-testing/02-game-test-matrix.md) 跑具体游戏动作和阶段故障注入；遥测与 RCON 协议见 [无人测试设计](../06-unattended-testing/01-game-test-research.md)。

## 常用 Maven 测试命令

校验文档契约表：

```bash
mvn -B -ntp test -pl core/core-spi,core/core-runtime -am \
  -Dtest="GameTypeEnumTest,FormalEventMapResolverTest" -Dsurefire.failIfNoSpecifiedTests=false
```

按影响模块测试 Core 和 Worker：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test
```

单测某个具体类：

```bash
mvn -B -ntp -pl core/core-plugin -am test \
  -Dtest=GameStartServiceTest -Dsurefire.failIfNoSpecifiedTests=false
```

全仓干净回归与静态检查：

```bash
mvn -B -ntp clean test
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
```
