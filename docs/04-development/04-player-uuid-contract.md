# 玩家身份、登录链路与 UUID 契约

队伍、积分和比赛记录都按 UUID 关联玩家。管理员离线添加队员、玩家经代理登录、AuthMe 同步账号和 Core 写入成绩时，必须得到同一个 UUID。

因此，每套部署只能使用一种身份来源。查询失败或名称冲突时应停止操作，不能悄悄改用另一种算法。

## 1. 术语

| 术语 | 含义 |
| --- | --- |
| `OFFLINE` | 由玩家名计算的 Minecraft 离线 UUID，算法为 `UUID.nameUUIDFromBytes("OfflinePlayer:<name>")` |
| `PROFILE_UUID` | 由档案服务分配的 UUID，来源可以是 Mojang、统一身份平台或兼容 Yggdrasil 的服务 |
| 档案接口 | 按玩家名返回 UUID 的 HTTP 接口，路径为 `/users/profiles/minecraft/<name>` |
| 有效 UUID | 身份平台当前为玩家选定的 UUID |
| 原始身份 | 玩家旧资料使用的身份，分为离线身份和 Mojang 正版身份 |

`identity.mode` 只接受 `OFFLINE` 和 `PROFILE_UUID`。身份平台内部的模式和同步协议中的 `uuidSource` 都不能填写到这里。

## 2. Core 如何确定 UUID

在线玩家已经完成登录，Core 直接使用 `Player#getUniqueId()`。玩家不在线时，管理员通常只知道名字，Core 才需要按 `identity.mode` 查询或计算。

| 场景 | `OFFLINE` | `PROFILE_UUID` |
| --- | --- | --- |
| 操作在线玩家 | 使用当前 UUID，并确认它符合离线算法 | 使用当前 UUID，不再请求档案接口 |
| 按名字添加离线玩家 | 本地计算离线 UUID | 请求档案接口 |
| 查询失败 | 不涉及网络查询 | 停止操作，不写入任何数据 |

Core 和认证插件共用 `shared/common` 中的 `AuthIdentity`，保证名称检查和离线算法一致。密码、皮肤和身份切换由身份平台处理。

### 2.1 配置方式与部署对照

```yaml
identity:
  mode: OFFLINE
  profile-api-base-url: "https://api.mojang.com"
```

`identity.profile-api-base-url` 只在 `PROFILE_UUID` 模式下使用。

| 部署方式 | 模式 | 档案地址 | 登录 UUID 来源 |
| --- | --- | --- | --- |
| 独立离线服 | `OFFLINE` | 不使用 | Paper 离线身份 |
| 独立正版服 | `PROFILE_UUID` | `https://api.mojang.com` | Mojang |
| 统一身份平台 | `PROFILE_UUID` | 身份平台的档案接口 | AuthProxy 或 authlib-injector |
| 其他 Yggdrasil 服务 | `PROFILE_UUID` | 对应服务的档案接口 | 对应登录服务 |

不要用 `Bukkit.getOfflinePlayer(name).getUniqueId()` 查询从未进服的玩家。它的结果取决于服务器和 authlib-injector 的本地缓存，不能代表档案服务的正式结果。

修改 `identity.mode` 只影响之后的查询，不会改写已有数据。玩家的 UUID 需要改变时，必须先按 [UUID 迁移规范](#5-uuid-迁移规范) 执行。

### 2.2 一致性与名称冲突

**档案接口必须与登录结果一致。** 接口返回的 UUID 应与玩家实际进入 Paper 后的 UUID 完全相同。

以下结果都视为查询失败：

- HTTP 204、404 或其他非成功状态。
- 请求超时，或返回内容不是有效 JSON。
- UUID 缺失或格式错误。
- 返回的玩家名与查询目标不符。

**同名玩家不能自动接管旧数据。** 如果名称已经属于另一个 UUID，首次登录、离线建档和加入队伍都会被拒绝。管理员需要确认归属，再执行 UUID 迁移。判断冲突时只查 `players` 和 `team_members`，历史积分中的同名记录不能证明当前归属。

**改名只更新已确认的 UUID。** 普通改名和大小写变化不会改变积分归属。迁移时也只修改指定的旧 UUID，并保留替补标记 `isSubstitute`。

**界面操作锁定选中的玩家。** 管理员选择成员后，删除和换队都使用当时的队伍与 UUID。对象已经变化或发生同名冲突时，操作失败并提示重新选择。正式赛期间的名单锁定见 [队伍与身份](08-data-and-delivery.md#队伍与身份)。

### 2.3 从预登录到进服

Paper 先在异步线程执行预登录检查，稍后才创建玩家对象。Core 需要确保两次事件来自同一个连接。

1. `PlayerListener` 在预登录阶段检查身份，自动化测试 Bot 还要检查签名租约。
2. `PendingLogins` 用 UUID 和连接地址保存结果，有效期为 2 分钟。
3. 玩家进入服务器时一次性取出结果，并忽略大小写核对玩家名。
4. 结果缺失、过期或不符时拒绝进入，不在主线程重新查询数据库。

仅名称、IP 或旧连接的 UUID 相同，都不能重复使用预登录结果。测试 Bot 在等待 AuthMe 登录期间也要持续检查租约，租约失效后不能改按普通玩家处理。

### 2.4 同一玩家重新连接

队伍和比赛按 UUID 保存归属，在线状态则必须按具体连接判断。玩家快速重连时，新旧连接的 UUID 相同，实体编号也可能被复用。旧连接稍后触发的断开事件不能清理新连接。

| 步骤 | 处理方式 |
| --- | --- |
| 检查身份 | 确认 UUID 和登录状态，正式 Bot 还要检查账号与分队资格 |
| 完成重生 | 玩家仍处于死亡状态时，先执行原版重生 |
| 恢复比赛身份 | 读取本轮名册、复活时间和淘汰记录，重生不能让已出局玩家重新参赛 |
| 没有有效比赛 | 根据受管标记送回大厅，不使用死亡位置作为返回点 |
| 清理旧连接 | 按 [连接退休规则](03-spectator-visibility-contract.md#死亡原子复活与连接退休) 只清理旧状态 |

修改这部分代码时，至少测试并发首次登录、重复登录、同名冲突、租约失效、改名和替补重连。测试环境见 [隔离数据库与 Redis 集成测试](02-testing.md#隔离数据库与-redis-集成测试)。

## 3. 登录链路

使用 `PROFILE_UUID` 时，整条登录链路只能有一个组件改写 UUID，其他组件只检查结果。

```text
身份平台的档案接口
    |
    +-- 玩家登录 --> AuthProxy 或 authlib-injector --> Paper --> Core
    |
    +-- 管理员添加离线玩家 --------------------------------> Core
```

使用配套认证组件时，玩家依次经过三道检查：

1. AuthProxy 查询准入资格，并写入有效 UUID。
2. AuthBridge 核对 Paper 中的 UUID，玩家随后完成 AuthMe 密码登录。
3. Core 根据名册判断能否参加比赛。

三项结果不能互相代替。通过代理不代表已经登录 AuthMe，已经登录也不代表具有参赛资格。World Worker 使用代理转发的身份，再检查当前比赛的名册。

### 3.1 AuthProxy 与 AuthBridge 的分工

| 职责 | AuthProxy | AuthBridge，`PROXY` 模式 | AuthBridge，`BRIDGE` 模式 |
| --- | --- | --- | --- |
| 拒绝未绑定、撤销或封禁的玩家 | 负责 | 交给 AuthProxy | 负责 |
| 写入登录 UUID | 负责 | 不改写 | 不改写 |
| 核对 Paper 中的 UUID | 不涉及 | 负责 | 负责 |
| 同步 AuthMe 账号 | 不涉及 | 负责 | 负责 |
| 维护期间拦截登录 | 负责 | 负责 | 负责 |
| 移出刚失去资格的在线玩家 | 负责 | 交给 AuthProxy | 负责 |
| 保存封禁状态 | 代理本地 | 后端本地 | 后端本地 |

有 BungeeCord 时，推荐同时使用 AuthProxy 和 AuthBridge 的 `PROXY` 模式。没有代理，或希望由 Paper 独立检查时，使用 `BRIDGE` 模式。

纯 `OFFLINE` 部署如果不接入外部账号，不需要安装这两个组件。使用转发票据时，AuthProxy 会为每次后端连接签发新票据，配置方法见 [代理转发凭据](../01-getting-started/01-auth-deployment.md#代理转发凭据)。

### 3.2 平台不可用时

AuthProxy 可以在网络中断、超时、HTTP 429 或 5xx 时使用已同步的档案。缓存中的 UUID、撤销、封禁和维护状态继续有效。

从未同步过的玩家仍会被拒绝。平台拒绝鉴权、返回其他 4xx，或响应中的 UUID 无效时，也不能使用缓存。完整规则见 [登录准入](../03-reference/03-auth-bridge-protocol.md#6-登录准入)。

### 3.3 统一账号、Yggdrasil 与皮肤

身份平台可以把同一账号关联到不同的原始身份：

| 原始身份 | UUID 来源 |
| --- | --- |
| `OFFLINE` | 由服务器玩家名计算 |
| `MOJANG` | Mojang 正版档案 |

原始身份只说明旧数据使用哪个 UUID，不会改变 Core 的模式。平台对外的档案接口只能返回玩家当前的有效 UUID。没有绑定时应返回未找到，不能查询 Mojang 后冒充本服身份。

同时使用 AuthProxy 和 authlib-injector 时，两者必须返回相同的 UUID。平台可以从 Mojang 取得皮肤并转发 `textures`，但皮肤查询结果不能参与 UUID 的生成或修改。

## 4. AuthBridge 的协议边界

AuthBridge 只按照事件中的 `uuidSource` 解析身份。它不读取 Core 的 `identity.mode`，也不会把计算结果写回平台。

| `uuidSource` | 处理方式 | 适用场景 |
| --- | --- | --- |
| `UUID` | 检查并使用 `minecraftUuid` | 平台已经确定有效 UUID |
| `OFFLINE` | 用事件中的玩家名计算离线 UUID | 旧资料使用离线身份 |
| `ONLINE` | 查询 Mojang 并核对名称 | 旧资料使用正版身份 |

不同操作对身份字段的使用也不同：

| 操作 | 身份规则 |
| --- | --- |
| 创建账号 | 先解析 UUID，再写入 AuthMe 和本地状态 |
| 更新密码 | 只更新已有账号，不创建缺失账号 |
| 改名 | 使用原 AuthMe 名称定位账号，再更新 AuthMe、本地状态和 Core 名称 |
| 身份迁移 | 原样使用任务中的 `fromUuid` 和 `toUuid`，不重新计算 |

字段、重试和重新同步规则见 [AuthBridge 与 AuthProxy 同步协议](../03-reference/03-auth-bridge-protocol.md)。

## 5. UUID 迁移规范

只修改 `identity.mode` 不会迁移数据库。身份平台在服务器原始身份和统一身份之间切换时，要用一份固定的映射表更新全部数据。

### 准备

1. 停止全部比赛，并禁止玩家登录。
2. 备份 Core、AuthMe 和身份平台数据库。
3. 生成“玩家名、旧 UUID、新 UUID”映射表，人工核对重复项和缺失项。

### 执行

1. 在身份平台创建 `IDENTITY_MODE_MIGRATION` 任务。任务会固定保存每名玩家的 `fromUuid` 和 `toUuid`，并为所有启用的 AuthBridge 创建目标。
2. AuthBridge 开启维护锁，确认没有在线玩家和正在处理的登录。
3. AuthBridge 通过 `PlayerIdentityMigrationEvent` 把映射交给 Core。Core 在一个数据库事务内完成迁移。
4. Core 提交成功后，AuthBridge 再更新 AuthMe 和本地状态，并上报结果。
5. 所有后端成功后，身份平台切换身份模式。

Core 没有就绪、事务失败或等待超时时，AuthBridge 会上报失败，不会继续修改 AuthMe。

### 检查与恢复

开放登录前确认以下结果：

- 目标 UUID 没有重复，关联记录数量正确。
- 数据库中没有应迁移却仍使用旧 UUID 的记录。
- 档案接口返回的 UUID 与迁移结果一致。

任意后端失败时，保持维护状态，根据错误和备份处理后，使用同一份映射重试。不要按玩家当前名称重新生成映射，因为玩家可能在任务创建后改名。

日常添加离线队员使用普通身份规则。遇到同名但 UUID 不同的玩家时，也必须使用这套迁移流程。

## 6. 上线配置与验收

### 配置顺序

1. 选择 `identity.mode`。使用 `PROFILE_UUID` 时填写档案接口地址。
2. 设置 AuthBridge 的 `access.admission-owner`。有 AuthProxy 时用 `PROXY`，否则用 `BRIDGE`。
3. 用一个测试账号检查完整链路，确认档案接口、AuthProxy、Paper、Core 队伍和 AuthMe 使用同一 UUID。
4. 需要更换已有 UUID 时，先完成第 5 节的迁移，再开放登录。
5. 在隔离环境完成下表检查，然后应用到正式环境。

安装步骤和密钥见 [可选认证组件部署](../01-getting-started/01-auth-deployment.md)。

### Core 验收

| 场景 | 预期结果 |
| --- | --- |
| `OFFLINE` 模式添加离线玩家 | 写入离线 UUID，玩家登录后识别为同一人 |
| `PROFILE_UUID` 模式添加离线玩家 | 写入档案 UUID，玩家登录后识别队伍 |
| 档案不存在或接口故障 | 命令失败，数据库没有新记录 |
| 操作在线玩家 | 直接使用当前 UUID，不请求档案接口 |
| 同名但 UUID 不同 | 拒绝登录、建档和加队，提示执行迁移 |
| 显示正版皮肤 | 皮肤正常，登录 UUID 不变 |

### 登录组件验收

| 场景 | 预期结果 |
| --- | --- |
| AuthProxy 没有得到有效 UUID | 拒绝登录，不生成离线 UUID |
| 平台断网，玩家已同步且资格有效 | AuthProxy 按缓存策略允许登录 |
| 平台断网，玩家从未同步 | AuthProxy 拒绝登录 |
| 平台断网，AuthBridge 使用 `PROXY` | 接受代理已放行的连接，仍检查维护状态和 UUID |
| 平台断网，AuthBridge 使用 `BRIDGE` | 使用本地状态，首次同步前的行为由 `access.fail-closed-before-first-sync` 决定 |
| `UUID` 事件缺少有效值 | 拒绝事件 |
| `OFFLINE` 事件 | 结果与原版离线算法一致 |
| `ONLINE` 查询失败或名称不符 | 拒绝事件，不使用离线 UUID |
| 更新不存在账号的密码 | 不创建新账号 |
| 身份迁移失败 | 保持维护锁，重试使用原映射 |
