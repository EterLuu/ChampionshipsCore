# Account synchronization protocol

Core can run alone. With an identity platform such as cc-web, AuthProxy admits players at BungeeCord and supplies their registered UUID. AuthBridge on each Paper backend syncs AuthMe, compares the login UUID, and runs account maintenance. Each client keeps its own cursor, so one can pause while another continues. See [installation](../01-getting-started/01-auth-deployment.md) and [configuration](../03-operations/01-configuration-reference.md#companion-plugins).

## Signed requests

Sign the following five lines with HMAC-SHA256. Separate them with a single `\n` and omit the final newline. Exclude the query string from `PATH`. Hash the UTF-8 body bytes with SHA-256 even for an empty body. Encode the signature as lowercase hexadecimal.

```text
METHOD
PATH
TIMESTAMP
REQUEST_ID
SHA256_BODY
```

| Required header | Value |
| --- | --- |
| `X-CC-Key-Id` | Client identity. The platform selects a key and limits routes by identity. This field stays outside the signed input. |
| `X-CC-Timestamp` | Unix milliseconds with a 60-second tolerance |
| `X-CC-Request-Id` | Unique request ID within the time window |
| `X-CC-Signature` | Signature |

Use separate [secrets](../03-operations/01-configuration-reference.md#signing-keys) of at least 32 UTF-8 bytes for AUTH, CORE, and BOT. Only AuthBridge and AuthProxy share AUTH for HTTP calls.

| Key | Client | Scope |
| --- | --- | --- |
| AUTH | `auth-bridge` | Accounts, snapshots, acknowledgments, maintenance |
| AUTH | `auth-proxy` | Profiles, admission snapshots, proxy changes |
| CORE | `cc-core` | Events, results, daily rankings, test leases |
| BOT | `cc-bot` | Competition bot roster, credentials, status, heartbeat |

Use the `/api/internal/bridge/` prefix for these routes.

| Client | Method and relative path | Purpose |
| --- | --- | --- |
| AuthBridge | `GET snapshot` | Read all accounts. |
| AuthBridge | `GET changes` | Read a page with `after` and `limit`. |
| AuthBridge | `POST ack` | Confirm processed events. |
| AuthBridge | `GET control-job` | Claim maintenance work. |
| AuthBridge | `POST control-jobs/<id>/complete` | Report the result. |
| AuthProxy | `GET login-profile/<username>` | Resolve a login. |
| AuthProxy | `GET proxy-ban-snapshot` | Read admission and bans. |
| AuthProxy | `GET proxy-changes` | Read later admission changes. |
| Core | `POST leaderboards` | Replace daily rankings. |

Competition bots use `/api/internal/bot-runtime/` with `GET manifest` and POST requests to `credentials`, `outbox-status`, `deactivate`, and `heartbeat`.

### Long polling

After catching up, both clients send `waitMs`. The platform returns new events immediately or an empty page at timeout. `api.long-poll-seconds` defaults to 20 and permits up to 25. Zero selects ordinary polling at `api.poll-seconds` (default 10). Clients add the wait and two seconds to their normal read timeout. After failure they wait one, two, and five seconds, then use the polling interval.

AuthBridge immediately continues a full page or pending acknowledgment. AuthProxy continues after a snapshot or changes. Maintenance uses a separate route. If job creation does not wake a change request, discovery can wait until the current poll ends.

## Account events

AuthBridge skips older account `version` values so replay cannot overwrite newer data.

| Event | Action | UUID required |
| --- | --- | --- |
| `PROVISION` | Create or update an account and set its password. | Yes |
| `PASSWORD_UPDATED` | Change an existing AuthMe password without creating an account. | Yes |
| `USERNAME_UPDATED` | Rename the player. | Yes |
| `WHITELISTED` | Record eligibility. | Yes |
| `REVOKED` | Remove eligibility. | No |
| `BANNED` | Record reason and expiry. | No |
| `UNBANNED` | Lift the ban. | No |

`username` and `authmeUsername` must match `[A-Za-z0-9_]{3,16}`. Supply a BCrypt `passwordHash` when sending a password. For events that need a UUID, reject a missing or unknown `uuidSource`. Convert internal platform states such as `SERVER_UUID` or `CUSTOM_UUID` to a supported source before delivery.

| Source | Resolution |
| --- | --- |
| `UUID` | Require `minecraftUuid`. Hyphens are optional. |
| `OFFLINE` | Apply Minecraft's offline algorithm to `OfflinePlayer:<username>`. |
| `ONLINE` | Query Mojang or `mojang-profile-base-url` and match the returned name. |

For `ONLINE`, a 404, network failure, malformed response, or name mismatch fails the event. Never fall back to an offline UUID.

## Delivery and recovery

Process events in ascending ID order. On a partial failure, keep progress through the last success and retry the failed event next. After a successful page, AuthBridge takes these steps.

1. Save account state, next cursor, and pending acknowledgment in `state.yml`.
2. Send `{ "through": "<cursor>" }` to the acknowledgment route.
3. Clear the pending cursor only after success.

Writing first protects acknowledged events across crashes. Lost acknowledgments retry safely. The platform tracks each enabled bridge and marks an event complete only after all of them process it.

After a platform restore, a saved cursor can exceed the event log. For `409 CURSOR_AHEAD_OF_OUTBOX` or `400 INVALID_CURSOR` on a nonzero cursor, or a corrupt local cursor, AuthBridge rebuilds state.

1. Clear the pending acknowledgment, reset the cursor, and save `resynchronizing: true`.
2. Replace accounts and bans from a fresh snapshot. If it omits bans, replay supplies them.
3. Replay from the start until a page returns fewer events than the limit.
4. Clear the flag and remove online players who no longer qualify.

Do not kick players mid-replay. Old events can contain expired bans or revocations. In `BRIDGE` mode, `access.fail-closed-before-first-sync` also blocks new logins during recovery. For a cursor already at zero or unrelated errors such as authentication failures, investigate the platform or key instead.

## Maintenance jobs

The platform creates one target per enabled backend. Each bridge handles only its own target.

1. Lock admission. Wait for zero online players and no login in progress.
2. Validate the complete job before making changes. Allow Core up to 60 seconds for database work.
3. Save and report the result. If reporting fails, resend the result without repeating the job.

For a failed operation, report the cause and let an administrator retry from the platform after repair. A failed identity migration retains the maintenance lock. The other two operations release it.

### Migrate identities

`IDENTITY_MODE_MIGRATION` freezes `fromUuid` and `toUuid` at creation, even if names change before retry. AuthBridge validates both fields, `accountId`, and `username`. A duplicate account or target UUID rejects the entire job. Core [moves the game data](../04-development/04-player-uuid-contract.md#uuid-migration) in one transaction. AuthBridge updates AuthMe and local state, then reports success.

The platform changes identity mode only after every backend succeeds. One failure makes the job `FAILED` and keeps proxy logins blocked. Retry only incomplete backends.

### Restore or remove accounts

`AUTHME_IMPORT_MISSING` creates missing accounts with the supplied BCrypt hashes. It reports inspected and imported counts and leaves existing passwords intact.

Before `AUTHME_REMOVE_UNKNOWN`, migrate approved players who still use old UUIDs. Cleanup deletes their old data if those IDs are absent from the current list.

AuthBridge uses every non-revoked binding as the keep list. Duplicate names, account IDs, effective UUIDs, or an unresolved UUID stop the job before deletion.

1. Core removes records outside the UUID list in one transaction.
2. AuthMe removes accounts outside the username list.
3. AuthBridge clears obsolete local state and reports counts for each stage.

| Scope | Tables Core can clean |
| --- | --- |
| Players and membership | `players`, `team_members` |
| Event scores | `player_points` |
| Daily results | `daily_player_stats`, `daily_match_results`, `daily_player_records`, `daily_map_player_stats`, `daily_pkw_records` |

Database failure rolls back the transaction. AuthMe and local cleanup can retry. Platform accounts and audit records stay intact.

## Admission

AuthProxy starts with `proxy-ban-snapshot` and follows `proxy-changes` without acknowledgments. Both carry eligibility, effective UUIDs, bans, and maintenance state. Exclude password hashes. On rename, evict `previousUsername`. Disconnect online players after a ban, revocation, or unbinding.

At login, request a live profile. If state changes during the request, repeat it once. Cache successful profiles.

| Condition | Decision |
| --- | --- |
| Network or DNS failure, timeout, HTTP 429 or 5xx | If `offline-cache.enabled` allows it, use a previously synced profile within its age limit. |
| Other 4xx, including 401 and 403 | Reject without fallback. |
| Incomplete response, invalid or missing UUID | Reject. Never generate a substitute UUID. |
| Unknown, revoked, banned, or under maintenance | Reject. |

`offline-cache.max-stale-hours` of zero disables time expiry. An expired cache cannot lift a known ban or lock. After cursor invalidation, AuthProxy discards the cursor, replaces the cache with a new snapshot, then disconnects banned players. The previous cache can still cover temporary outages until replacement.

```yaml
access:
  admission-owner: PROXY
  fail-closed-before-first-sync: true
```

In default `PROXY` mode, AuthBridge leaves ordinary bans and eligibility to the proxy to avoid conflicting sync times. In `BRIDGE` mode, it enforces local eligibility, removes newly ineligible players, and honors the first-sync gate. Both modes persist bans and require a healthy local state, no maintenance, a matching Paper UUID, allowed bot source, and applicable forwarding ticket checks.

During pending or failed identity migration, profiles return `MAINTENANCE`. Snapshots and changes must explicitly include `maintenance: true`. Clients reject incomplete responses.

### Bot accounts and forwarding

Both plugins restrict bot sources. The fallback `bot.username-prefix` defaults to `autobot`. An empty `bot.allowed-cidrs` blocks all matching bots. Revocation disconnects bots in either mode. Competition credentials come from cc-web and `fleet-supervisor`. Test bots require separate signed leases.

With `forwarding-ticket.enabled`, AuthProxy issues a fresh ticket for every backend connection. It removes client-supplied `;cct=` markers and appends its own marker to the handshake hostname. Existing IP, UUID, and property fields stay intact. The signature covers UUID, normalized name, source IP, issue time, nonce, and bot flag. Each backend rejects nonce reuse. The default `forwarding-ticket.ttl-seconds` is 60 with at most 30 seconds of future skew.

`forwarding-ticket.mode` defaults to `DISABLED`. `OPTIONAL` accepts an absent ticket but rejects invalid ones. `REQUIRED` rejects both absent and invalid tickets. AuthBridge uses AUTH and Worker reads the same key from `forwarding-ticket.hmac-secret`. A bad key fails ticket validation. See the [rollout procedure](../01-getting-started/01-auth-deployment.md#forwarding-tickets).

A ticket proves proxy origin. AuthMe still handles login. When an old connection closes after transfer or reconnection, preserve the new connection.

## Integration tests

- Compare the platform UUID with AuthProxy and Paper `Player#getUniqueId()`. Test missing UUIDs and failed or mismatched online lookups. Progress must stop before the failed event.
- Drop an acknowledgment, delay one backend, then restore an earlier platform backup. Expect no repeated account change or premature completion. Compare both refreshed snapshots, bans, and admission state.
- Rename a player and try the old cached name. During an outage admit only eligible synced profiles. Reject a bad signature even with a cache.
- Fail one migration target and make sure that the mode stays unchanged and admission stays locked. Submit a duplicate or invalid cleanup list and confirm zero deletions.
- Inspect proxy changes and logs for password hashes, secrets, or complete tickets. They must contain none.

## Daily leaderboard snapshots

With `leaderboard-sync.enabled` on, Core signs `POST /api/internal/bridge/leaderboards` as `cc-core` with CORE. Uploads default to off. The first upload runs 30 seconds after startup. Later uploads are at least 60 seconds apart. Each board holds up to 100 players.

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

`games` covers every game in scope, even without results. `boards` includes only populated boards. `metric`, `format`, and `lowerBetter` define measurement, display, and ordering. A global board has `map: null`. `tieDurationMs` breaks ties or takes `-1` when unused. `generatedAt` uses Unix milliseconds.

The platform validates games, metrics, formats, and ordering. It rejects duplicate boards, duplicate players, and future timestamps. A snapshot replaces the same source's data for all listed games. The site retains it while Core is offline.

Public boards show only bound, non-revoked accounts. Across sources, keep each account's shortest time or highest count, then compare tie duration.
