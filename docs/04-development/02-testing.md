# 测试体系与验证层次

按[提交与发布清单](11-engineering-constraints-and-standards.md#八提交与发布检查清单)选择验证范围。根项目与 13 个子模块组成 14 项 Maven reactor。JUnit 跟随生产包，Node 24 客户端单独验证。

## 文档与契约回归

| 修改对象 | 机器检查 | 补充证据 |
| --- | --- | --- |
| 游戏指南 | `GameTypeEnumTest` 读取三列游戏表，`check-docs.py` 对照显示名 | 名称、命令与 PascalCase 一一对应 |
| 接入表 | `FormalEventMapResolverTest` 从“游戏接入表”二级标题读取到下一二级标题 | 七列含拓扑、内部分区、轮次和 DAILY；其他表另起二级标题 |
| 恢复表 | `check-docs.py` 对照 22 个枚举和重复行 | 每个角色在同轮、跨轮和结束后各验一次 |
| 模板与容量 | `FormalCapacityTest`、`StartCellsTest`、`BasinMechanismsTest` | 磁盘复验、满编自动准入和管理员点名反例 |

定向 `mvn test` 跨多个模块时加 `-Dsurefire.failIfNoSpecifiedTests=false`，避免没有指定类的依赖模块提前终止。核对目标模块 Surefire 报告，缺类或零执行不能计为验证通过。

## 验证层次

| 层次 | 入口 | 能证明的范围 |
| --- | --- | --- |
| 静态检查 | `scripts/check-source-layout.py`、`scripts/check-docs.py`、`scripts/check-spectator-contract.py --strict` | 目录、引用和源码接入约束，不执行游戏 |
| Java 回归 | 根目录 Maven `test` | 生产入口的算法、配置、接入和隔离生命周期；Bukkit 替身不等于原生服 |
| Harness 回归 | `harness/protocol-client` 内 `npm test` 与 `npm run test:scenarios` | 客户端处理模拟输入、构造动作和判定报告；不连接 Minecraft 服 |
| 原生验收 | Harness 连接隔离测试服 | 真实协议、线程、地图机制、身份和跨服生命周期，按对应验证矩阵执行 |

`world/world-loadtest` 是可运行的压测插件，Core 的测试会话和 Worker 的跨模式资源交还也是运行功能。不能因为名称含 test 就把它们当作废弃 JUnit 工程删除。压测、协议客户端和单元测试各有职责，不相互代替。

## 归属

| 模块 | 重点 |
| --- | --- |
| shared/common | 协议编解码、不可变快照、状态机与确定性 ID |
| world/minehunt-rules | 阵营容量与小队、跨维度追踪、淘汰与结算摘要 |
| world/bingo-rules | 计分、排名、重放和结果哈希 |
| shared/platform-bukkit | 共享状态、文本、调度和任务机制 |
| shared/redis | 消息编解码、消费组起点、重投次数和死信 |
| Core 正式赛积分 | 迁移、历史与测试成绩隔离、重复投递、撤销后重放、跨届导入回滚和重开 |
| Core 日常战绩 | 整批写入、部分重放、提交应答丢失、快照发布与排行榜 |
| Core 身份并发 | 首次登录去重、同名冲突、原行改名、UUID 迁移和替补转队 |
| world/world-worker | manifest 接入、观察、停止、outbox 和世界生命周期 |
| core/core-spi | 运行模式、比赛类型和共享契约 |
| core/core-runtime | DAILY、赛程、持久化与管理入口 |
| core/core-games | 游戏、地图、编辑器与玩法占位符 |
| core/core-plugin | 插件入口、生命周期与跨模块集成 |
| auth/auth-bridge / auth/auth-proxy | 签名、账号事件、准入、身份解析、维护与故障回退 |
| world/world-loadtest | 压力配置、逻辑加载者、指标与资源清理 |

JUnit 与夹具仅放各模块 `src/test/java`，与被测类同包。测试类使用 `*Test.java`，由父 POM 固定版本的 Surefire 发现；目录检查会拒绝无法被默认规则发现的测试文件。共享夹具使用测试 support 包。运行时与游戏模块在 test-compile 阶段生成夹具 JAR，下游仅通过 test 作用域引用。跨模块集成测试放在 `core/core-plugin` 的根包或 `integration` 包，夹具不进入生产 JAR。

Core 和 Worker 的对象分配、继承字段查找、字段设置和接口代理分别复用各自测试 support 包的 `TestObjects`。只有绕过 Bukkit 启动构造器确有必要时才使用 `allocate`，所需状态由用例显式建立；可以正常构造的模型直接调用构造器。游戏专属夹具继续留在该游戏的测试 support 包，不新建跨模块测试框架或生产依赖来共享几行工具。

Harness 的测试与模拟场景放在 `src/__tests__/`，共享模拟输入放在其 `support/` 子目录。`npm run test:scenarios` 按游戏分别报告客户端场景，输入和计分包均为夹具构造，不作为真实游戏积分或服务器协议兼容证据。

测试按被测生产类归属。消息格式、跨服序列化、命令解析、排名窗口和占位符使用各自的测试类；同一功能下的多个小模型可用明确命名的 `@Nested` 分组。需要配置或注册表替身的夹具只作用于依赖它们的分组，不能让纯模型测试一起修改全局状态。

## 用例设计与覆盖

JUnit 报告中的数量是执行次数，参数化方法按每种游戏或输入分别计数。评估覆盖时记录模块、被测行为与输入场景，不能仅依据执行数量。

- 同一接口的相邻输入、上下界、合法/非法值和角色组合集中为输入表，给断言附上输入上下文。整理用例时保留有效输入，必要时使用 `assertAll`，避免前一个场景失败后其余场景未运行。
- 同一配置和种子下的昂贵计划只生成一次，再检查配额、难度、镜像、时间和相邻关卡；不同配置、独立种子、确定性重放和失败上限仍分别覆盖，不用跨测试的可变缓存省略计算。
- 完整记录、集合或输出能表达契约时，使用完整预期值相等，避免重复的逐字段 getter、大小和 `contains` 断言。固定常量与对应行为一起验证。
- 通过被测入口验证输出和副作用。纯假设轨迹、与实现重复的计算、未调用生产入口的断言不能证明运行行为；原生包、碰撞、线程和生命周期按对应契约验收。
- 失败回滚、异步取消、重试幂等、资格和生命周期拥有独立失败原因，保持可单独定位。Core 与 Worker 的共享算法在所属模块验证，两端仍保留各自接入、身份及呈现检查。
- 逐游戏启动和必要的 Paper/Folia 原生验证不因数量较多而删减；参数化覆盖必须包含全部适用 `GameTypeEnum`。

逐项审查清单、统计和单次测试日志放在 `/tmp`。移动或重命名测试类后执行 clean test，避免旧测试 class 和旧报告混入结果。只修改测试和文档不需要投放更新包或重启服务器。

## 场地、会话与动态分区回归

| 模块 | 套件 | 断言重点 |
| --- | --- | --- |
| `core/core-runtime` | `SubArenaScalingPolicyTest` | 队数与网格、队道数量对应，边界、落点和旁观选择只取活动区 |
| `core/core-runtime` | `ArenaSlotManagerTest` | 注册快照、扩容失败、缩容、改名回滚、删除与正式赛保留 |
| `core/core-runtime` | `ArenaSlotSessionLifecycleTest` | 完赛、中止、重入只释放原局的回调和任务，换名单后对手归属仍正确 |
| `core/core-runtime` | `ArenaSlotWaitingTest` | 各游戏结算前留场，加载、介绍、轮间和结果期重连，旧连接恢复失效 |
| `core/core-runtime` | `MatchProtectionTraitTest` | 交互教学伤害保护、倒计时三轴冻结、Bingo 重力与坠落救援 |
| `core/core-runtime` | `MultiBoutMatchFlowTest` | 连续赛段保留时钟、旧 tick 失效、决赛独立倒计时与延迟结算 |
| `core/core-games` | `LaserShowdownGridTest`、`FrostbiteGridTest` | 出生池与霜冻分席、活动落点和观赛目的地，激光生成副本保留物理编号 |
| `core/core-games` | `HotyCodyDuskyGridTest`、`TNTRunGridTest` | 分盆与塔楼出生分布、活动范围，两个单人队即使选全部也同盆 |

四个 `*GridTest` 共用 `PartitionedGridFixture`。每队四人，2、4、5、8、12、16 队分别组合省略、`auto`、`all`、`2,4`。每队覆盖所有启用区，队内各区人数差不超过 1，这些样本的各区总人数相等。原生菜单、区块和机制另按[分区验证](../05-validation/01-game-start-validation.md#动态分区与分席)核对。

## 隔离数据库与消息服务

以下集成测试会创建、更新和删除数据。使用独立临时服务，不能指向线上数据库、Redis 或共享开发数据。MariaDB 和 MySQL 的测试地址从系统属性读取，用户名和密码只通过环境变量 `CC_TEST_DB_USER`、`CC_TEST_DB_PASSWORD` 注入。不要把密码写入命令、日志或仓库。

| Maven 参数 | 前置条件 | 主要验证点 |
| --- | --- | --- |
| `-Dtest.postgres.port` | 隔离的本机 PostgreSQL 18，当前系统用户名可通过回环连接到 `postgres` 并创建数据库 | `DatabaseFoundationTest` 分别验证 `public` 和 `cc_core_test` |
| `-Dtest.mariadb.port`、`-Dtest.mysql.port` | 分别指向可建库和删库的本机隔离实例 | 同一套四方言测试，使用随机 `cc_` 临时库并在测试后删除 |
| `-Dtest.mariadb.uri` | 已按 Core 当前 schema 初始化的隔离库，含身份唯一键 | `PlayerIdentityConcurrencyTest` 并发建档、同名冲突、替补与迁移 |
| `-Dtest.mariadb.scoring.uri` | 测试账号可在独立实例创建和删除 `ccrun_` 前缀的临时数据库 | `ScoreRunIntegrationTest` 计分迁移及重放，`DailyMatchWriterTest` 多表原子性、回滚及重试，`RemoteWorldStoreTest` 的 v17 迁移、归属、顺序与释放 |
| `-Dtest.redis.uri` | 独立 Redis 测试实例 | 消费组、重投、确认和死信 |

`DatabaseFoundationTest` 默认执行 SQLite 文件库与 WAL 校验。`RedisStreamConsumerTest` 和 `RedisMatchTransportTest` 用真实 Redis Streams 验证消费、重投与传输。四方言用例覆盖空库、重复启动、v17 后的增量升级和业务读写。缺少对应端口时跳过该网络数据库的用例。

下例假设已设置凭据和三个隔离实例端口 `PG_PORT`、`MYSQL_PORT`、`MARIADB_PORT`。`CC_IDENTITY_JDBC`、`CC_SCORING_JDBC` 和 `CC_REDIS_URI` 为本地示例变量。两个 JDBC 地址可以指向同一台隔离实例，地址使用 `jdbc:mariadb://` 格式。需要交付时将 `clean test` 换成 `clean package`。

```bash
mvn -B -ntp clean test \
  -Dtest.postgres.port="$PG_PORT" -Dtest.mysql.port="$MYSQL_PORT" \
  -Dtest.mariadb.port="$MARIADB_PORT" \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"
```

参数缺失会导致部分集成用例跳过。按模块检查 Surefire 报告与跳过原因，核对上述测试实际执行。异常退出后只清理能确认属于本次测试的临时库和进程。业务回归的数据库查询与判定见[隔离回归](../05-validation/06-lifecycle-regression.md#核对数据库)。Bingo 的测试选择、固定卡、双服故障矩阵和只读 SQL 见[专项回归](../05-validation/07-bingo-regression.md)。

## 原生服与协议客户端

在隔离 Paper 26.3 和 Folia 26.3 上分别核对原生发包、反射、线程及实体生命周期。核对代理转服还须经过实际 BungeeCord 路由。

需要验证 Paper/Folia、BungeeCord、AuthMe、UUID、传送、重生、旁观或游戏结算时，使用 `harness/protocol-client` 连接测试服或已明确开启调试入口的生产服。Harness 的 `resident + idle` 适合先建立 64 Bot 长驻基线，游戏动作再按 [无人测试游戏矩阵](../06-unattended-testing/02-game-test-matrix.md) 添加 profile。

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

客户端注册 `cc:test_telemetry`。`TestTelemetryChannel` 在发送前核对当前连接和租约。收到有效帧后以结构化阶段、轮次和角色为准，详见[遥测协议](../06-unattended-testing/01-game-test-research.md#结构化遥测)。

运行前确认数据库、Redis namespace、世界、身份域和正式赛程的使用边界。按[受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)确认本次会话 ID 和全部租约已登记，再连接客户端。收齐分片报告后，按原会话 ID 停止，确认清理完成。核对客户端状态、Core 名册、各阶段动作及服务端反馈、实际交易、Redis 消费组与世界状态。全场断言之外要另看逐人逐轮证据，详见[受管测试会话](../05-validation/07-bingo-regression.md#受管测试会话)。

## 隔离和断言

- 异步测试等待真正发生的输出，不将“已落盘”当作“已发布”。超时明确失败，资源可靠关闭。
- 替换静态配置后恢复原值，每个用例重新建立自身输入。Core 使用 `ConfigurationStateExtension` 同时保护测试方法、嵌套分组和整个测试类：方法结束恢复到 `BeforeAll` 的基线，分组/类结束恢复进入前的配置。它恢复字段引用；测试应替换配置集合，不能原地修改捕获的集合。Bukkit 注册表、连接和其他全局对象仍由各自夹具用 `finally` 或 `AfterEach` 恢复。
- 源码接线检查可防止资源引用脱节，但不证明真实 Paper/Folia 的网络或线程正确性。

## 运行

修改游戏指南或接入表后，从根目录运行两项文档契约测试。`GameTypeEnumTest` 读取游戏指南三列表。`FormalEventMapResolverTest` 从“游戏接入表”读到下一个二级标题，按枚举核对命令、启动类型、内部分区、正式轮次和 DAILY 适配器。架构矩阵应放在独立的二级标题下。

```bash
mvn -B -ntp test -pl core/core-spi,core/core-runtime -am \
  -Dtest="GameTypeEnumTest,FormalEventMapResolverTest" -Dsurefire.failIfNoSpecifiedTests=false
```

从仓库根目录执行模块及 reactor 依赖测试。

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test
```

单独运行运行时或游戏模块的测试时，先将上游依赖及测试夹具安装到 Maven 本地仓库。上游代码、资源或夹具变化后重新安装，或直接使用上面的 `-am` 命令。

```bash
mvn -B -ntp -DskipTests -pl core/core-games -am install
mvn -B -ntp test -pl core/core-runtime
mvn -B -ntp test -pl core/core-games
```

只定位一项回归时指定测试类，并允许 reactor 上游没有同名测试。

```bash
mvn -B -ntp -pl core/core-plugin -am test \
  -Dtest=GameStartServiceTest -Dsurefire.failIfNoSpecifiedTests=false
```

全面整理、移动测试或修改公共夹具后运行全部模块的干净测试与静态检查。

```bash
mvn -B -ntp clean test
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
```

该入口包含认证和 LoadTest 模块；Harness 另按上文运行 `npm test`。需要交付生产代码时才执行 `mvn -B -ntp clean package` 并按开发指南部署。检查失败/错误/跳过和覆盖范围，不把用例数下降本身当作优化依据。耗时比较需控制环境并重复采样。
