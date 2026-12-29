# 测试体系与验证层次

ChampionshipsCore 的自动化验证按成本和可信范围分为四个层次：静态边界检查、Java 单元测试与隔离集成测试、协议客户端离线回归，以及真实服务端原生验收。不同层次各司其职，上层通过不能替代下层真机验证。完整交付前检查见 [提交与发布检查清单](11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## 四个验证层次

| 验证层次 | 执行入口 | 能证明的范围与边界 |
| --- | --- | --- |
| 静态检查 | `scripts/check-source-layout.py`、`scripts/check-docs.py`、`scripts/check-spectator-contract.py --strict` | 校验模块依赖方向、包布局、文档链接、机器解析表格与旁观源码调用边界，不执行实际玩法逻辑 |
| Java 回归 | 仓库根目录执行 `mvn test` | 覆盖生产入口的规则算法、配置解析与升级、状态机、场地生命周期，以及隔离数据库和 Redis Streams；Bukkit 测试替身不能替代真实服务端行为 |
| Harness 离线回归 | `harness/protocol-client` 下执行 `npm test` 与 `npm run test:scenarios` | 验证协议客户端解析模拟输入、构造游戏动作和断言报告的能力；不连接真实 Minecraft 服务端 |
| 原生服验收 | 使用 Harness 连接隔离的 Paper 26.3、Folia 26.3 和 BungeeCord | 验证真实网络发包、线程归属、地图机制、认证与 UUID 链路、旁观显隐和跨服资源交还 |

需要注意的是，`world/world-loadtest` 是独立的可运行压测插件，Core 中的测试会话管理与 World Worker 的跨模式世界交还也都是正式运行功能，不能因为路径或名称带有 `test` 就把它们当作废弃单测清理。

## 文档与契约测试

以下文档表格与几何约束直接由自动化测试解析和校验，修改对应章节后必须立即复测：

| 检查对象 | 自动化测试入口 | 必须满足的约束 |
| --- | --- | --- |
| [游戏指南](../02-games/01-games.md) | `GameTypeEnumTest` 与 `check-docs.py` | 三列表必须与 `GameTypeEnum` 枚举、命令名和 `message.yml` 显示名一一对应 |
| [游戏接入表](06-game-integration.md#游戏接入表) | `FormalEventMapResolverTest` 与 `check-docs.py` | `## 游戏接入表` 到下一个二级标题之间的七列表必须严格匹配拓扑、内部分区、正式轮次和 DAILY 适配器（其他表格必须放在独立的二级标题下） |
| [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) | `check-docs.py` | 必须完整覆盖全部 23 个枚举且无重复或格式错误的行 |
| 容量与场地几何 | `FormalCapacityTest`、`StartCellsTest`、`BasinMechanismsTest` | 验证满编自动准入容量、安全起始格、机制实体白名单及管理员点名覆盖反例 |

跨多个模块执行定向 `-Dtest=` 时务必加上 `-Dsurefire.failIfNoSpecifiedTests=false`，防止上游模块因没有同名测试而提前报错退出；运行结束后需核对目标模块的 Surefire 报告，确认实际执行数大于 0，零执行或漏跑不能算作验证通过。

## 模块测试归属与夹具组织

全仓包含根 POM 与 13 个 Maven 子模块。JUnit 测试与测试夹具统一放在所属模块的 `src/test/java` 同包下，测试类命名为 `*Test.java`（受 Surefire 默认发现规则和目录检查脚本约束）；跨模块装配和端到端集成测试放在 `core/core-plugin` 的根包或 `integration` 包。运行时与游戏模块在 `test-compile` 阶段生成测试夹具 JAR 供下游在 `test` 作用域引用，夹具绝不会进入生产 JAR。

| 模块 | 测试重点 |
| --- | --- |
| `shared/common` | 二进制协议编解码、不可变快照、状态机与确定性 ID |
| `world/bingo-rules` | 判题规则、计分、排名、重放与结果哈希 |
| `world/minehunt-rules` | 阵营容量与分队、跨维度方向量化、淘汰与结算摘要 |
| `shared/platform-bukkit` | 共享玩家状态、文本模板、跨平台调度和任务观察 |
| `shared/redis` | 流消息编解码、消费组起点、重投次数与死信流 |
| `core/core-spi` | 运行模式、比赛类型枚举与共享能力契约 |
| `core/core-runtime` | 赛程与动态分区、四方言数据库迁移、正式积分 WAL、日常战绩原子写入、玩家身份并发冲突与管理命令 |
| `core/core-games` | 23 项具体玩法、地图模板、编辑器流程与玩法占位符 |
| `core/core-plugin` | 插件启动装配、生命周期依赖图与跨模块集成 |
| `world/world-worker` | 开局清单准入、事件 outbox、实体线程、三维度轮换与资源交还 |
| `auth/auth-bridge`、`auth/auth-proxy` | HMAC 签名、账号事件、游标 ACK、离线缓存回退与维护控制任务 |
| `world/world-loadtest` | 压测配置、逻辑移动者、统计指标与资源清理 |

编写夹具与测试用例时遵循以下约定：

- **复用最小测试工具**：Core 与 Worker 各自在测试 `support` 包中提供 `TestObjects`（用于对象分配、继承字段读写和代理）。只有确需绕过 Bukkit 启动构造器时才使用 `allocate` 并由用例显式建立状态；普通模型类直接调用构造方法。游戏专属夹具留在各自游戏的测试 `support` 包内，不为了几行工具新建跨模块框架。
- **聚焦生产入口与真实副作用**：直接调用生产入口断言返回值与完整状态快照，避免写绕过生产入口的假计算或重复的逐字段 getter 断言。相邻边界、合法与非法值及角色组合尽量整理为参数化输入表并附带清晰上下文，必要时使用 `assertAll` 让同一批场景全部跑完；失败回滚、异步取消、重试幂等和资格失效各自保留独立可定位的用例。
- **控制昂贵计算与全局状态隔离**：同一配置与种子下开销较大的规划只生成一次再检查各项指标，同时仍需覆盖不同配置、独立种子、确定性重放和失败上限，不用跨测试的可变缓存省略校验。替换静态配置时使用 `ConfigurationStateExtension` 保护现场（方法结束恢复到 `BeforeAll` 基线，分组或类结束恢复进入前状态；测试代码应替换配置集合引用，不要原地修改原集合），Bukkit 注册表等全局夹具在 `finally` 或 `@AfterEach` 中恢复。
- **防止遗留字节码干扰**：移动或重命名测试类后执行 `mvn clean test`，清理旧 `.class` 与旧报告。评估覆盖面时看模块、被测行为和场景矩阵，不能把 JUnit 参数化计数本身当作覆盖率依据。

## 场地、会话与动态分区回归

改动场地管理、会话状态机或 `--arena` 分区缩放后，优先运行以下核心回归套件：

| 模块 | 测试套件 | 验证重点 |
| --- | --- | --- |
| `core/core-runtime` | `SubArenaScalingPolicyTest` | 队数与网格、队道数量映射，以及边界、落点和旁观选择严格限制在活动区 |
| `core/core-runtime` | `ArenaSlotManagerTest` | 注册快照、扩容失败回滚、缩容等待、改名回滚、删除与正式赛预留 |
| `core/core-runtime` | `ArenaSlotSessionLifecycleTest` | 完赛、中止与重入只释放原局回调和任务，换名单后对手归属准确 |
| `core/core-runtime` | `ArenaSlotWaitingTest` | 结算留场保护，加载、介绍、轮间与结果期重连，以及旧连接恢复失效 |
| `core/core-runtime` | `MatchProtectionTraitTest` | 交互教学保护、倒计时三轴冻结与 Bingo 重力及坠落救援 |
| `core/core-runtime` | `MultiBoutMatchFlowTest` | 连续赛段时钟保留、旧 tick 失效、决赛独立倒计时与延迟结算 |
| `core/core-games` | `LaserShowdownGridTest`、`FrostbiteGridTest` | 出生池与霜冻正交分席、活动落点与观赛入口，以及激光生成副本保留物理编号 |
| `core/core-games` | `HotyCodyDuskyGridTest`、`TNTRunGridTest` | 分盆与塔楼轮转分布、活动边界，以及两个单人队选 `--arena all` 仍收缩同盆 |

上述四项 `*GridTest` 共用 `PartitionedGridFixture`，以每队 4 人覆盖 2、4、5、8、12、16 支队伍与省略、`auto`、`all`、`2,4` 参数的组合，断言每队覆盖全部启用区、队内各区人数差不超过 1 且样本总人数在各区完全均衡。原生菜单、区块与机制另按 [动态分区与分席](../05-validation/01-game-start-validation.md#动态分区与分席) 验收。

## 隔离数据库与 Redis 集成测试

数据库与 Redis 集成测试会真实建库、建表、写入和删库，只能指向本机临时隔离实例，严禁指向生产库、共享开发库或线上 Redis。MariaDB 和 MySQL 的凭据只通过环境变量 `CC_TEST_DB_USER` 与 `CC_TEST_DB_PASSWORD` 注入，不要写进命令行、脚本或日志。

| Maven 系统属性 | 前置隔离环境 | 覆盖的测试套件与验证内容 |
| --- | --- | --- |
| `-Dtest.postgres.port` | 本机隔离 PostgreSQL 18（当前系统用户可回环连 `postgres` 并建库） | `DatabaseFoundationTest` 分别验证 `public` 与 `cc_core_test` 模式 |
| `-Dtest.mariadb.port`、`-Dtest.mysql.port` | 本机可建删临时库的隔离 MariaDB / MySQL 实例 | 四方言空库建表、重复启动、历史增量升级与业务读写（测试后自动清理 `cc_` 临时库） |
| `-Dtest.mariadb.uri` | 已按 Core 当前表结构初始化的隔离库（含身份唯一键） | `PlayerIdentityConcurrencyTest`：并发首次登录、同名冲突、原行改名、替补转队与 UUID 迁移 |
| `-Dtest.mariadb.scoring.uri` | 可在独立实例建删 `ccrun_` 临时库的 MariaDB 连接 | `ScoreRunIntegrationTest`（积分迁移与重放）、`DailyMatchWriterTest`（多表原子性与回滚重试）、`RemoteWorldStoreTest`（跨服表迁移、归属、顺序与释放） |
| `-Dtest.redis.uri` | 本机隔离 Redis 实例 | `RedisStreamConsumerTest` 与 `RedisMatchTransportTest`（消费组、重投、确认与死信流） |

`DatabaseFoundationTest` 默认无需外部参数即可验证 SQLite 文件库与 WAL 模式；缺少上述端口或连接属性时，对应网络数据库用例会被跳过。执行完整四方言加 Redis 集成回归的示例命令如下（两个 JDBC 地址可指向同一台隔离 MariaDB 实例，格式为 `jdbc:mariadb://...`）：

```bash
mvn -B -ntp clean test \
  -Dtest.postgres.port="$PG_PORT" -Dtest.mysql.port="$MYSQL_PORT" \
  -Dtest.mariadb.port="$MARIADB_PORT" \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"
```

执行后务必检查各模块的 Surefire 报告与跳过原因，确认目标集成用例真正运行而非静默跳过；异常中断后仅清理明确属于本次测试的临时库和进程。业务回归的数据库核对方法见 [生命周期回归](../05-validation/06-lifecycle-regression.md#核对数据库)，Bingo 双服故障矩阵见 [Bingo 回归与排障](../05-validation/07-bingo-regression.md)。

## 协议客户端与原生服验收

`harness/protocol-client` 的测试和模拟场景放在 `src/__tests__/`，共享模拟输入放在 `src/__tests__/support/`。先运行离线回归：

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

`npm run test:scenarios` 按游戏检验客户端动作驱动，其输入与计分包均为本地夹具构造，不能作为真实服务端协议兼容或计分正确性的证据。

涉及真实发包、反射、线程归属、AuthMe/UUID 链路、传送重生、旁观显隐或跨服交还的改动，必须在隔离的 Paper 26.3、Folia 26.3 和实际 BungeeCord 上进行原生验收：

1. 先用 `resident + idle` 建立 64 个常驻 Bot 的连接基线，再对照 [无人测试游戏矩阵](../06-unattended-testing/02-game-test-matrix.md) 加入具体玩法 profile。
2. 客户端注册 `cc:test_telemetry`，服务端 `TestTelemetryChannel` 在发送遥测帧前核对当前连接和租约，以结构化阶段、轮次和角色作为判定依据（详见 [结构化遥测](../06-unattended-testing/01-game-test-research.md#结构化遥测)）。
3. 严格遵守 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)：确认本次会话 ID 和全部租约登记完成后再连接客户端，收齐分片报告后按原会话 ID 停止并确认清理完毕；除全场断言外，还应抽检逐人逐轮的客户端状态、Core 名册、Redis 消费组与世界状态。

## 常用 Maven 测试命令

修改游戏指南或游戏接入表后，校验文档契约测试：

```bash
mvn -B -ntp test -pl core/core-spi,core/core-runtime -am \
  -Dtest="GameTypeEnumTest,FormalEventMapResolverTest" -Dsurefire.failIfNoSpecifiedTests=false
```

按受影响模块连同上游依赖一起测试 Core 和 Worker：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test
```

如果希望反复单独运行 `core-runtime` 或 `core-games` 的测试，可先把上游模块与测试夹具安装到本地仓库（上游变更后需重新安装）：

```bash
mvn -B -ntp -DskipTests -pl core/core-games -am install
mvn -B -ntp test -pl core/core-runtime
mvn -B -ntp test -pl core/core-games
```

定向复现单个测试类：

```bash
mvn -B -ntp -pl core/core-plugin -am test \
  -Dtest=GameStartServiceTest -Dsurefire.failIfNoSpecifiedTests=false
```

重构公共夹具、移动测试或合并前运行全仓干净回归（涵盖认证模块和压测插件）与静态检查：

```bash
mvn -B -ntp clean test
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
```

只有需要交付生产制品时才运行 `mvn -B -ntp clean package`；纯测试或文档修改无需打包、投放更新或重启服务端。
