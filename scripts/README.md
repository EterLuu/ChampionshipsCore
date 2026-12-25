# 维护脚本

开发检查从仓库根目录运行。运行期脚本按对应服务指定工作目录。这里仅保存持续使用的开发检查、只读审查和运维脚本。一次性迁移、地图制作、模拟程序及报告放在 `/tmp`。

| 脚本 | 用途 | 依赖 |
| --- | --- | --- |
| `format-java.sh` | 按 Google Java Format 1.33.0 AOSP 样式格式化或检查 Maven Java 源码 | Bash、Git、ripgrep、curl、JDK 25、Python 3.11+ |
| `check-source-layout.py` | 检查两级 Maven 模块的包归属、跨模块测试、游戏命名空间、空包、生产 Java 汉字和单例调用，以及退役类型、会话和场地调度、Worker 队伍和地图配置归属。根目录禁止出现 `target/`、`logs/`、`paper.pid` 或 ZIP 文件 | Python 3.11+、PyYAML 6.0.2 |
| `check-docs.py` | 核对索引、链接、表格、路径、Java 类型、配置键和游戏显示名，拒绝退役类型 | Python 3.11+ 标准库 |
| `check-spectator-contract.py` | 按生产源码相对路径限定旁观模式所有者，检查直接显隐调用与方法引用。严格模式发现违规返回非零 | Python 3.11+ 标准库 |
| [`world-reset-loop.sh`](world-reset-loop.sh) | 启动 cc-world 的 Folia 进程。子进程退出后每槽保留最新的完整空闲代，清理其他受管比赛维度及遗留的 Chunky 任务。正常换代由插件完成，仅在双槽空闲且无人时按监督请求重启，兼容旧版硬链接交接。见[世界重置接入](../world/world-worker/README.md#世界重置接入) | Linux、Bash、支持 `mv -nT` 的 coreutils、支持硬链接的文件系统 |
| `rotate-production-secrets.sh` | 轮换 Web/Bridge/AuthMe/测试会话凭据并写入 Core、代理、World Worker 配置 | Bash、OpenSSL、Python 3.11+、root |
| `buildmart_blueprint_audit.py` | 只读检查蓝图难度与材料区覆盖，输出 Markdown、CSV、JSON | Python 3.11+ 标准库 |

## 开发检查

在 Python 3.11+ 的开发环境中执行 `python3 -m pip install PyYAML==6.0.2 ruff==0.11.13`。CI 使用相同版本。两个检查器每次运行时先做正反例自检。

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts && ruff check scripts
git diff --check
```

### 失败时从哪里查

| 检查 | 核对范围 | 修复原则 |
| --- | --- | --- |
| Java 格式 | 固定 Google Java Format 1.33.0、AOSP 四空格，缓存下载后核对 SHA-256 | 省略 `--check` 会改写源文件 |
| 源码布局 | 根 POM 与两级子模块、内部依赖环和反向依赖、`DOMAIN_ROOTS`、拆包、测试归属 | 运行时通过 SPI 调用游戏，类移动同步迁移同包测试 |
| 生产 Java | 汉字、旧颜色、单例、退役类型、会话和场地直接调度 | 文案归资源，任务归生命周期。退役清单见[源码检查](check-source-layout.py) |
| YAML | PyYAML 6.0.2 节点树保留重复键、顺序与行号。核对 v2、坐标、语义色、消息键、紧凑槽位、20 项本地图 | 对照[配置归属](../docs/03-operations/01-configuration-reference.md)修复源数据 |
| 旁观 | 只允许指定管理器和平台服务使用旁观模式常量，平台展示适配器只切换非玩家 Display | 收回到统一所有者，再跑[原生验证](../docs/05-validation/02-spectator-visibility-validation.md) |
| 文档 | 全仓 Markdown 的索引、链接、锚点、表宽、路径、类型、配置键和退役写法 | 新指南必须从[索引](../docs/README.md)直接可达，禁用旧世界服路径 |

`GameTypeEnumTest` 读取[游戏指南](../docs/02-games/01-games.md)三列表，`FormalEventMapResolverTest` 读取[接入表](../docs/04-development/06-game-integration.md#游戏接入表)七列表。其他表另起二级标题。`check-docs.py` 还核对命令标识、展示目录与[重连表](../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)的完整性。定向 Maven 和 Node 命令见[提交清单](../docs/04-development/11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## 生产密钥轮换

此操作独立于开发检查。`rotate-production-secrets.sh` 沿用旧目录默认值。针对当前部署必须显式设置 `CC_ROTATE_BINGO_DIR=/servers/cc-world`，并逐项核对 Core、代理、Worker 与 Web 的实际配置归属。先在授权维护窗口预检。

```bash
CC_ROTATE_BINGO_DIR=/servers/cc-world bash scripts/rotate-production-secrets.sh --dry-run
```

- 仅显式 `--apply` 才执行写入。脚本同步 Web 连接器、测试会话与 AuthMe 相关共享配置。数据库和 Redis 等外部凭据独立管理。RCON 保持关闭，禁止把敏感值带入日志和审查记录。
- Web 需用 Compose 重新创建服务加载环境，可按批准范围使用 `--recreate-web`。脚本不重启游戏服务。保留受限权限的配置回退材料。
- 遵循[空服与滚动流程](../docs/03-operations/01-deployment-and-migration.md#三服滚动升级)，以 `cc-bungeecord → cc-world → cc-core` 为准。逐台核实身份确认、跨服转接和回程。

## BuildMart 审查

先在插件内保存材料区，取得对应 `assets/material-manifest.yml`，再执行：

```bash
python3 scripts/buildmart_blueprint_audit.py <蓝图文件或目录> \
  --manifest <材料清单.yml> --area-config <地图.yml> \
  --markdown /tmp/buildmart-audit.md --csv /tmp/buildmart-audit.csv \
  --json /tmp/buildmart-audit.json
```

参数中的文件名需替换为实际路径。脚本不改蓝图、配置或世界；支持的加工来源不能替代当前服务端配方和生存摆放验证。判定与原生检查见 [蓝图验证指南](../docs/05-validation/04-buildmart-blueprint-validation.md)。
