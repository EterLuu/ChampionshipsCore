package ink.ziip.championshipscore.core.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

public enum SqlDialect {
    MYSQL,
    MARIADB,
    POSTGRESQL,
    SQLITE;

    public static SqlDialect configured(String name) {
        String type = name.strip().toUpperCase(Locale.ROOT);
        return type.equals("POSTGRES") ? POSTGRESQL : valueOf(type);
    }

    public static SqlDialect detect(Connection connection) throws SQLException {
        try {
            var metadata = connection.getMetaData();
            String name = metadata == null ? null : metadata.getDatabaseProductName();
            if (name != null) {
                String product = name.toLowerCase(Locale.ROOT);
                if (product.contains("postgres")) return POSTGRESQL;
                if (product.contains("sqlite")) return SQLITE;
                if (product.contains("mariadb")) return MARIADB;
            }
        } catch (java.sql.SQLFeatureNotSupportedException
                | UnsupportedOperationException unsupported) {
            // Legacy ConnectionSource adapters may only implement the statement API.
        }
        return MYSQL;
    }

    public boolean isMySqlFamily() {
        return this == MYSQL || this == MARIADB;
    }

    public String forUpdate() {
        return this == SQLITE ? "" : " FOR UPDATE";
    }

    public String quote(String identifier) {
        if (!identifier.matches("[A-Za-z_][A-Za-z0-9_]*"))
            throw new IllegalArgumentException("Invalid SQL identifier");
        if (isMySqlFamily()) return "`" + identifier + "`";
        return identifier.equalsIgnoreCase("order") ? "\"order\"" : identifier;
    }

    /** Static legacy SQL templates only. Bare names must fold just like the baseline DDL. */
    public String identifiers(String template) {
        return isMySqlFamily()
                ? template
                : template.replace("`order`", "\"order\"").replace("`", "");
    }

    public PreparedStatement prepareInsertReturningId(Connection connection, String sql)
            throws SQLException {
        return this == POSTGRESQL
                ? connection.prepareStatement(sql, new String[] {"id"})
                : connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
    }

    public String binaryEquals(String column) {
        return column + (isMySqlFamily() ? "=CAST(? AS BINARY)" : "=?");
    }

    public String binaryNotEquals(String column) {
        return isMySqlFamily() ? "BINARY " + column + "<>BINARY ?" : column + "<>?";
    }

    public boolean isUniqueViolation(SQLException failure) {
        int code = failure.getErrorCode();
        return switch (this) {
            case MYSQL, MARIADB ->
                    code == 1062 || code == 0 && "23000".equals(failure.getSQLState());
            case POSTGRESQL -> "23505".equals(failure.getSQLState());
            case SQLITE ->
                    code == 19
                            || code == 1555
                            || code == 2067
                            || failure.getMessage() != null
                                    && failure.getMessage().contains("UNIQUE constraint failed");
        };
    }

    public boolean isRetryableConflict(SQLException failure) {
        return switch (this) {
            case MYSQL, MARIADB -> failure.getErrorCode() == 1213;
            case POSTGRESQL ->
                    "40P01".equals(failure.getSQLState()) || "40001".equals(failure.getSQLState());
            case SQLITE ->
                    (failure.getErrorCode() & 255) == 5 || (failure.getErrorCode() & 255) == 6;
        };
    }
}
