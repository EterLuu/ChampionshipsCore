# AuthBridge 与 AuthProxy 同步协议

ChampionshipsCore 可以独立运行。接入 cc-web 等身份平台时，AuthProxy 和 AuthBridge 负责把平台的账号、准入和封禁状态带到游戏服。

| 组件 | 位置 | 职责 |
| --- | --- | --- |
| AuthProxy | BungeeCord | 在玩家登录前检查准入资格，并写入正确的 UUID |
| AuthBridge | 每台 Paper 后端 | 同步 AuthMe 账号，核对玩家的实际 UUID，执行账号维护任务 |

两端分别保存同步进度，一端暂停不会影响另一端。本文说明它们与身份平台之间的接口，以及失败、重试和恢复的规则。插件配置见 [配套插件](../03-operations/01-configuration-reference.md#配套插件)，部署步骤见 [可选认证组件部署](../01-getting-started/01-auth-deployment.md)。

## 1. 请求签名与长轮询

### 签名方式

所有内部接口使用 HMAC-SHA256 签名。待签名文本由下面五行组成，行间用一个 `\n` 分隔，末尾不加换行：

```text
METHOD
PATH
TIMESTAMP
REQUEST_ID
SHA256_BODY
```

`PATH` 不包含查询参数。`SHA256_BODY` 是请求体 UTF-8 字节的 SHA-256 摘要，请求体为空时也要计算。签名结果使用小写十六进制。

请求必须带有以下四个请求头：

| 请求头 | 内容 |
| --- | --- |
| `X-CC-Key-Id` | 客户端标识，例如 `auth-bridge` |
| `X-CC-Timestamp` | Unix 毫秒时间戳，允许 60 秒误差 |
| `X-CC-Request-Id` | 请求编号，在时间窗口内不能重复 |
| `X-CC-Signature` | 签名结果 |

`X-CC-Key-Id` 只说明请求来自谁，不参与签名计算。平台根据它选择密钥，并限制可访问的接口。

### 密钥域

| 密钥域 | 客户端标识 | 可访问的接口 |
| --- | --- | --- |
| AUTH | `auth-bridge` | 账号变更、快照、同步确认和维护任务 |
| AUTH | `auth-proxy` | 登录档案、准入快照和代理变更 |
| CORE | `cc-core` | 赛事同步、成绩上传、日常排行榜和测试租约 |
| BOT | `cc-bot` | 正式参赛 Bot 的清单、凭据、状态和心跳 |

AuthProxy 和 AuthBridge 使用同一把 AUTH 密钥。不同密钥域不能共用密钥，每把密钥至少为 32 个 UTF-8 字节。生成与填写方法见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。

### 接口一览

| 调用方 | 接口 | 用途 |
| --- | --- | --- |
| AuthBridge | `GET /api/internal/bridge/snapshot` | 取得完整账号快照 |
| AuthBridge | `GET /api/internal/bridge/changes` | 按 `after` 和 `limit` 取得后续变更 |
| AuthBridge | `POST /api/internal/bridge/ack` | 确认已经处理的变更 |
| AuthBridge | `GET /api/internal/bridge/control-job` | 领取维护任务 |
| AuthBridge | `POST /api/internal/bridge/control-jobs/<id>/complete` | 上报维护任务结果 |
| AuthProxy | `GET /api/internal/bridge/login-profile/<username>` | 登录时查询玩家档案 |
| AuthProxy | `GET /api/internal/bridge/proxy-ban-snapshot` | 取得准入与封禁快照 |
| AuthProxy | `GET /api/internal/bridge/proxy-changes` | 取得后续准入变更 |
| Core | `POST /api/internal/bridge/leaderboards` | 推送日常排行榜 |

正式 Bot 使用 `/api/internal/bot-runtime/` 下的独立接口：`GET manifest`，以及 `POST credentials`、`outbox-status`、`deactivate` 和 `heartbeat`。

### 长轮询

两端处理完积压变更后，会在请求中加入 `waitMs`，等待平台返回新事件。有事件时平台立即返回，到时仍没有事件则返回空页。

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `api.long-poll-seconds` | 20 | 每次等待的秒数，最大 25。设为 0 时关闭长轮询 |
| `api.poll-seconds` | 10 | 关闭长轮询后的请求间隔，也是连续失败时的最长重试间隔 |

客户端会在普通读取超时之外，加上等待时间和 2 秒余量，所以长轮询不会被误判为超时。请求失败后依次等待 1 秒、2 秒和 5 秒，之后按 `api.poll-seconds` 重试。

还有数据没有处理完时，下一次请求不会等待。例如 AuthBridge 收到满页事件，或仍有确认没有送达。AuthProxy 完成首次快照或刚收到变更后也会立即继续。

维护任务使用单独的接口。平台创建任务时如果没有同时唤醒变更请求，AuthBridge 可能要等当前长轮询结束后才能发现任务。

## 2. 账号事件

### 事件类型

| 事件 | AuthBridge 的处理 | 需要 UUID |
| --- | --- | --- |
| `PROVISION` | 创建或更新账号并写入密码 | 是 |
| `PASSWORD_UPDATED` | 更新已有 AuthMe 账号的密码，不会创建缺失的账号 | 是 |
| `USERNAME_UPDATED` | 更新玩家名 | 是 |
| `WHITELISTED` | 记录准入资格 | 是 |
| `REVOKED` | 撤销准入资格 | 否 |
| `BANNED` | 记录封禁原因和到期时间 | 否 |
| `UNBANNED` | 解除封禁 | 否 |

每个账号带有递增的 `version`。收到比本地更旧的版本时，AuthBridge 会跳过，避免重放覆盖新数据。

### 身份字段

| 字段 | 要求 |
| --- | --- |
| `username`、`authmeUsername` | 匹配 `[A-Za-z0-9_]{3,16}`，用于身份解析和 AuthMe 账号 |
| `uuidSource` | 取 `UUID`、`OFFLINE` 或 `ONLINE`。需要 UUID 的事件缺少它，或填了其他值时会被拒绝 |
| `minecraftUuid` | `uuidSource` 为 `UUID` 时必填，可以省略连字符 |
| `passwordHash` | 下发密码时必填，必须是 BCrypt 哈希 |

`uuidSource` 决定 AuthBridge 如何得到有效 UUID：

| 取值 | 解析方式 |
| --- | --- |
| `UUID` | 直接使用事件中的 `minecraftUuid` |
| `OFFLINE` | 对 `OfflinePlayer:<username>` 使用原版离线算法 |
| `ONLINE` | 向 Mojang 查询，并核对返回的玩家名 |

`ONLINE` 默认使用 Mojang 官方服务，也可以通过 AuthBridge 的 `mojang-profile-base-url` 指定其他地址。查询返回 404、网络失败、格式错误或名称不符时，事件处理失败，不会改用离线 UUID。

身份平台内部可能还有 `SERVER_UUID`、`CUSTOM_UUID` 等状态。下发事件前必须先转换成上表中的一种，因为 AuthBridge 不知道平台的内部规则。

## 3. 应用变更与恢复

### 处理顺序

AuthBridge 按事件编号从小到大处理。一页事件全部成功后，会依次执行：

1. 把账号状态、下一页游标和待确认游标写入 `state.yml`。
2. 调用确认接口，内容为 `{ "through": "<cursor>" }`。
3. 确认成功后，清除待确认游标。

先落盘再确认，可以保证进程崩溃后不会丢失已经确认的变更。确认请求没有送达时会自动重试，重复确认不会改变结果。

一页中途失败时，进度停在最后一条成功的事件，下次从失败的事件继续。

身份平台分别记录每个客户端的游标。只有所有已启用的 AuthBridge 都处理完某条事件，平台才认为它已经完成。某台后端落后时，平台不会跳过它尚未收到的事件。

### 平台回退后的重新同步

身份平台从较早的备份恢复后，游戏服保存的游标可能大于平台已有的事件编号。平台会返回 `409 CURSOR_AHEAD_OF_OUTBOX` 或 `400 INVALID_CURSOR`。继续重试没有意义，AuthBridge 会按以下步骤重新同步：

1. 清除待确认游标，把进度归零，并在 `state.yml` 中记录 `resynchronizing: true`。
2. 取得完整快照，只保留快照中的账号，并用快照替换本地封禁列表。快照不含封禁时，由后续事件补齐。
3. 从头重放事件，直到返回的事件少于一页。
4. 清除同步标记，再检查在线玩家，移出不再具备资格的人。

重放过程中不会踢出玩家，因为旧事件可能包含已经过期的撤销或封禁。本地游标格式损坏时也使用这套流程。

游标本来就是 `0`，或错误来自鉴权等其他原因时，不会重新同步。这类问题需要先排查平台或密钥。

AuthBridge 自行负责准入，并开启 `access.fail-closed-before-first-sync` 时，重新同步期间会拒绝新登录。

## 4. 维护任务

维护任务用于批量修改账号。身份平台为每台启用的 AuthBridge 生成独立目标，每台后端只领取和上报自己的部分。

### 共同流程

1. AuthBridge 开启维护锁，拒绝新连接。
2. 等待在线人数归零，并且没有正在处理的登录。在此之前任务保持等待。
3. 校验完整任务内容，然后修改数据。
4. 保存执行结果并上报。上报失败时重发结果，不会重复执行任务。

AuthBridge 等待 Core 完成数据库操作的时间上限为 60 秒。失败时上报具体原因，由管理员处理后在平台重试。

身份迁移失败后，后端会继续保持维护锁，防止玩家以错误的 UUID 进入。其他两种任务失败后会解除维护锁。

### 任务类型

| 任务 | 作用 |
| --- | --- |
| `IDENTITY_MODE_MIGRATION` | 把全部玩家数据从旧 UUID 迁移到新 UUID |
| `AUTHME_IMPORT_MISSING` | 只补建 AuthMe 中缺少的账号，不修改已有账号 |
| `AUTHME_REMOVE_UNKNOWN` | 删除未获准账号及其游戏数据 |

### 身份迁移

创建 `IDENTITY_MODE_MIGRATION` 时，平台会记录每名玩家的 `fromUuid` 和 `toUuid`。之后即使玩家改名，重试也使用同一份映射，不会重新推导。

1. AuthBridge 检查每条记录的 `accountId`、`username`、`fromUuid` 和 `toUuid`。账号或目标 UUID 重复时拒绝整个任务。
2. Core 在一个数据库事务内迁移游戏数据，具体规则见 [UUID 迁移规范](../04-development/04-player-uuid-contract.md#5-uuid-迁移规范)。
3. AuthBridge 更新 AuthMe 和本地状态，然后上报成功。

所有后端都成功后，平台才会切换身份模式。任何一台失败，整个任务都会标记为 `FAILED`，代理继续拦截登录。重试时只处理尚未完成的后端。

### 补建缺失账号

`AUTHME_IMPORT_MISSING` 使用平台提供的 BCrypt 哈希创建缺失账号，并上报检查和导入的数量。已有账号的密码不会改变。

## 5. 未获准账号清理

`AUTHME_REMOVE_UNKNOWN` 以平台中所有未撤销的绑定作为保留名单。AuthBridge 会先检查整份名单。出现重复的玩家名、账号编号或有效 UUID，或任何一个 UUID 无法解析时，任务立即停止，不会删除数据。

名单通过后，按以下顺序清理：

1. Core 在一个数据库事务内，删除不在 UUID 名单中的玩家数据。
2. AuthMe 删除不在玩家名名单中的账号。
3. AuthBridge 清理本地状态，并上报各部分的检查和删除数量。

Core 只清理以下 8 张表：

| 类别 | 数据表 |
| --- | --- |
| 玩家与队伍 | `players`、`team_members` |
| 正式赛积分 | `player_points` |
| 日常数据 | `daily_player_stats`、`daily_match_results`、`daily_player_records`、`daily_map_player_stats`、`daily_pkw_records` |

数据库操作失败会整体回滚。AuthMe 或本地状态清理失败时，可以重试任务继续处理。平台中的账号资料和审计日志不受影响。

> [!WARNING]
> 已获准玩家如果还在使用旧 UUID，必须先完成身份迁移。清理任务只按当前有效 UUID 判断，会把旧 UUID 下的数据当作未获准数据删除。

## 6. 登录准入

### AuthProxy

AuthProxy 启动后先取得 `proxy-ban-snapshot`，再持续读取 `proxy-changes`。数据包含准入状态、有效 UUID、封禁和维护标记，不包含密码哈希。AuthProxy 只读取变更，不提交同步确认。

玩家改名时，事件中的 `previousUsername` 用来清除旧名称的缓存。在线玩家被封禁、撤销资格或解除绑定后，代理会断开连接。

玩家登录时，AuthProxy 实时查询登录档案。查询期间账号状态如果发生变化，会再查询一次，避免使用刚刚过期的结果。成功的档案会写入本地缓存。

身份平台暂时不可用时，是否使用缓存取决于失败原因：

| 情况 | 处理方式 |
| --- | --- |
| 网络中断、DNS 失败、超时、HTTP 429 或 5xx | 开启 `offline-cache.enabled` 时，允许使用已同步的档案 |
| HTTP 401、403 或其他 4xx | 拒绝登录 |
| 响应内容不完整或 UUID 无效 | 拒绝登录 |
| 玩家未知、已撤销、已封禁，或平台正在维护 | 拒绝登录 |

`offline-cache.max-stale-hours` 设为 `0` 时，缓存不会按时间失效。设置正数可以限制缓存时间。缓存过期不会解除本地已知的维护锁和封禁。AuthProxy 缺少 UUID 时只会拒绝登录，不会自行生成。

平台回退导致游标失效时，AuthProxy 会丢弃旧游标并重新取得快照，整体替换缓存，再断开快照中已被封禁的在线玩家。取得新快照前，旧缓存仍可用于短暂断网。

### AuthBridge

`access.admission-owner` 决定由谁判断普通玩家的准入资格：

```yaml
access:
  admission-owner: PROXY
  fail-closed-before-first-sync: true
```

| 取值 | 适用情况 | AuthBridge 的行为 |
| --- | --- | --- |
| `PROXY` | 已部署 AuthProxy，默认使用 | 不重复检查普通玩家的绑定和封禁，避免两端同步时间不同造成误拦 |
| `BRIDGE` | 由 Paper 后端负责准入 | 根据本地状态拒绝未绑定或已封禁的玩家，并移出刚失去资格的在线玩家 |

`access.fail-closed-before-first-sync` 只在 `BRIDGE` 模式下控制首次同步完成前是否拒绝登录。

无论使用哪种模式，以下检查都不会关闭：

- 正在维护或本地状态损坏时，拒绝登录。
- 玩家在 Paper 中的 UUID 必须与平台记录一致。
- Bot 必须来自允许的网络地址。
- 开启转发票据后，必须通过票据检查。

两种模式都会保存封禁状态，日后切换时不会丢失。平台存在等待中或失败的身份迁移时，登录档案返回 `MAINTENANCE`，快照和代理变更也必须明确带有 `maintenance: true`。插件不会猜测缺失的维护字段，而会拒绝不完整的响应。

### Bot 账号

`bot.username-prefix` 用来识别 Bot，默认是 `autobot`。`bot.allowed-cidrs` 是允许的来源网段，留空时拒绝全部 Bot。AuthProxy 和 AuthBridge 都会检查来源。Bot 被撤销后，无论使用哪种准入模式都会断开。

正式参赛 Bot 的名单和临时凭据由 cc-web 与 `fleet-supervisor` 管理，测试 Bot 使用单独的签名租约，两者不能互相代替。

### 代理转发票据

BungeeCord 与后端之间需要确认连接确实来自受信任的代理。AuthProxy 为每次后端连接签发一张短期票据，由 AuthBridge 和 World Worker 验证。

| 校验内容 | 规则 |
| --- | --- |
| 签名 | 覆盖玩家 UUID、规范化的玩家名、来源 IP、签发时间、随机数和 Bot 标记 |
| 有效期 | 由 `forwarding-ticket.ttl-seconds` 控制，默认 60 秒，最多允许签发时间超前 30 秒 |
| 重放 | 每台后端记录用过的随机数，不接受重复票据 |

票据附加在握手主机名中，标记为 `;cct=`，原有的 IP、UUID 和属性字段保持不变。AuthProxy 签发前会清除客户端自带的同名标记。

签发由 AuthProxy 的 `forwarding-ticket.enabled` 开启。后端通过 `forwarding-ticket.mode` 决定如何检查：

| 模式 | 没有票据 | 票据无效 |
| --- | --- | --- |
| `DISABLED`，默认 | 允许 | 不检查 |
| `OPTIONAL` | 允许 | 拒绝 |
| `REQUIRED` | 拒绝 | 拒绝 |

AuthBridge 使用已有的 AUTH 密钥验证，World Worker 从自己的 `forwarding-ticket.hmac-secret` 读取同一把密钥。密钥配置错误时，后端会拒绝带票据的登录，不会悄悄关闭检查。安全切换步骤见 [代理转发凭据](../01-getting-started/01-auth-deployment.md#代理转发凭据)。

票据只证明连接经过受信任的代理，不能代替 AuthMe 登录。转服和重连都会产生新连接和新票据，旧连接随后断开时，不能清理已经接替它的新连接。

## 7. 联调与验收要点

修改身份平台或同步插件后，至少检查以下场景：

| 场景 | 预期结果 |
| --- | --- |
| 玩家经过代理登录 | 平台档案、AuthProxy 和 Paper 的 `Player#getUniqueId()` 完全一致 |
| `UUID` 来源缺少有效 UUID | 事件失败，进度停在前一条 |
| `ONLINE` 查询失败或名称不符 | 事件失败，不生成离线 UUID |
| 确认请求丢失 | 自动重试，不会重复修改账号 |
| 一台后端落后 | 平台不会提前完成该事件 |
| 平台恢复旧备份 | 两端重新取得快照，封禁和准入状态正确 |
| 玩家改名 | 旧名称不能继续使用缓存登录 |
| 平台短暂断网 | 仅已同步玩家可以按缓存策略登录 |
| 平台拒绝签名 | 不使用缓存，直接拒绝登录 |
| 一台后端迁移失败 | 平台不切换身份模式，维护锁保持开启 |
| 清理名单存在重复或无效 UUID | 不删除任何数据 |

还要检查代理变更和日志，确认其中没有密码哈希、密钥或完整票据。

## 8. 日常排行榜快照推送

Core 开启 `leaderboard-sync.enabled` 后，会把日常排行榜推送到 `POST /api/internal/bridge/leaderboards`。请求使用 CORE 密钥和第 1 节的签名方式，客户端标识为 `cc-core`。这项功能默认关闭。

启动 30 秒后进行首次推送，之后的间隔不少于 60 秒。每个榜单最多包含 100 名玩家：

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

| 字段 | 含义 |
| --- | --- |
| `games` | 本次快照覆盖的游戏，没有成绩的游戏也会列出 |
| `boards` | 有成绩的榜单 |
| `metric`、`format`、`lowerBetter` | 指标、显示格式和排序方向 |
| `map` | 地图名，不区分地图时为 `null` |
| `tieDurationMs` | 主成绩相同时比较的用时，不使用时为 `-1` |
| `generatedAt` | 快照生成时间，使用 Unix 毫秒 |

平台会检查游戏、指标、格式和排序方向，并拒绝重复榜单、重复玩家和来自未来的时间戳。每次推送会替换同一来源在 `games` 所列游戏中的旧数据。

公开榜单只显示已绑定且未撤销的账号。有多个来源时，按账号保留最好的一项成绩。计时项目取较短用时，计数项目取较大数值，主成绩相同时再比较用时。快照保存在平台数据库中，因此 Core 停机时网页仍能显示最近一次数据。
