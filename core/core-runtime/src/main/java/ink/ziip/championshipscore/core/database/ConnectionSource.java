package ink.ziip.championshipscore.core.database;

import java.sql.Connection;
import java.sql.SQLException;

/** Opens a connection in the owning database. Callers close it after each unit of work. */
@FunctionalInterface
public interface ConnectionSource {
    Connection open() throws SQLException;
}
