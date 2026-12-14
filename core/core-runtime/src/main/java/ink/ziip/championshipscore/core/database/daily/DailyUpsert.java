package ink.ziip.championshipscore.core.database.daily;

import ink.ziip.championshipscore.core.database.SqlDialect;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** Settlement and historical-map merges must apply exactly the same aggregation rules. */
public enum DailyUpsert {
    TOTAL(
            "daily_player_stats",
            "uuid,game",
            "uuid,username,game,gamesPlayed,wins,lineCount,completedTasks,maxCompletedTasks,updatedAt"),
    MAP(
            "daily_map_player_stats",
            "uuid,game,map",
            "uuid,username,game,map,gamesPlayed,wins,maxTasks,maxLines,maxFirstTasks,maxDragonDamage,"
                + "firstLiberate,firstNextGen,firstGateway,maxStars,finishes,updatedAt,"
                + "laserGames,laserKills,laserEnemyHits,laserHeadHits,laserSniperLives,laserRifleLives,"
                + "laserSmgLives,laserMachineLives,laserShotgunLives"),
    PARKOUR(
            "daily_pkw_records",
            "uuid,map,recordType",
            "uuid,username,map,recordType,primaryValue,durationMs,matchId,achievedAt"),
    RECORD(
            "daily_player_records",
            "uuid,game,map,mapRevision,rulesHash,recordType,recordRank",
            "uuid,username,game,map,mapRevision,rulesHash,recordType,durationMs,matchId,achievedBy,achievedAt,recordRank");

    private final String table;
    private final List<String> keys;
    private final List<String> columns;

    DailyUpsert(String table, String keys, String columns) {
        this.table = table;
        this.keys = List.of(keys.split(","));
        this.columns = List.of(columns.split(","));
    }

    String insert(SqlDialect dialect) {
        return prefix(dialect)
                + " VALUES ("
                + String.join(",", Collections.nCopies(columns.size(), "?"))
                + ")"
                + conflict(dialect);
    }

    public String rename(SqlDialect dialect) {
        if (this == TOTAL) throw new IllegalStateException("Totals have no map key");
        String projected =
                columns.stream()
                        .map(name -> name.equals("map") ? "?" : "source." + dialect.quote(name))
                        .collect(Collectors.joining(","));
        return prefix(dialect)
                + " SELECT "
                + projected
                + " FROM "
                + dialect.quote(table)
                + " AS source WHERE "
                + (this == PARKOUR ? "" : "source.game=? AND ")
                + "source.map=?"
                + conflict(dialect);
    }

    private String prefix(SqlDialect dialect) {
        return "INSERT INTO "
                + dialect.quote(table)
                + " ("
                + columns.stream().map(dialect::quote).collect(Collectors.joining(","))
                + ")";
    }

    private String conflict(SqlDialect dialect) {
        String clause =
                dialect.isMySqlFamily()
                        ? " ON DUPLICATE KEY UPDATE "
                        : " ON CONFLICT (" + String.join(",", keys) + ") DO UPDATE SET ";
        var row = new Row(dialect, dialect.quote(table));
        return clause
                + switch (this) {
                    case TOTAL, MAP ->
                            columns.stream()
                                    .filter(name -> !keys.contains(name))
                                    .map(row::aggregate)
                                    .collect(Collectors.joining(","));
                    case RECORD ->
                            row.replaceIf(
                                    row.incoming("durationMs") + "<" + row.current("durationMs"),
                                    "username",
                                    "matchId",
                                    "achievedBy",
                                    "achievedAt",
                                    "durationMs");
                    case PARKOUR ->
                            row.replaceIf(
                                    row.incoming("primaryValue")
                                            + ">"
                                            + row.current("primaryValue")
                                            + " OR ("
                                            + row.incoming("primaryValue")
                                            + "="
                                            + row.current("primaryValue")
                                            + " AND "
                                            + row.incoming("durationMs")
                                            + "<"
                                            + row.current("durationMs")
                                            + ")",
                                    "username",
                                    "matchId",
                                    "achievedAt",
                                    "durationMs",
                                    "primaryValue");
                };
    }

    private record Row(SqlDialect dialect, String table) {
        String current(String name) {
            return table + "." + dialect.quote(name);
        }

        String incoming(String name) {
            String column = dialect.quote(name);
            return dialect.isMySqlFamily() ? "VALUES(" + column + ")" : "EXCLUDED." + column;
        }

        String aggregate(String name) {
            return switch (name) {
                case "username", "updatedAt" ->
                        replaceIf(incoming("updatedAt") + ">=" + current("updatedAt"), name);
                case "maxCompletedTasks",
                        "maxTasks",
                        "maxLines",
                        "maxFirstTasks",
                        "maxDragonDamage",
                        "maxStars" ->
                        replaceIf(incoming(name) + ">" + current(name), name);
                default -> dialect.quote(name) + "=" + current(name) + "+" + incoming(name);
            };
        }

        // MySQL evaluates assignments left to right. Update the comparison fields last.
        String replaceIf(String condition, String... names) {
            return Arrays.stream(names)
                    .map(
                            name ->
                                    dialect.quote(name)
                                            + "=CASE WHEN "
                                            + condition
                                            + " THEN "
                                            + incoming(name)
                                            + " ELSE "
                                            + current(name)
                                            + " END")
                    .collect(Collectors.joining(","));
        }
    }
}
