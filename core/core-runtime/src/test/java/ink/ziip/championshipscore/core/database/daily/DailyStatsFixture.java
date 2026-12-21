package ink.ziip.championshipscore.core.database.daily;

import ink.ziip.championshipscore.core.database.ConnectionSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.logging.Logger;

/** Local DAILY database for end-to-end game settlement tests. */
public final class DailyStatsFixture {
    private DailyStatsFixture() {}

    public static DailyStatsDao sqlite(Path database) throws Exception {
        ConnectionSource source = () -> DriverManager.getConnection("jdbc:sqlite:" + database);
        try (var connection = source.open();
                var sql = connection.createStatement();
                var schema =
                        Objects.requireNonNull(
                                DailyStatsFixture.class.getResourceAsStream(
                                        "/database/schema-sqlite.sql"))) {
            for (String statement :
                    new String(schema.readAllBytes(), StandardCharsets.UTF_8).split(";"))
                if (!statement.isBlank()) sql.execute(statement);
        }
        return new DailyStatsDaoImpl(source, Logger.getAnonymousLogger());
    }
}
