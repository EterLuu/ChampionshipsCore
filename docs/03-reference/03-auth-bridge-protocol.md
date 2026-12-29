# AuthBridge 与 AuthProxy 同步协议

当 ChampionshipsCore 接入外部身份平台（如 cc-web）时，BungeeCord 上的 AuthProxy 负责预登录准入与 UUID 注入，Paper 上的 AuthBridge 负责 AuthMe 账号同步和身份维护控制任务。两端各自维护同步游标，配置文件均为 v2（结构与升级见 [配套插件](../03-operations/01-configuration-reference.md#配套插件)）。

## 1. HMAC 鉴权与长轮询

所有内部接口按以下五段顺序用单个换行符 `\n` 拼接规范字符串（末尾不加换行），使用对应域密钥计算 HMAC-SHA256 小写十六进制签名：

```text
METHOD
PATH
TIMESTAMP
REQUEST_ID
SHA256_BODY
```

- 请求头：`X-CC-Timestamp`（Unix 毫秒，允许 ±60 秒偏差）、`X-CC-Request-Id`（重放窗口内唯一）、`X-CC-Signature` 以及固定客户端标识 `X-CC-Key-Id`。
- `PATH` 仅含不含查询串的路由路径；`SHA256_BODY` 为请求体 UTF-8 字节的 SHA-256（空正文同样计算摘要）。
- 各域密钥至少 32 个 UTF-8 字节且彼此独立，详见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)：

| 密钥域 | 默认客户端 ID | 接口范围 |
| --- | --- | --- |
| AUTH | `auth-bridge` | 账号变更、全量快照、ACK 与维护控制任务 |
| AUTH | `auth-proxy` | 预登录档案查询、代理准入快照与代理增量 |
| CORE | `cc-core` | 正式赛事同步、日常榜快照与测试租约申请 |
| BOT | `cc-bot` | 正式 Bot 调度（`/api/internal/bot-runtime/` 下 `manifest`、`credentials`、`outbox-status`、`deactivate`、`heartbeat`）与测试账号管理 |

`AuthSyncLoop` 驱动两端增量同步：追平积压后带 `waitMs` 发起长轮询（`api.long-poll-seconds` 默认 20 秒、上限 25 秒，设 0 则退回 `api.poll-seconds` 定时轮询），`SignedRequests.changesGet` 自动在基础超时上加等待时长和 2 秒余量。控制任务走独立接口读取。

## 2. 账号同步事件字段

`GET /api/internal/bridge/changes`、`/snapshot` 和非迁移控制任务中的玩家对象必须包含：

| 字段 | 约束 |
| --- | --- |
| `username` / `authmeUsername` | `[A-Za-z0-9_]{3,16}` |
| `uuidSource` | 固定三选一：`UUID`、`OFFLINE`、`ONLINE`；缺失或未知值拒绝整条事件 |
| `minecraftUuid` | `uuidSource=UUID` 时必填（合法 UUID，支持带或不带连字符） |
| `passwordHash` | 密码下发类事件必填，须为有效 BCrypt 哈希 |

三种 `uuidSource` 含义：

- `UUID`：直接校验并使用 `minecraftUuid`（身份平台确定的当前有效 UUID）。
- `OFFLINE`：按 `UUID.nameUUIDFromBytes("OfflinePlayer:" + username)` 计算离线 UUID。
- `ONLINE`：只查 Mojang 官方 `/users/profiles/minecraft/<username>` 并核对返回名与 UUID，404、网络故障或名字不符均失败，绝不回退离线 UUID。

## 3. 写端应用、ACK 与备份回退重同步

AuthBridge 按事件 ID 递增顺序逐条应用：`PROVISION`、`PASSWORD_UPDATED`（仅更新已有 AuthMe 账号密码，不新建缺失账号）、`USERNAME_UPDATED` 和 `WHITELISTED` 先完成 UUID 解析，`REVOKED`/封禁/解封无需重查 UUID。处理完每页后先将身份、密码版本、封禁与待确认游标原子落盘到 `state.yml`，再向 `POST /api/internal/bridge/ack` 提交 `{ "through": "<cursor>" }`。平台为每个写端保存独立游标，全局 `ACKNOWLEDGED` 取全部启用写端的最小值。

如果身份平台返回 `409 CURSOR_AHEAD_OF_OUTBOX` 或 `400 INVALID_CURSOR`（通常意味着平台库从较早备份恢复），AuthBridge 会自动进入全量重同步：清零本地游标、重置快照标记并记 `resynchronizing: true`，下一轮重新拉取绑定和封禁快照再从头重放 outbox（重放期间正常写盘但不踢在线玩家），读到不足一页时结束重同步。

## 4. 身份迁移控制任务

`IDENTITY_MODE_MIGRATION` 在任务创建时冻结每位玩家的 `fromUuid` 和 `toUuid`，为每个启用的写端生成独立 target。每个写端领取自己的 target 后必须依次完成：

1. 确认本服 0 人在线并进入维护锁；
2. 校验每条 `accountId`、`username`、`fromUuid`、`toUuid` 且拒绝重复目标 UUID；
3. 按冻结映射原样迁移 Core 数据库、AuthMe 和本地状态；
4. 全部成功后提交 target，失败则上报并保留原映射供重试。

全部写端成功后身份平台才切换 UUID 模式，任一写端失败父任务保持 `FAILED` 且代理维持维护拦截。

## 5. 未获准账号清理

`AUTHME_REMOVE_UNKNOWN` 下发当前全部未撤销绑定白名单。写端先完整解析并校验所有项（发现任何重复或 UUID 解析失败立即中止），再依次执行：

1. 通知 Core 在单个数据库事务内按有效 UUID 白名单清理表：`players`、`team_members`、`player_points`、`daily_player_stats`、`daily_match_results`、`daily_player_records`、`daily_map_player_stats`、`daily_pkw_records`；
2. 清理 AuthMe 中不在用户名白名单内的账号；
3. 清理 AuthBridge 本地状态白名单外条目并上报明细。

注意：已获准玩家的旧 UUID 如果未先完成身份迁移，会被当作未获准数据清除。

## 6. AuthProxy 与 AuthBridge 准入边界

AuthProxy 启动时拉取 `/api/internal/bridge/proxy-ban-snapshot`（获准名单、有效封禁、显式 `maintenance` 状态和游标），随后消费 `/api/internal/bridge/proxy-changes?after=<cursor>`（改名事件附带 `previousUsername` 清理旧缓存，不含密码哈希且不发 writer ACK）。

实时预登录先查 `/api/internal/bridge/login-profile/<username>`：成功时立即更新内存档案并在 250 毫秒内合并写入 `state.properties`；仅在网络中断、DNS 失败、超时、HTTP 429 或 5xx 时按 `offline-cache`（`max-stale-hours: 0` 表示不按年龄过期）回退可信本地缓存，其余 4xx、非法响应、撤销、封禁和维护锁一律拒绝。若 `proxy-changes` 返回 `409 CURSOR_AHEAD_OF_OUTBOX` 或 `400 INVALID_CURSOR`，Proxy 丢弃本地游标并立刻重拉 `proxy-ban-snapshot` 替换缓存、踢出在线封禁玩家。

AuthBridge 通过 `access.admission-owner` 区分协作模式：

| `admission-owner` | AuthBridge 职责 |
| --- | --- |
| `PROXY`（默认） | 同步 AuthMe 账号/密码、校验后端实际 Bukkit UUID、执行维护锁和迁移保护，不重复拦截普通未绑定/封禁（由 AuthProxy 判定） |
| `BRIDGE` | 除上述同步与校验外，直接用本地白名单和 `state.yml` 封禁缓存拦截登录并主动踢出撤销/封禁玩家（受 `access.fail-closed-before-first-sync` 控制） |

存在 `PENDING` 或 `FAILED` 的 `IDENTITY_MODE_MIGRATION` 时，预登录返回 `MAINTENANCE`，快照和代理流均显式带 `maintenance: true`。

### 代理转发票据与连接更替

`ProxyForwardingTicket` 用于保护 BungeeCord 到 Paper / Folia 的后端握手：AuthProxy 清除外来 `;cct=` 标记并按次重签（v1 头部含版本、签发时间、12 字节随机数和 Bot 标志，HMAC-SHA256 覆盖头部、UUID、规范化用户名和客户端 IP，无填充 Base64URL 附加在首个 NUL 前的主机名上），AuthBridge 与 World Worker 分别验证时效、签名与本机重放记录。配置切换见 [代理转发凭据](../01-getting-started/01-auth-deployment.md#代理转发凭据)。每次转服和重连独立签发新票，旧连接断开不会清理已替代的新连接。

## 7. 验收要点

联调需覆盖离线 UUID 与原版一致、非法 `UUID` 拒绝、Mojang 404 不回退离线、写端 ACK 幂等与慢节点不推全局游标、代理流无密码哈希、多写端控制任务独立提交、迁移失败不切模式、清理单事务回滚、维护状态拦截、代理缓存网络故障回退与 4xx 不回退，以及全链路 UUID 一致性。

## 8. 日常排行榜快照推送

Core 开启 `leaderboard-sync.enabled` 后（首次延迟 30 秒，周期不低于 60 秒），使用 CORE 域密钥（固定 ID `cc-core`）按第 1 节相同签名规则向 `POST /api/internal/bridge/leaderboards` 推送日常榜快照（每榜最多 100 名玩家）：

```json
{
  "games": ["Bingo"],
  "boards": [{
    "game": "Bingo",
    "metric": "BINGO_MAX_TASKS",
    "map": null,
    "format": "COUNT",
    "lowerBetter": false,
    "entries": [{
      "uuid": "11111111-1111-4111-8111-111111111111",
      "username": "PlayerA",
      "value": 10,
      "tieDurationMs": -1
    }]
  }],
  "generatedAt": 1760000000000
}
```

身份平台校验游戏、指标、格式、方向和时间戳后，仅关联当前有效未撤销注册账号，按上报来源整批替换所声明游戏的旧记录；多来源公开榜按账号合并最佳值并持久化缓存，确保 Core 离线时网页榜仍可访问。
