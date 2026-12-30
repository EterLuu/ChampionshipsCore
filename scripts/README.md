# 维护脚本

`scripts/` 存放长期维护的静态检查脚本、BuildMart 离线只读审查工具，以及世界服的 Folia 启动监督脚本。开发检查一律在仓库根目录执行，运维脚本放在对应服务的工作目录下调用。

一次性数据迁移、地图批处理、临时实验脚本和输出报告统一放进 `/tmp`，不要提交到仓库。

## 脚本清单

| 脚本 | 作用 | 运行依赖 |
| --- | --- | --- |
| `format-java.sh` | 按 Google Java Format 1.33.0（AOSP 四空格）格式化或检查全部 Maven Java 源码 | Bash、Git、curl、JDK 25 |
| `check-source-layout.py` | 校验两级 Maven 模块依赖方向、包归属（`DOMAIN_ROOTS`）、测试归属、游戏命名空间、空包、生产 Java 零汉字、禁用单例与退役类型、禁止会话与场地直接调 Bukkit 调度、Worker 配置归属、地图模板和 Bot 配置，阻止打包成品地图、坐标和测试赛程指定的地图名，并拦截仓库根残留 `target/`、`logs/`、`paper.pid` 或 ZIP | Python 3.11+、PyYAML 6.0.2 |
| `check-docs.py` | 校验全仓 Markdown 的索引覆盖、相对链接、标题锚点、表格列数、仓库路径、本机绝对路径、Java/JS 类型、配置键、退役写法以及三张游戏契约表 | Python 3.11+ 标准库 |
| `check-spectator-contract.py` | 限定旁观模式常量的合法所有者，拦截越权的直接显隐调用与方法引用；加上 `--strict` 遇到违规返回非零 | Python 3.11+ 标准库 |
| `game_catalog.py` | 公共辅助模块，从 Core SPI 读取规范游戏名以及各游戏和系统地图的默认配置路径，供布局和文档检查脚本复用 | Python 3.11+ 标准库 |
| [world-reset-loop.sh](world-reset-loop.sh) | 世界服的 Folia 监督启动脚本，在子进程退出后清理过期比赛维度与遗留 Chunky 任务，并按需拉起受控重启，详见 [世界重置接入](../world/world-worker/README.md#世界重置接入) | Linux、Bash、支持 `mv -nT` 的 coreutils、支持硬链接的文件系统 |
| `test_host_deployment.py` | 离线测试 Bot 主机交付脚本 [tools/cc-bot](../tools/cc-bot) 与源码同步清单行为 | Python 3.11+、Node 24 |
| `buildmart_blueprint_audit.py` | 只读审查匹配赛建蓝图的材料覆盖率与合成难度，导出 Markdown、CSV 和 JSON 报告 | Python 3.11+ 标准库 |

## 开发检查

首次在本地跑静态检查前，先装好与 CI 一致的 Python 依赖：

```bash
python3 -m pip install PyYAML==6.0.2 ruff==0.11.13
```

在仓库根目录执行全套检查。`check-source-layout.py` 和 `check-docs.py` 启动时都会先跑内置的正反例自检，确认规则本身没退化：

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts && ruff check scripts
git diff --check
```

### 检查报错时怎样排查

| 检查项 | 检查内容 | 修复方向 |
| --- | --- | --- |
| Java 格式 | Google Java Format 1.33.0（AOSP 四空格），首次运行自动下载并做 SHA-256 校验缓存 | 去掉 `--check` 即可原地格式化全部源码 |
| 源码布局 | 根 POM 与两级子模块、循环和反向依赖、`DOMAIN_ROOTS`、跨模块拆包和测试位置 | 运行时通过 SPI 调具体玩法；挪类时把同包测试一起挪过去 |
| 生产 Java 规则 | 生产源码汉字、旧颜色字面量、内部单例调用、退役类型、会话或场地直接调 Bukkit 任务 | 文案和日志都进 YAML，定时任务交给生命周期与 `PhaseGraph`/`RoundTasks`；退役清单见 [check-source-layout.py](check-source-layout.py) |
| YAML 配置结构 | 用 PyYAML 6.0.2 节点树保留重复键、顺序和行号，校验配置头、结构化坐标、语义色、消息键、紧凑槽位和 21 项本地模板 | 对照 [配置参考](../docs/03-operations/01-configuration-reference.md) 直接改源配置，不要绕过检查 |
| 旁观契约 | 只允许 `SpectatorManager` 和 `SpectatorStateService` 使用 `GameMode.SPECTATOR`，平台适配器只切换非玩家 Display | 把越权的旁观模式与显隐调用收回到统一所有者，改完按 [旁观验证](../docs/05-validation/02-spectator-visibility-validation.md) 实测 |
| 文档一致性 | 全仓 Markdown 的索引覆盖、相对链接、锚点、表格列数、仓库路径、类型、配置键和退役写法 | 新文档要从 [docs/README.md](../docs/README.md) 链入；不要保留退役路径和旧配置写法 |

有四张文档表会被自动化测试直接解析，增删游戏或调整格式时必须同步维护：

- [游戏指南](../docs/02-games/01-games.md) 里的三列表，由 `GameTypeEnumTest` 和 `check-docs.py` 校验；
- [游戏接入表](../docs/04-development/06-game-integration.md#游戏接入表) 里的七列表，由 `FormalEventMapResolverTest` 和 `check-docs.py` 校验（同页其余表格须放在独立的二级标题下）；
- [逐游戏重连表](../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) 里的三列表，由 `check-docs.py` 校验全部 23 项完整无重复；
- [无人测试游戏矩阵](../docs/06-unattended-testing/02-game-test-matrix.md) 里的游戏矩阵表，由 `harness/protocol-client/src/__tests__/matrix.test.js` 核对 23 个命令标识。

完整的 Maven 与协议客户端回归命令，见 [提交与发布检查清单](../docs/04-development/11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## BuildMart 审查

先在游戏里的地图工作室保存材料区，拿到最新的 `assets/material-manifest.yml`，再到仓库根目录运行只读审查（把尖括号换成实际路径）：

```bash
python3 scripts/buildmart_blueprint_audit.py <蓝图文件或目录> \
  --manifest <材料清单.yml> --area-config <地图.yml> \
  --markdown /tmp/buildmart-audit.md --csv /tmp/buildmart-audit.csv \
  --json /tmp/buildmart-audit.json
```

脚本全程只读，不会改动蓝图、配置或世界文件。离线推导的合成与加工规则不能替代真机 Paper 上的实际配方和生存摆放验收，详细判定口径见 [BuildMart 蓝图验证](../docs/05-validation/04-buildmart-blueprint-validation.md)。
