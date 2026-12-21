# 维护脚本

开发检查从仓库根目录运行。运行期脚本按对应服务指定工作目录。这里仅保存持续使用的开发检查、只读审查和运维脚本。一次性迁移、地图制作、模拟程序及报告放在 `/tmp`。

| 脚本 | 用途 | 依赖 |
| --- | --- | --- |
| `format-java.sh` | 按 Google Java Format 1.33.0 AOSP 样式格式化或检查 Maven Java 源码 | Bash、Git、ripgrep、curl、JDK 25、Python 3.11+ |
| `check-source-layout.py` | 检查两级 Maven 模块的包归属、跨模块测试、游戏命名空间、空包、生产 Java 汉字和单例调用，以及退役类型、会话和场地调度、Worker 队伍和地图配置归属。根目录禁止出现 `target/`、`logs/`、`paper.pid` 或 ZIP 文件 | Python 3.11+、PyYAML 6.0.2 |
| `check-docs.py` | 核对索引、链接、表格、路径、Java 类型、配置键和游戏显示名，拒绝退役类型 | Python 3.11+ 标准库 |
| `check-spectator-contract.py` | 筛查可能绕开统一管理器的实体显隐调用，默认仅提示，需人工区分玩家与非玩家 Display | Python 3.11+ 标准库 |
| [`world-reset-loop.sh`](world-reset-loop.sh) | 启动 cc-world 的 Folia 进程。子进程退出后每槽保留最新的完整空闲代，清理其他受管比赛维度及遗留的 Chunky 任务。正常换代由插件完成，仅在双槽空闲且无人时按监督请求重启，兼容旧版硬链接交接。见[世界重置接入](../world/world-worker/README.md#世界重置接入) | Linux、Bash、支持 `mv -nT` 的 coreutils、支持硬链接的文件系统 |
| `rotate-production-secrets.sh` | 轮换 Web/Bridge/AuthMe/测试会话凭据并写入 Core、Bungee、Bingo 生产配置 | Bash、OpenSSL、Python 3.11+、root |
| `buildmart_blueprint_audit.py` | 只读检查蓝图难度与材料区覆盖，输出 Markdown、CSV、JSON | Python 3.11+ 标准库 |

## 开发检查

在 Python 3.11+ 的开发环境中执行 `python3 -m pip install PyYAML==6.0.2 ruff==0.11.13`。CI 使用相同版本。两个检查器每次运行时先做正反例自检。

```bash
scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
```

`check-source-layout.py` 扫描生产 Java 字符串与文本块。颜色转换限共享序列化边界，其余展示使用 MiniMessage。测试代码可保留格式兼容样本。YAML 使用 PyYAML 节点树检查，保留重复键、键顺序与行号。

- 所有受管文件必须从两行 v2 块头开始。全部生产 YAML 禁止传统颜色、旧世界键、Bukkit 坐标标记和五段位置字符串。逐个映射检查 yaw 先于 pitch，本地模板省略世界名。
- `message.yml` 每段键都禁止数字尾缀，消息禁止位置参数。菜单槽位使用紧凑数组。游戏分组逐项对照 `GameTypeEnum.configurationName()`，共享键只允许出现在所属路径。JUnit 同时核对目录字段、主题、引用、按钮继承与公告高亮。
- `check-docs.py` 对正文、代码围栏、行内示例一并检查，拒绝退役的迁移类型、配置路径、旧结构版本、颜色和坐标示例。协议号、数据库迁移号与 YAML 结构版本独立。

20 个模板游戏的内置地图默认值必须位于 `core/core-games/src/main/resources/<game_slug>/map.yml`，Bingo 预设和速通猎人的世界参数统一放在 `games.yml`，玩法文案放在 `message.yml`，禁止恢复旧区域和语言文件。`game_catalog.py` 从 SPI 读取枚举及目录映射，供两项检查共用。

`check-source-layout.py` 检查全部 Maven 模块的 Java 文件名及生产、测试源码。退役名单见[源码检查的 RETIRED_GAME_TYPES](check-source-layout.py)和[文档检查的 RETIRED_IDENTIFIERS](check-docs.py)。旧游戏实例层、固定槽位编辑栏、世界确认步骤和激流教学场地跳转步骤均不得恢复。新增玩法按[Map Studio 接入规则](../docs/04-development/06-game-integration.md#地图与副本)接入四页检查器，复用局部坐标和临时单槽画笔。

`core/core-games` 生产包禁止以 `*Area.java`（含 `*TeamArea.java`）、`*Handler.java`、`*IntroductionArena.java` 结尾的文件及旧远端 Bingo 实例类。该模块和 `core/core-runtime` 的 `core/game/` 下，生产文件 `*Session.java`、`*Slot.java` 不得直接调用 `.runTask*(`。按任务寿命选用 `PhaseGraph`、`RoundTasks`、`SlotLifecycle` 或 `GameMapLifecycle`。

`check-docs.py` 遍历仓库 Markdown，包括根 README、AGENTS.md、本页和 `docs/`，跳过生成目录。退役类型在正文、行内代码与代码围栏均报错，包含限定名、泛型与成员引用。按后缀查找同名 Java 文件的范围包括 `*Slot`、`*Sidebar`、`*Scope`、`*Events`、`*Area`（含 `*TeamArea`）、`*Handler` 和 `*IntroductionArena`。运行时仍有源码的 `GameManagerHandler`、`PlayerListener` 可正常引用。

`check-docs.py` 要求 `docs/` 下除索引本身外的每份 Markdown 都由 [docs/README.md](../docs/README.md) 直接链接。脚本校验本地文件、页内与跨文档标题链接。标题按 Markdown 的 `#` 至 `######` 形式识别，支持中文、编码后的链接和重复标题。按行核对 Markdown 表格列数，命令参数中的竖线需要用反斜线转义。代码围栏中的示例不参与标题、链接、表格与行内代码引用检查。脚本还检查文档引用的仓库路径、项目类型和配置键，核对[游戏指南](../docs/02-games/01-games.md)、内置资源 `games.yml` v2、`rules.yml` v2、`message.yml` 与 README 的游戏数量和显示名。两个游戏目录必须与 22 个配置名一一对应，缺失、重复、未知键和错误版本均会报错。旧赛程与独立 Bingo 配置路径在正文和示例中均禁止引用。

`GameTypeEnumTest` 按注册值核对游戏指南的命令和配置名。`FormalEventMapResolverTest` 将[游戏接入表](../docs/04-development/06-game-integration.md#游戏接入表)与启动类型、内部分区、正式轮次和日常适配器逐项比对。改动游戏注册、规则或表格结构时从仓库根执行[定向测试](../docs/04-development/02-testing.md#运行)。

省略 `--check` 会格式化 Java 文件。格式器在用户缓存目录保存固定版本的 JAR，每次使用前校验 SHA-256，不在仓库保存工具二进制。

## 生产密钥轮换

cc-world 是世界游戏服务的逻辑名称。以下轮换脚本沿用已有面板与目录名称，迁移时先核对路径和插件数据目录。生产实例默认位于 `/servers/cc-core`、`/servers/cc-bingo`、`/servers/cc-bungeecord` 和 `/servers/cc-web`。脚本默认只做路径和配置预检；明确使用 `--apply` 才会生成新密钥并原子写入生产文件：

```bash
scripts/rotate-production-secrets.sh --dry-run
scripts/rotate-production-secrets.sh --apply
# 可选：写入后立即重新创建 cc-web，使 Docker 重新读取 .env
scripts/rotate-production-secrets.sh --apply --recreate-web
```

它会轮换 cc-web Bridge 客户端、Core 测试 Harness/lease、AuthMe Bungee 共享 secret，并同步 `cc-core`、`cc-bungeecord` 与 `cc-bingo`。`BRIDGE_HMAC_SECRET`、数据库密码和 Redis/LuckPerms 外部凭据不会被直接轮换；这些值有独立的加密或外部存储生命周期。RCON 默认保持关闭，只有明确使用 `--enable-rcon` 才会为 Core 设置密码并打开它。

脚本不会重启 Minecraft 服务。`--recreate-web` 会执行 `docker compose up -d --no-deps --force-recreate web`，因为普通 `docker compose restart web` 不会重新读取 `.env`；不使用该选项时，写入后也必须通过 Compose 重新创建 cc-web。随后在维护窗口通过 `mcsm-instances` skill 重启 `cc-bungeecord`、`cc-core` 和 `cc-bingo`，否则已加载的 JVM 仍使用旧凭据。每次轮换会在 `/data/cc-production-secret-rotations/<UTC 时间>/` 保存权限为 `0600` 的回滚副本。

密钥输出、回滚副本和锁文件独立于实例目录。当前管理环境未挂载默认的 `/data`。在此环境执行 `--apply` 前，需通过 `CC_ROTATE_SECRETS_FILE`、`CC_ROTATE_BOT_SECRETS_FILE`、`CC_ROTATE_BOT_ENV_FILE`、`CC_ROTATE_BACKUP_ROOT` 和 `CC_ROTATE_LOCK_FILE` 指定实际运维路径；`--dry-run` 仅检查实例配置。

Python 格式由根目录 `pyproject.toml` 管理。可在临时虚拟环境安装固定版本 Ruff：

```bash
python3 -m venv /tmp/cc-script-format-venv
/tmp/cc-script-format-venv/bin/pip install ruff==0.11.13
/tmp/cc-script-format-venv/bin/ruff format --check scripts
```

省略 `--check` 会格式化 Python 脚本；运行脚本本身不需要 Ruff 或 PyYAML。

## BuildMart 审查

先在插件内保存材料区，取得对应 `assets/material-manifest.yml`，再执行：

```bash
python3 scripts/buildmart_blueprint_audit.py <蓝图文件或目录> \
  --manifest <材料清单.yml> --area-config <地图.yml> \
  --markdown /tmp/buildmart-audit.md --csv /tmp/buildmart-audit.csv \
  --json /tmp/buildmart-audit.json
```

参数中的文件名需替换为实际路径。脚本不改蓝图、配置或世界；支持的加工来源不能替代当前服务端配方和生存摆放验证。判定与原生检查见 [蓝图验证指南](../docs/05-validation/04-buildmart-blueprint-validation.md)。
