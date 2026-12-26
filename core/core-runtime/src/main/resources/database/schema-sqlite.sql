-- Current baseline. Append each upgrade to DatabaseMigrationController as well.

CREATE TABLE IF NOT EXISTS teams
(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    colorName TEXT NOT NULL,
    colorCode TEXT NOT NULL,
    entrantKind TEXT NOT NULL DEFAULT 'HUMAN'
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_teams_name ON teams (LOWER(name));
CREATE UNIQUE INDEX IF NOT EXISTS uq_teams_color_name ON teams (LOWER(colorName));

CREATE TABLE IF NOT EXISTS team_members
(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    teamId INTEGER NOT NULL,
    isSubstitute INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_team_members_team_id ON team_members (teamId);
CREATE UNIQUE INDEX IF NOT EXISTS uq_team_members_uuid ON team_members (uuid);
CREATE UNIQUE INDEX IF NOT EXISTS uq_team_members_username ON team_members (LOWER(username));

CREATE TABLE IF NOT EXISTS player_points
(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    transactionId TEXT NULL,
    runId TEXT NULL,
    testRun INTEGER NOT NULL DEFAULT 0,
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    teamId INTEGER NOT NULL,
    team TEXT NOT NULL,
    rivalId INTEGER NOT NULL,
    rival TEXT NOT NULL,
    game TEXT NOT NULL,
    area TEXT NOT NULL,
    round TEXT NOT NULL,
    points REAL NOT NULL,
    time TEXT NOT NULL,
    valid INTEGER NOT NULL DEFAULT 1
);
CREATE INDEX IF NOT EXISTS idx_player_points_run ON player_points (runId);
CREATE UNIQUE INDEX IF NOT EXISTS uq_player_points_transaction_id ON player_points (transactionId);

CREATE TABLE IF NOT EXISTS game_status
(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    time TEXT NOT NULL,
    game TEXT NOT NULL,
    "order" INTEGER NOT NULL,
    runId TEXT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_game_status_run ON game_status (runId);
CREATE UNIQUE INDEX IF NOT EXISTS uq_game_status_game ON game_status (game);

CREATE TABLE IF NOT EXISTS players
(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    uuid TEXT NOT NULL,
    username TEXT NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_players_uuid ON players (uuid);
CREATE UNIQUE INDEX IF NOT EXISTS uq_players_username ON players (LOWER(username));

CREATE TABLE IF NOT EXISTS remote_bingo_matches
(
    matchId TEXT NOT NULL,
    epoch INTEGER NOT NULL,
    workerId TEXT NOT NULL,
    ownerInstance TEXT NOT NULL,
    state TEXT NOT NULL,
    manifest BLOB NOT NULL,
    updatedAt INTEGER NOT NULL,
    lastEventSeq INTEGER NOT NULL DEFAULT 0,
    workerReleased INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (matchId, epoch)
);
CREATE INDEX IF NOT EXISTS idx_remote_bingo_outstanding ON remote_bingo_matches (ownerInstance, workerReleased);

CREATE TABLE IF NOT EXISTS remote_bingo_inbox
(
    messageId TEXT NOT NULL,
    matchId TEXT NOT NULL,
    epoch INTEGER NOT NULL,
    eventSeq INTEGER NOT NULL,
    eventType TEXT NOT NULL,
    processedAt INTEGER NOT NULL,
    PRIMARY KEY (messageId)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_remote_bingo_match_event ON remote_bingo_inbox (matchId, epoch, eventSeq);

CREATE TABLE IF NOT EXISTS daily_player_stats
(
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    game TEXT NOT NULL,
    gamesPlayed INTEGER NOT NULL DEFAULT 0,
    wins INTEGER NOT NULL DEFAULT 0,
    lineCount INTEGER NOT NULL DEFAULT 0,
    completedTasks INTEGER NOT NULL DEFAULT 0,
    maxCompletedTasks INTEGER NOT NULL DEFAULT 0,
    updatedAt INTEGER NOT NULL,
    PRIMARY KEY (uuid, game)
);

CREATE TABLE IF NOT EXISTS daily_match_results
(
    matchId TEXT NOT NULL,
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    game TEXT NOT NULL,
    map TEXT NOT NULL,
    teamKey TEXT NOT NULL,
    points REAL NOT NULL,
    won INTEGER NOT NULL,
    lineCount INTEGER NOT NULL DEFAULT 0,
    completedTasks INTEGER NOT NULL DEFAULT 0,
    finishedAt INTEGER NOT NULL,
    PRIMARY KEY (matchId, uuid)
);
CREATE INDEX IF NOT EXISTS idx_daily_results_player ON daily_match_results (uuid, game, finishedAt);

CREATE TABLE IF NOT EXISTS daily_player_records
(
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    game TEXT NOT NULL,
    map TEXT NOT NULL,
    mapRevision TEXT NOT NULL,
    rulesHash TEXT NOT NULL,
    recordType TEXT NOT NULL,
    durationMs INTEGER NOT NULL,
    matchId TEXT NOT NULL,
    achievedBy TEXT NULL,
    achievedAt INTEGER NOT NULL,
    recordRank INTEGER NOT NULL DEFAULT 1,
    PRIMARY KEY (uuid, game, map, mapRevision, rulesHash, recordType, recordRank)
);
CREATE INDEX IF NOT EXISTS idx_daily_records_board ON daily_player_records (game, map, recordType, durationMs, recordRank);

CREATE TABLE IF NOT EXISTS daily_map_player_stats
(
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    game TEXT NOT NULL,
    map TEXT NOT NULL,
    gamesPlayed INTEGER NOT NULL DEFAULT 0,
    wins INTEGER NOT NULL DEFAULT 0,
    maxTasks INTEGER NOT NULL DEFAULT 0,
    maxLines INTEGER NOT NULL DEFAULT 0,
    maxFirstTasks INTEGER NOT NULL DEFAULT 0,
    maxDragonDamage REAL NOT NULL DEFAULT 0,
    firstLiberate INTEGER NOT NULL DEFAULT 0,
    firstNextGen INTEGER NOT NULL DEFAULT 0,
    firstGateway INTEGER NOT NULL DEFAULT 0,
    maxStars INTEGER NOT NULL DEFAULT 0,
    finishes INTEGER NOT NULL DEFAULT 0,
    metricsJson TEXT NOT NULL DEFAULT '{}',
    laserGames INTEGER NOT NULL DEFAULT 0,
    laserKills INTEGER NOT NULL DEFAULT 0,
    laserEnemyHits INTEGER NOT NULL DEFAULT 0,
    laserHeadHits INTEGER NOT NULL DEFAULT 0,
    laserSniperLives INTEGER NOT NULL DEFAULT 0,
    laserRifleLives INTEGER NOT NULL DEFAULT 0,
    laserSmgLives INTEGER NOT NULL DEFAULT 0,
    laserMachineLives INTEGER NOT NULL DEFAULT 0,
    laserShotgunLives INTEGER NOT NULL DEFAULT 0,
    updatedAt INTEGER NOT NULL,
    PRIMARY KEY (uuid, game, map)
);
CREATE INDEX IF NOT EXISTS idx_daily_map_stats_board ON daily_map_player_stats (game, map);

CREATE TABLE IF NOT EXISTS daily_pkw_records
(
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    map TEXT NOT NULL,
    recordType TEXT NOT NULL,
    primaryValue REAL NOT NULL,
    durationMs INTEGER NOT NULL,
    matchId TEXT NOT NULL,
    achievedAt INTEGER NOT NULL,
    PRIMARY KEY (uuid, map, recordType)
);
CREATE INDEX IF NOT EXISTS idx_daily_pkw_records_board ON daily_pkw_records (map, recordType, primaryValue, durationMs);

CREATE TABLE IF NOT EXISTS cc_maps
(
    mapId INTEGER PRIMARY KEY AUTOINCREMENT,
    game TEXT NOT NULL,
    mapKey TEXT NOT NULL,
    displayName TEXT NOT NULL,
    updatedAt INTEGER NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_cc_maps_game_key ON cc_maps (game, mapKey);

CREATE TABLE IF NOT EXISTS cc_active_event
(
    id INTEGER NOT NULL CHECK (id = 1),
    eventId TEXT NOT NULL,
    slug TEXT NOT NULL,
    title TEXT NOT NULL,
    archived INTEGER NOT NULL DEFAULT 0,
    gamesJson TEXT NOT NULL,
    roundMultipliersJson TEXT NOT NULL,
    finaleJson TEXT NULL,
    updatedAt INTEGER NOT NULL,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS cc_vote_pool
(
    id INT NOT NULL PRIMARY KEY,
    restricted BOOLEAN NOT NULL,
    gamesJson TEXT NOT NULL,
    updatedAt BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS cc_public_chat_mutes
(
    uuid TEXT NOT NULL,
    username TEXT NOT NULL,
    reason TEXT NOT NULL,
    actor TEXT NOT NULL,
    createdAt INTEGER NOT NULL,
    expiresAt INTEGER NOT NULL,
    PRIMARY KEY (uuid)
);
