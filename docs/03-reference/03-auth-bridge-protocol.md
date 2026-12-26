# AuthBridge 与 AuthProxy 同步协议

Core 可独立运行。启用身份平台后，AuthProxy 拥有代理预登录准入和 UUID 转发，AuthBridge 负责后端身份操作与 AuthMe 同步。各自持有同步游标，失败按原事件身份重试。

两端的 `config.yml` 使用 `dont-edit-this.version: 2`。本地准入提示统一归 `messages`，键名与权限见[配套插件](../03-operations/01-configuration-reference.md#配套插件)。两端的 `migrateIfNeeded` 在读取默认值前通过 `ConfigUpgrade` 校验配置。`BanPresentation` 负责封禁原因和时间的单次插值。结构版本与传输协议独立，配置迁移不改变 API 字段或签名。

AuthBridge 使用显式 `uuidSource` 执行身份操作，AuthProxy 在 Bungee 上固定为 `PROXY` 准入所有者，负责预登录准入与 UUID 转发。

## 1. 客户端鉴权与角色

所有内部接口按以下字段顺序构造 HMAC-SHA256 规范字符串。

```text
METHOD
PATH
TIMESTAMP
REQUEST_ID
SHA256_BODY
```

签名请求携带 `X-CC-Timestamp`、`X-CC-Request-Id` 和 `X-CC-Signature`。各组件发送固定的 `X-CC-Key-Id`。时间戳误差不超过 60 秒；请求 ID 在重放窗口内不得重复。PATH 只包含不含 query 的路由路径，query 参数由具体接口定义。

AuthProxy 和 AuthBridge 各在 `api.hmac-secret` 填入同一把 AUTH 密钥。时间戳使用 Unix 毫秒，正文以 UTF-8 计算 SHA-256；空请求体也计算其哈希。签名为上述五行字符串的 HMAC-SHA256 十六进制值，不在最后追加换行。

客户端 ID 只标识请求来源，未参与规范字符串计算。持有同一把 AUTH 密钥的组件处于同一个信任域。各域密钥独立，长度至少 32 个 UTF-8 字节，详见[签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。

| 域 | 固定 ID | 请求范围 |
| --- | --- | --- |
| AUTH | `auth-bridge` | 账号变化、快照、ACK 与控制任务 |
| AUTH | `auth-proxy` | 登录档案、准入快照与增量 |
| CORE | `cc-core` | 赛事、DAILY 榜单与测试租约申请 |
| BOT | `cc-bot` | 正式 Bot 调度与测试账号预配、停用 |

正式 Bot 的调度接口统一以 `/api/internal/bot-runtime/` 开头。清单使用 GET `manifest`，凭据、回执、停用和心跳分别使用 POST `credentials`、`outbox-status`、`deactivate` 和 `heartbeat`。

`AuthSyncLoop` 控制两端的增量请求。HTTP 查询参数使用毫秒，默认长轮询携带 `waitMs=20000`，最大 `waitMs=25000`。`SignedRequests.changesGet` 在基础超时上加等待时长和 2 秒余量。无等待时省略该参数。追平后按 `api.long-poll-seconds` 等待新事件，默认 20 秒，上限 25 秒，设置为 0 则按 `api.poll-seconds` 定时请求。平台应在新事件到达时立即响应，并在超时时返回空页。Bridge 收到满页或有待确认操作时立即读取，Proxy 在初次导入或收到变更后立即继续读取。控制任务从单独的接口读取，若平台没有唤醒增量请求，任务可能要等本轮长轮询结束才被发现。

## 2. 普通账户事件

`GET /api/internal/bridge/changes`、`/snapshot` 和非迁移控制任务中的每名玩家都必须携带：

| 字段 | 规则 |
| --- | --- |
| `username` / `authmeUsername` | `[A-Za-z0-9_]{3,16}`，用于离线算法和 AuthMe 账号名。 |
| `uuidSource` | 只能是 `UUID`、`OFFLINE` 或 `ONLINE`。缺失或未知值必须拒绝整条需要 UUID 的事件。 |
| `minecraftUuid` | 仅 `uuidSource=UUID` 必须提供，支持带连字符或无连字符的合法 UUID。 |
| `passwordHash` | 仅密码下发事件必须提供；格式必须是 BCrypt。 |

三种来源的语义固定如下：

- `UUID`：直接校验并使用 `minecraftUuid`。该值是身份平台已经确定的当前有效身份，例如统一 UUID。
- `OFFLINE`：按事件用户名计算 `UUID.nameUUIDFromBytes("OfflinePlayer:" + username)`。
- `ONLINE`：只请求 Mojang `/users/profiles/minecraft/<username>`，校验返回名称和 UUID；404、网络故障、格式错误和名称不一致均失败，绝不回退为离线 UUID。

因此，`OFFLINE`/`ONLINE` 表示统一账户绑定记录保存的服务器原始身份，`UUID` 表示身份平台确定的当前有效身份。它们不能互换，也不能把 `SERVER_UUID`、`CUSTOM_UUID` 作为 Bridge 的 `uuidSource`。

## 3. 事件应用和确认

每个 writer 按同一 outbox 顺序应用事件。`PROVISION`、`PASSWORD_UPDATED`、`USERNAME_UPDATED` 和 `WHITELISTED` 先完成 UUID 解析；其中 `PASSWORD_UPDATED` 只按已有 AuthMe 玩家名更新 BCrypt 密码，不会创建缺失的 AuthMe 账号。`REVOKED`、封禁和解封事件不需要重新解析 UUID。若中途失败，Bridge 仅将游标推进到最后一条成功事件的有效数字 ID，并将身份、密码版本、封禁与待确认游标一起原子写入 `state.yml`。完整处理一页后先保存 `nextCursor`，再向平台确认。

`POST /api/internal/bridge/ack` 只接受 `{ "through": "<cursor>" }`，只确认当前 keyId 已应用的事件游标。Bridge 在本地持久化待确认游标，网络恢复后重试，保证确认幂等。身份平台为每个 writer 保存独立服务端游标；`sync_outbox` 的全局 `ACKNOWLEDGED` 只推进到所有启用 writer 游标的最小值。

身份平台拒绝游标时（`through` 超过它已发出的最大 outbox id 返回 `409 CURSOR_AHEAD_OF_OUTBOX`，格式错误返回 `400 INVALID_CURSOR`，响应体 `message` 为错误码），通常意味着平台数据库已从较早的备份恢复，重试同一确认永远不会成功。Bridge 此时进入重新同步：丢弃待确认游标，把本地游标置为 `0`，清除密码版本和“快照已导入”标记，并持久化 `resynchronizing: true`。下一轮重新导入绑定快照，只保留快照中的身份，并以快照的有效封禁替换本地封禁（旧平台响应没有 `bans` 时由 outbox 重放恢复），随后从头重放 outbox。重放期间事件照常写入 AuthMe 和本地状态，但不踢出在线玩家；某一页变更少于每页上限时视为追平并结束重新同步。游标 `0` 被拒绝、鉴权失败等其他错误不会重置本地状态。

## 4. 身份迁移控制任务

`IDENTITY_MODE_MIGRATION` 使用身份平台创建任务时冻结的 UUID 映射：每名玩家的 `fromUuid` 和 `toUuid` 写入任务 payload，并为每个当前启用 writer 创建一个 target。每个 writer 只能领取分配给自己的 target，并且必须：

1. 确认本服务器无人在线并进入维护锁；
2. 校验每个账户 ID、用户名、`fromUuid` 和 `toUuid`，拒绝重复目标 UUID；
3. 将冻结值原样迁移到本实例 Core、AuthMe 和本地访问状态；
4. 全部成功后提交自己的 target，失败则报告失败并保留任务状态供重试。

任一 target 失败则父任务为 `FAILED`；全部 target 成功后身份平台才切换自己的 `SERVER_UUID`/`CUSTOM_UUID` 模式。任务重试复用原映射，并重置/补齐当前启用 writer 的 target，不能按改名后的用户名重新计算。

## 5. 未获准账号清理

`AUTHME_REMOVE_UNKNOWN` 的权威允许名单是身份平台当前所有未撤销绑定。身份平台为每个当前启用 writer 下发相同的账户集合，并携带 `accountId`、`username`、`uuidSource` 和必要的 `minecraftUuid`。writer 必须先完整解析并校验集合：用户名、账户 ID 与有效 UUID 不得重复，任何 UUID 解析失败都不得修改数据。

每个 writer 随后独立执行：

1. 调用 Core 事件，把不在有效 UUID 名单中的玩家行在同一个数据库事务内删除；
2. 清理 AuthMe 中不在用户名名单中的登录账号；
3. 保留 AuthBridge 本地状态中仍在名单内的身份，其余删除；
4. 向自己的 target 返回 AuthMe 与 Core 的检查/删除明细。

Core 清理范围固定为 `players`、`team_members`、`player_points`、`daily_player_stats`、`daily_match_results`、`daily_player_records`、`daily_map_player_stats`、`daily_pkw_records`，只按 UUID 精确删除。Core 事务失败必须整体回滚；AuthMe 与本地状态是后续步骤，失败后任务可重试收敛。身份平台的账号资料和审计记录不参与该清理。若已获准玩家的旧 UUID 历史数据未先迁移到当前有效 UUID，旧 UUID 会被视为未获准并删除。

## 6. AuthProxy 边界

AuthProxy 服务统一 UUID 登录部署。它从 `/api/internal/bridge/login-profile/<username>` 获取当前有效 UUID，并在预登录阶段拒绝未绑定、撤销、封禁和维护中的账户；缺少 UUID 时拒绝登录，不生成离线 UUID。皮肤和签名档案由身份平台独立查询 Mojang，不参与 AuthBridge UUID 解析。

启动时使用 `/api/internal/bridge/proxy-ban-snapshot` 获取全部当前获准玩家的 `username/status/uuid`、有效封禁、显式 `maintenance` 状态和当前 outbox 游标；之后轮询 `/api/internal/bridge/proxy-changes?after=<cursor>`，接收 `PROVISION`、`WHITELISTED`、`USERNAME_UPDATED`、`REVOKED`、`BANNED`、`UNBANNED` 对应账户的当前最终准入状态。改名事件同时携带 `previousUsername`，Proxy 必须删除旧名称缓存。该流不包含密码哈希，代理不提交 writer ACK。

Proxy 将身份档案、UUID、封禁、维护状态和游标原子写入本地 `state.properties`。实时 `/api/internal/bridge/login-profile` 成功时立即刷新内存中的单人档案，在 250 毫秒内合并落盘。快照、游标切换和插件关闭时同步保存；连接、DNS、超时、HTTP 429 或 5xx 时可以按 `offline-cache` 配置回退，其他 HTTP 错误和响应校验错误不得回退。`max-stale-hours: 0` 表示不按时间自动失效；管理员可设置正数限制允许档案的最长陈旧时间。维护锁和未到期封禁不因普通档案超时而放行。每个代理客户端 ID 的服务端只读游标独立推进。

`proxy-changes` 的 `after` 超过身份平台已发出的最大 outbox id 时返回 `409 CURSOR_AHEAD_OF_OUTBOX`，格式错误返回 `400 INVALID_CURSOR`，且不推进服务端只读游标。平台数据库从较早备份恢复后会出现该情况：恢复点之后的 id 会被新事件重新使用，继续等待会跳过这些事件。Proxy 收到这两个错误码时记录警告，丢弃本地游标并立即重新获取 `proxy-ban-snapshot`，以快照替换缓存的档案和封禁并踢出快照中仍在线的被封禁玩家；快照请求失败时状态保持未初始化，下一轮继续获取快照，期间旧缓存仍可作为离线回退。其他 HTTP 错误不会重置游标。

AuthProxy 没有 `access.admission-owner` 配置；只要插件启用，它就是玩家面对的准入决策点。后端 AuthBridge 不应在 `PROXY` 模式下再次按本地未绑定/封禁名单拒绝或踢出玩家，以免身份平台短暂延迟造成双重判定。

## 6.1 AuthBridge 准入模式

AuthBridge 的配置项如下，默认由 Bungee/AuthProxy 决定准入：

```yaml
access:
  admission-owner: PROXY # PROXY 或 BRIDGE
```

| 模式 | AuthBridge 在连接链路中的职责 |
| --- | --- |
| `PROXY` | 处理 AuthMe 账户/密码同步、显式 UUID 解析、实际 Bukkit UUID 校验、维护锁和迁移安全保护；准入结果由 AuthProxy 判定。 |
| `BRIDGE` | 除上述同步与校验外，使用本地身份 allowlist 和 `state.yml` 封禁缓存拒绝未绑定/封禁玩家；同步撤销或封禁事件后主动踢出在线玩家。首次同步前是否关闭准入由 `access.fail-closed-before-first-sync` 控制。 |

`PROXY` 适用于前面已有 AuthProxy 的 Bungee 链路；`BRIDGE` 适用于没有可靠代理准入或要求 Core 自行判定的部署。两种模式都必须继续执行维护锁和 UUID mismatch 检查，且都不生成离线 UUID。两种模式均把 `BANNED`/`UNBANNED` 写入本地状态，保证重启后切换模式不会丢失封禁；只有 `BRIDGE` 使用该状态拒绝登录或主动踢人。

存在 pending 或 failed 的 `IDENTITY_MODE_MIGRATION` 时，预登录返回 `MAINTENANCE`，snapshot 与 proxy stream 也必须显式返回 `maintenance:true`。响应缺少该字段时，插件按响应不完整处理。

## 6.2 代理转发票据

`ProxyForwardingTicket` 用于 BungeeCord 到 Paper 和 Folia 的后端握手。AuthProxy 清除传入的 `;cct=` 标记，每次连接按需重新签发。v1 头部包含版本、签发时间、12 字节随机数与 Bot 标志。HMAC-SHA256 覆盖头部、UUID、规范化用户名和客户端 IP。票据用无填充 Base64URL 编码。

AuthBridge 和 World Worker 分别验证时间、签名和随机数重放。AuthProxy 默认关闭签发，开启 `forwarding-ticket.enabled` 后与 AuthBridge 共用 AUTH 密钥。WorldWorker 通过 `forwarding-ticket.hmac-secret` 读取同一值。标记只附在首个 NUL 之前的主机名上，后续 IP、UUID 和属性字段保持原样。`forwarding-ticket.mode` 默认 `DISABLED`，`OPTIONAL` 允许缺票但拒绝无效票，`REQUIRED` 必须持有效票。切换顺序见[代理转发凭据](../01-getting-started/01-auth-deployment.md#代理转发凭据)。票据不能替代游戏内 AuthMe 登录。

### 连接更替与 Bot 身份

一次转服和一次重连各自建立新连接。核对当前 UUID、后端及经验证的 Bot 标记。旧连接的断开通知不得清除替代连接，未核验身份不能继承豁免。AuthProxy 负责签发，AuthBridge 和 Worker 分别验证。比赛阶段、存活及旁观资格继续由各端本场名册裁定。

正式参赛链路由 cc-web 维护已确认分队，`fleet-supervisor` 管理登录与临时凭据停用。测试 lease、正式身份和临时控制任务分开审计。只记录结果、时间和脱敏关联信息。

## 7. 测试和验收

测试必须覆盖：离线算法与 Vanilla 一致、`UUID` 缺失/非法、Mojang 404 不回退、Mojang 名称不匹配、writer ACK 重试幂等、落后 writer 不推进全局确认、代理同步流不含密码且不提交 ACK、多个 writer 分别领取和回报控制 target、迁移失败不切换 UUID 模式、未获准清理先校验完整允许名单并按 UUID 单事务删除 Core 数据、维护状态拒绝登录、Proxy 全量缓存/改名/撤销/封禁持久化、身份平台网络故障回退与鉴权错误不回退，以及同一账户在 AuthProxy、Yggdrasil、Paper `Player#getUniqueId()` 中的 UUID 一致性。

## 8. DAILY 排行榜快照

`POST /api/internal/bridge/leaderboards` 使用与第 1 节完全相同的 HMAC 头和规范字符串，由 Core 使用 `leaderboard-sync.hmac-secret` 签名，固定 ID 为 `cc-core`。Core 的 `leaderboard-sync.enabled` 默认关闭。启用后，首次上传延迟 30 秒，实际周期最小为 60 秒。

请求体声明当前启用 DAILY 游戏、每个非空榜单和至多 100 名玩家：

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

身份平台校验游戏、指标、格式与 `lowerBetter` 必须匹配注册表，并拒绝重复榜单、重复玩家和未来生成时间。成绩按当前 UUID 模式关联未撤销注册账号；未绑定账号不进入公开榜单。每个来源 keyId 的一次快照会替换自己在该游戏下的旧提交；公开榜单按账号合并多个来源，时间类取更短值，其他指标取更大值，composite 先取更大主值再取更短用时。身份平台将缓存写入数据库，Core 离线时榜单服务仍可展示最近结果。
