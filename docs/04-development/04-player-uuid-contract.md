# Player identity and UUIDs

Teams, scores and match records refer to players by UUID. A member added offline must have the same UUID at proxy login, AuthMe sync, Paper entry and scoring. Choose one source for the deployment. Stop on lookup failure or name conflict. Never fall back to a different algorithm.

## Core identity

Set `identity.mode` to `OFFLINE` or `PROFILE_UUID` only. Platform identity modes and event `uuidSource` values belong to separate protocols.

```yaml
identity:
  mode: OFFLINE
  profile-api-base-url: "https://api.mojang.com"
```

| Deployment | Mode | Login and offline lookup |
| --- | --- | --- |
| Standalone offline Paper | `OFFLINE` | Use `UUID.nameUUIDFromBytes("OfflinePlayer:<name>")` locally. |
| Standalone online Paper | `PROFILE_UUID` | Use Mojang at `https://api.mojang.com`. |
| Shared identity platform | `PROFILE_UUID` | Use AuthProxy or authlib-injector at login and the platform profile endpoint for lookup. |
| Other Yggdrasil provider | `PROFILE_UUID` | Use the matching login service and profile endpoint. |

For online players use `Player#getUniqueId()` without a profile request. In offline mode also compare it to the offline algorithm. Core and authentication plugins share `AuthIdentity` in `shared/common` for names and offline IDs. The platform manages passwords, skins and identity changes.

Only `PROFILE_UUID` uses `identity.profile-api-base-url`. To add an offline member, request `/users/profiles/minecraft/<name>`. Its effective UUID must match Paper login. For a player who never joined, avoid `Bukkit.getOfflinePlayer(name).getUniqueId()` because server and authlib-injector caches can differ from the official profile.

Stop without writing for HTTP 204, 404 or any unsuccessful response, timeout, invalid JSON, missing or malformed UUID or mismatched name. Changing `identity.mode` affects future lookups only. [Migrate](#uuid-migration) existing IDs separately.

### Names and ownership

Look for ownership in `players` and `team_members`. Names in historical scores cannot establish current ownership. A name belonging to a different UUID blocks first login, offline creation and team entry. Confirm ownership and migrate explicitly.

Rename only a confirmed UUID. Case changes leave points intact. Migrate only the specified old UUID and preserve `isSubstitute`. Menu removals and transfers must use the team and UUID captured at selection. If either changes or a conflict appears, reject the action and ask for a new selection. See [event roster locks](08-data-and-delivery.md#teams-and-identity).

### Prelogin and reconnect

1. During asynchronous Paper prelogin, `PlayerListener` checks identity and signed leases for automated test bots.
2. `PendingLogins` stores the result against UUID and connection address for two minutes.
3. On entry, consume the result once and compare names case-insensitively.
4. Reject missing, expired or mismatched results. Never repeat database work on the main thread.

A matching name, IP or old UUID alone cannot reuse prelogin. Keep validating test leases while awaiting AuthMe. Expiry cannot turn a bot into a regular player.

UUIDs persist across reconnects. Connections change and entity IDs can recur. Confirm login and UUID on the new connection. For tournament bots, also confirm account and team eligibility. Finish native respawn before reading roster, timers and elimination records. Never revive eliminated participants into gameplay. Without a valid match, use managed markers for lobby return and exclude death locations. Retire only the [old connection](03-spectator-visibility-contract.md#death-respawn-and-connection-cleanup).

Test concurrent first logins, duplicates, name collisions, expired leases, renames and substitute reconnects against [isolated storage](02-testing.md#database-and-redis-integration).

## Login flow

In `PROFILE_UUID`, only one component can rewrite UUIDs. Others compare results. Administrators adding offline players query the same profile service directly through Core.

1. AuthProxy admits the account and writes its effective UUID.
2. AuthBridge validates Paper's UUID. The player completes AuthMe password login.
3. Core evaluates the roster for match eligibility. Worker uses forwarded identity and checks its own match roster.

These decisions are independent. Proxy approval cannot replace password login or roster admission.

| Responsibility | AuthProxy | AuthBridge `PROXY` | AuthBridge `BRIDGE` |
| --- | --- | --- | --- |
| Reject unbound, revoked or banned accounts | Yes | Delegate to proxy | Yes |
| Write login UUID | Yes | No | No |
| Validate Paper UUID and sync AuthMe | No | Yes | Yes |
| Block maintenance logins | Yes | Yes | Yes |
| Disconnect newly ineligible players | Yes | Delegate to proxy | Yes |
| Store bans | Proxy | Backend | Backend |

With BungeeCord, pair AuthProxy with `PROXY`. For independent Paper admission or no proxy, use `BRIDGE`. A standalone offline installation without external accounts needs neither plugin. With [forwarding tickets](../01-getting-started/01-auth-deployment.md#forwarding-tickets), AuthProxy issues a fresh ticket per backend connection.

### Outages and profile sources

On network failure, timeout, HTTP 429 or 5xx, AuthProxy can reuse synced UUIDs, revocations, bans and maintenance state. Reject never-synced users. Authentication rejection, other 4xx responses and invalid UUIDs prohibit cache fallback. See [admission](../03-reference/03-auth-bridge-protocol.md#admission).

Original identity describes existing data. `OFFLINE` derives from the server name of the player. `MOJANG` comes from a Mojang profile. Neither changes Core's mode. Return only the currently selected effective UUID. For an unbound user, report no profile. Never substitute a Mojang lookup. AuthProxy and authlib-injector must agree when used together. Mojang skin `textures` can pass through without changing UUIDs.

## AuthBridge events

AuthBridge reads `uuidSource` from the event independently of `identity.mode`. It never writes a calculated UUID back to the platform.

| Source | Rule |
| --- | --- |
| `UUID` | Require a valid `minecraftUuid` supplied by the platform. |
| `OFFLINE` | Calculate the offline ID from the event player name. |
| `ONLINE` | Query Mojang and match the name. Reject failures without offline fallback. |

Resolve the UUID before creating an AuthMe account and local state. Password changes affect existing accounts only. For renames, locate the original AuthMe name before updating AuthMe, local state and Core. Migrations use `fromUuid` and `toUuid` unchanged. See the [sync protocol](../03-reference/03-auth-bridge-protocol.md) for retries and resync.

## UUID migration

Use a fixed mapping when switching between original and unified identities or resolving a confirmed name collision. Ordinary offline additions follow normal lookup rules.

1. Stop all games and close admission.
2. Back up Core, AuthMe and platform databases.
3. Prepare player name, old UUID and new UUID per row. Review duplicates and missing entries manually.
4. Create an `IDENTITY_MODE_MIGRATION` task on the platform. It freezes each pair of UUIDs and targets all enabled bridges.
5. AuthBridge locks maintenance and confirms that no players or pending logins remain.
6. AuthBridge submits the mapping to Core via `PlayerIdentityMigrationEvent`. Core migrates in one transaction.
7. Only after commit, AuthBridge updates AuthMe and local records and reports success. If Core is unready, times out or fails the transaction, the bridge reports failure before touching AuthMe.
8. After every backend succeeds, the platform switches mode.

Before reopening, confirm unique targets, matching related record counts, no remaining old IDs among targeted rows and agreement with profile lookup. If any backend fails, retain maintenance and investigate with the backups. Retry the same mapping. Names can change after task creation.

## Deployment tests

Choose the mode and profile URL, then configure `access.admission-owner` on AuthBridge. Use `PROXY` with AuthProxy and `BRIDGE` otherwise. Follow [authentication setup](../01-getting-started/01-auth-deployment.md). With a test account, compare the endpoint, proxy, Paper, Core team and AuthMe UUIDs. Complete any migration before opening login. Test in isolation before production.

| Scenario | Expected result |
| --- | --- |
| Offline addition in each mode | Login recognizes the same UUID and team. |
| Missing profile or endpoint failure | The command creates no record. |
| Online action or skin change | No redundant lookup or UUID change |
| Same name, different UUID | Block login, creation and team entry pending migration. |
| Missing proxy UUID | Deny without generating an offline UUID. |
| Outage with AuthProxy | Admit eligible synced accounts under cache rules and deny unknown accounts. |
| Outage with `PROXY` | Accept proxy approval subject to maintenance and UUID checks. |
| Outage with `BRIDGE` | Use local state and `access.fail-closed-before-first-sync` before initial sync. |
| Sync events | Reject invalid `UUID` and failed `ONLINE` events. Match vanilla `OFFLINE` calculation. Keep missing password targets absent. |
| Migration failure | Preserve the maintenance lock and reuse the fixed mapping. |
