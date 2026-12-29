# AuthBridge 与 AuthProxy 同步协议

ChampionshipsCore 支持独立运行；当接入外部身份平台（如 cc-web）时，BungeeCord 上的 AuthProxy 负责代理预登录准入与有效 UUID 注入，Paper 上的 AuthBridge 负责后端 AuthMe 账号同步、Bukkit UUID 核验以及维护控制任务。两端各自独立维护同步游标，单次处理失败按原事件身份重试。

两端的 `config.yml` 以 `dont-edit-this.version: 2` 为基线，启动时通过 `migrateIfNeeded` 调用 `ConfigUpgrade` 完成结构校验与平滑升级；本地准入提示归 `messages` 节点，封禁原因与到期时间由 `BanPresentation` 执行单次插值（详见 [配套插件](../03-operations/01-configuration-reference.md#配套插件)）。配置文件结构版本与网络传输协议彼此独立，配置迁移不改变本文定义的接口字段与签名方式。

## 1. 客户端鉴权、角色域与长轮询

所有内部接口统一按以下五行顺序使用单个换行符 `\n` 拼接规范字符串（末尾不追加换行），再以对应域密钥计算 HMAC-SHA256 小写十六进制签名：

```text
METHOD
PATH
TIMESTAMP
REQUEST_ID
SHA256_BODY
```

签名请求必须携带四个请求头：`X-CC-Timestamp`（Unix 毫秒时间戳，允许 ±60 秒偏差）、`X-CC-Request-Id`（重放窗口内唯一）、`X-CC-Signature` 以及固定客户端标识 `X-CC-Key-Id`。`PATH` 仅包含不含查询串的路由路径，查询参数由各接口单独定义；`SHA256_BODY` 为请求体 UTF-8 字节的 SHA-256 摘要，空请求体同样计算哈希。

`X-CC-Key-Id` 仅用于标识请求来源，不参与规范字符串计算。AuthProxy 和 AuthBridge 在 `api.hmac-secret` 中填写同一把 AUTH 域密钥，共享同一信任域。各信任域密钥必须彼此独立且至少 32 个 UTF-8 字节，详见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)：

| 密钥域 | 固定客户端 ID | 接口访问范围 |
| --- | --- | --- |
| AUTH | `auth-bridge` | 账号变更拉取、全量快照、写端 ACK 与维护控制任务 |
| AUTH | `auth-proxy` | 实时登录档案查询、代理准入快照与代理增量流 |
| CORE | `cc-core` | 正式赛事同步、日常排行榜快照推送与测试租约申请 |
| BOT | `cc-bot` | 正式 Bot 调度与测试账号预配、停用 |

正式 Bot 的调度接口统一位于 `/api/internal/bot-runtime/` 下：清单拉取使用 `GET manifest`，凭据签发、写端同步查询、停用与心跳分别使用 `POST credentials`、`outbox-status`、`deactivate` 和 `heartbeat`。

两端的增量拉取均由 `AuthSyncLoop` 驱动。追平积压事件后，长轮询通过毫秒级查询参数 `waitMs` 等待新事件（由 `api.long-poll-seconds` 控制，默认 20 秒、上限 25 秒；设为 0 时不携带 `waitMs`，退回 `api.poll-seconds` 定时轮询）。`SignedRequests.changesGet` 会自动在基础读取超时之上叠加等待时长和 2 秒余量。身份平台应在新事件到达时立即返回，超时则返回空页；当 Bridge 收到满页或仍有待提交 ACK，或 Proxy 刚完成初次快照或收到新变更时，循环会不带等待立即翻读下一页。维护控制任务通过独立接口读取，如果平台没有同时唤醒增量流，任务可能需要等到本轮长轮询返回后才会被发现。

## 2. 账号同步事件字段

`GET /api/internal/bridge/changes`、全量快照 `/snapshot` 以及非迁移类控制任务中的每名玩家对象都必须携带以下字段：

| 字段 | 格式与校验约束 |
| --- | --- |
| `username` / `authmeUsername` | 匹配 `[A-Za-z0-9_]{3,16}`，用于离线 UUID 算法和 AuthMe 账号名 |
| `uuidSource` | 固定三选一：`UUID`、`OFFLINE`、`ONLINE`；缺失或未知值必须拒绝整条需要 UUID 的事件 |
| `minecraftUuid` | 仅 `uuidSource=UUID` 时必填，须为合法 UUID（支持带连字符或不带连字符） |
| `passwordHash` | 仅密码下发类事件必填，必须为合法 BCrypt 哈希 |

三种 `uuidSource` 的语义严格区分，不能混用，也绝不能把身份平台内部状态（如 `SERVER_UUID` 或 `CUSTOM_UUID`）直接下发给 Bridge：

- `UUID`：直接校验并使用事件携带的 `minecraftUuid`，代表身份平台已经确定的当前有效身份（例如统一 UUID）。
- `OFFLINE`：按事件中的 `username` 在本地计算 `UUID.nameUUIDFromBytes("OfflinePlayer:" + username)`，对应原本按离线模式运行的服务器原始身份。
- `ONLINE`：仅向 Mojang 官方 `/users/profiles/minecraft/<username>` 查询并核对返回用户名与 UUID；遇到 404、网络故障、格式异常或名称不一致一律判定失败，绝不回退计算离线 UUID。

## 3. 写端应用、ACK 与备份回退重同步

每个启用的 AuthBridge 写端按 outbox 事件 ID 递增顺序逐条应用变更：

- `PROVISION`、`PASSWORD_UPDATED`、`USERNAME_UPDATED` 和 `WHITELISTED` 必须先完成 UUID 解析。其中 `PASSWORD_UPDATED` 只按已有 AuthMe 账号名更新 BCrypt 密码，不会自动新建缺失账号。
- `REVOKED`、封禁（`BANNED`）与解封（`UNBANNED`）事件不需要重新解析 UUID。
- 如果一页事件处理到中途失败，Bridge 只会把本地游标推进到最后一条成功事件的数字 ID，并将已生效的身份、密码版本、封禁记录与待确认游标一起原子写入 `state.yml`；完整处理完一页后同样先落盘 `nextCursor`，再向平台确认。

写端确认接口 `POST /api/internal/bridge/ack` 仅接受 `{ "through": "<cursor>" }`，只推进当前 `X-CC-Key-Id` 在服务端的独立游标。Bridge 在本地持久化待确认游标并在网络恢复后幂等重试；身份平台对 `sync_outbox` 的全局 `ACKNOWLEDGED` 进度严格取所有启用写端游标的最小值，因此单个落后写端不会跳过缺口。

如果平台对 ACK 或拉取返回 `409 CURSOR_AHEAD_OF_OUTBOX`（本地游标大于平台已发出的最大事件 ID）或 `400 INVALID_CURSOR`（响应体 `message` 为对应错误码），通常说明身份平台数据库刚从较早的备份恢复，继续重试原游标永远无法成功。此时 AuthBridge 会自动进入全量重同步流程：

1. 丢弃待确认游标，将本地游标归零，清空密码版本和“快照已导入”标记，并持久化 `resynchronizing: true`。
2. 下一轮重新拉取绑定快照，仅保留快照中存在的身份，并以快照中的有效封禁整批替换本地封禁缓存（若旧版平台响应缺少 `bans` 字段，则由随后的 outbox 重放补齐）。
3. 从游标 0 开始重放 outbox：重放期间照常写入 AuthMe 和本地状态，但不主动踢出当前在线玩家，直到某一页返回的事件数小于每页上限即判定追平，清除 `resynchronizing` 标记。

如果被拒绝的是游标 `0`，或者遇到鉴权失败等其他错误，Bridge 不会重置本地状态。

## 4. 身份迁移控制任务

`IDENTITY_MODE_MIGRATION` 用于在保持数据完整的前提下执行全服 UUID 切换。任务创建时，身份平台将每位玩家的 `fromUuid` 与 `toUuid` 冻结在任务载荷中，并为当前每一个启用的写端生成独立 target。每个写端只能领取自己的 target，并严格按顺序执行：

1. 确认本服务器当前 0 人在线，立即开启后端维护锁阻止新连接进入。
2. 完整校验每条记录的 `accountId`、`username`、`fromUuid` 和 `toUuid`，若发现重复目标 UUID 直接拒绝执行。
3. 将冻结映射原样交给 Core 在数据库事务内完成迁移，再同步更新 AuthMe 与本地状态。
4. 全部步骤成功后提交本节点 target；任意一步失败则上报失败明细并保留原任务状态供排查重试。

只要任意一个写端 target 失败，父任务保持 `FAILED`，身份平台不会切换自身的 `SERVER_UUID` / `CUSTOM_UUID` 模式，且代理端维持维护拦截。任务重试时严格复用最初冻结的映射，只重置或补齐未完成写端的 target，绝不会按玩家后来改过的用户名重新推导 UUID。

## 5. 未获准账号清理

`AUTHME_REMOVE_UNKNOWN` 以身份平台当前全部未撤销绑定作为权威白名单，为每个启用写端下发同一份账号集合（包含 `accountId`、`username`、`uuidSource` 及必需的 `minecraftUuid`）。写端必须先完整解析并校验整份名单——只要出现重复用户名、重复账户 ID、重复有效 UUID，或任意一条 UUID 解析失败，就立刻中止任务，不触碰任何数据。

校验全部通过后，每个写端独立按序执行清理：

1. 通知 Core 在单个数据库事务内按有效 UUID 白名单精确删除多余玩家行，范围固定为 8 张表：`players`、`team_members`、`player_points`、`daily_player_stats`、`daily_match_results`、`daily_player_records`、`daily_map_player_stats`、`daily_pkw_records`。
2. 删除 AuthMe 中不在用户名白名单内的账号。
3. 清理 AuthBridge 本地状态中不在白名单内的条目，并向自身 target 上报 AuthMe 与 Core 的检查和删除明细。

Core 数据库事务若失败会整体回滚；AuthMe 与本地状态清理位于其后，失败时允许通过重试任务最终收敛。身份平台的账号资料和审计日志不受此任务影响。务必注意：如果已获准玩家的旧 UUID 尚未先通过身份迁移任务转到当前有效 UUID，这些旧 UUID 会被视作未获准数据一并清除。

## 6. AuthProxy 与 AuthBridge 准入边界

### AuthProxy 准入、缓存与备份恢复

AuthProxy 服务于启用统一 UUID 的 BungeeCord 链路。启动时先调用 `/api/internal/bridge/proxy-ban-snapshot` 拉取全部当前获准玩家的 `username`、`status`、`uuid`、有效封禁、显式 `maintenance` 状态和当前 outbox 游标；随后持续消费 `/api/internal/bridge/proxy-changes?after=<cursor>`，同步 `PROVISION`、`WHITELISTED`、`USERNAME_UPDATED`、`REVOKED`、`BANNED`、`UNBANNED` 的最终准入状态。改名事件会附带 `previousUsername`，Proxy 必须据此移除旧名称缓存。代理增量流不包含密码哈希，代理也不提交写端 ACK，仅在服务端独立推进只读游标。

玩家发起预登录时，AuthProxy 优先实时查询 `/api/internal/bridge/login-profile/<username>` 并将有效 UUID 写入代理连接，同时立即刷新内存档案并在 250 毫秒内合并原子写入本地 `state.properties`（快照同步、游标切换和插件关闭时则同步落盘）。离线缓存回退边界如下：

- **允许按 `offline-cache` 回退的场景**：仅限网络连接失败、DNS 解析失败、请求超时、HTTP 429 或 5xx。`max-stale-hours: 0` 表示档案不按时间自动失效，设置正数则限制允许缓存的最长陈旧时长；维护锁与未到期封禁绝不会因缓存过期而被绕过。
- **必须直接拒绝的场景**：鉴权失败（401/403）、其他 4xx、响应校验错误、未知玩家、缺少或非法 UUID、已撤销、已封禁以及维护中。Proxy 绝不在缺少 UUID 时生成离线 UUID。

若 `proxy-changes` 返回 `409 CURSOR_AHEAD_OF_OUTBOX` 或 `400 INVALID_CURSOR`（身份平台从备份恢复后旧游标超前），服务端不推进代理只读游标；Proxy 记录警告后立刻丢弃本地游标并重拉 `proxy-ban-snapshot`，用最新快照整体替换本地档案和封禁缓存，同时踢出快照中仍在线的被封禁玩家。若快照请求暂时失败，代理保持未初始化状态并在下一轮重试，期间旧缓存仍可继续服务离线回退；其他 HTTP 错误不会触发游标重置。

### AuthBridge 准入模式

AuthProxy 只要启用在 BungeeCord 上，就固定作为前端准入决策点，没有额外的准入切换开关。Paper 侧的 AuthBridge 则通过 `access.admission-owner` 明确协作分工：

```yaml
access:
  admission-owner: PROXY # PROXY 或 BRIDGE
```

| `admission-owner` | AuthBridge 在连接链路中的职责 |
| --- | --- |
| `PROXY`（默认） | 负责 AuthMe 账号与密码同步、显式 UUID 解析、后端实际 Bukkit UUID 校验、维护锁与迁移保护；普通未绑定与封禁准入交给 AuthProxy 判定，避免平台短暂同步延迟导致双重拦截 |
| `BRIDGE` | 除上述同步与校验外，直接使用本地白名单和 `state.yml` 封禁缓存拒绝未绑定或被封禁玩家，并在同步到撤销或封禁事件后主动踢出在线玩家；首次同步完成前是否拒绝连接由 `access.fail-closed-before-first-sync` 控制 |

两种模式都必须执行维护锁和 Bukkit UUID 一致性检查，绝不自行生成离线 UUID；两者都会将 `BANNED` / `UNBANNED` 持久化到 `state.yml`，确保日后切换模式或重启时不会丢失封禁状态。只要身份平台存在处于 `PENDING` 或 `FAILED` 状态的 `IDENTITY_MODE_MIGRATION`，预登录接口就会返回 `MAINTENANCE`，且快照与代理增量流必须显式携带 `maintenance: true`（缺少该字段时插件按响应不完整拒绝处理）。

### 代理转发票据与连接更替

`ProxyForwardingTicket` 用于保护 BungeeCord 到 Paper 和 Folia 后端的握手过程。AuthProxy 会先清除客户端自带的 `;cct=` 标记，再为每次后端连接按需签发新票据：票据头部包含协议版本、签发时间、12 字节随机数与 Bot 标志，HMAC-SHA256 覆盖头部、有效 UUID、规范化用户名与客户端 IP，并以无填充 Base64URL 附加在首个 NUL 之前的主机名上（保持后续 IP、UUID 与属性字段不变）。

AuthProxy 默认关闭签发；启用 `forwarding-ticket.enabled` 后与 AuthBridge 共用 AUTH 域密钥，World Worker 通过 `forwarding-ticket.hmac-secret` 读取同一密钥。AuthBridge 和 World Worker 各自独立校验时效、签名和本机随机数重放，`forwarding-ticket.mode` 默认 `DISABLED`，设为 `OPTIONAL` 允许缺票但拒绝无效票，设为 `REQUIRED` 则必须持有有效票据（平滑切换步骤见 [代理转发凭据](../01-getting-started/01-auth-deployment.md#代理转发凭据)）。转发票据只证明连接确实经由受信任代理转发，不能替代游戏内 AuthMe 密码登录。

每次转服或重连都会建立新连接并独立签发新票据。两端核对当前 UUID、目标后端及已验证的 Bot 标志，旧连接的断开事件不得清理已经生效的替代连接，未核验身份也不能继承任何豁免。正式参赛 Bot 的部署清单与临时凭据由 cc-web 和 `fleet-supervisor` 协同管理，测试租约、正式身份和维护控制任务彼此独立审计，日志只记录结果、时间与脱敏关联信息。

## 7. 联调与验收要点

接入或修改身份同步链路时，应逐项验证以下边界：

- 离线 UUID 算法与原版一致；`uuidSource=UUID` 缺失或非法时整条事件被拒；`ONLINE` 遇到 Mojang 404 或名称不匹配时直接失败，绝不回退离线算法。
- 写端 ACK 重试幂等，落后写端不会提前推进全局确认游标；代理同步流不含密码哈希，且代理不提交写端 ACK。
- 多写端场景下各节点独立领取和上报控制任务 target；任意节点迁移失败时平台不切换模式；未获准账号清理先完成整份白名单校验，Core 删除在单事务内原子回滚。
- 维护锁期间拒绝登录；AuthProxy 全量快照、改名旧缓存清理、撤销与封禁持久化正常，平台网络故障按策略回退，鉴权错误及其他 4xx 严格拒签。
- 同一账号在 AuthProxy、Yggdrasil 档案查询以及 Paper 后端 `Player#getUniqueId()` 中的 UUID 始终完全一致。

## 8. 日常排行榜快照推送

Core 开启 `leaderboard-sync.enabled` 后（默认关闭；启用后首次推送延迟 30 秒，推送周期不低于 60 秒），会使用 CORE 域密钥 `leaderboard-sync.hmac-secret` 与固定客户端 ID `cc-core`，按第 1 节相同的 HMAC 签名规则向 `POST /api/internal/bridge/leaderboards` 上报日常排行榜快照。请求体声明当前启用的日常游戏、非空榜单及每榜最多 100 名玩家：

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

身份平台收到快照后会依次校验游戏键、指标、格式与排序方向（`lowerBetter`）是否与注册表一致，并拒绝重复榜单、重复玩家或未来的生成时间戳。成绩按当前有效 UUID 关联未撤销的注册账号（未绑定账号不进入公开榜）。每个来源 `X-CC-Key-Id` 的最新快照会整批替换自身在所声明游戏下的旧提交；面对多来源数据时，公开榜按账号合并最优成绩（时间类取更短值，计数类取更大值，复合指标先取更大主值再取更短用时）。所有榜单快照持久化在平台数据库中，确保 Core 离线维护期间网页排行榜仍可正常访问。
