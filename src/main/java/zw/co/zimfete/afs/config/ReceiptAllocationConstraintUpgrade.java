package zw.co.zimfete.afs.config;

import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** H2 DDL commits implicitly: run only after the transactional header backfill has committed. */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "afs.legacy-upgrade.enabled", havingValue = "true")
@Order(-95)
public class ReceiptAllocationConstraintUpgrade implements ApplicationRunner {
    private final DataSource source;
    public ReceiptAllocationConstraintUpgrade(DataSource source) { this.source = source; }
    @Override public void run(ApplicationArguments args) { upgrade(source); }

    public static void upgrade(DataSource source) {
        try (Connection connection = source.getConnection()) {
            if (!"H2".equals(connection.getMetaData().getDatabaseProductName())) return;
            if (!connection.getAutoCommit()) throw new IllegalStateException("Receipt constraint upgrade must run outside a transaction.");
            Set<String> headerKey = Set.of("BRANCH_ID", "NUMBER_KEY");
            if (uniqueConstraints(connection, "RECEIPT_PAYMENT", headerKey).isEmpty())
                throw new IllegalStateException("Receipt header uniqueness is missing; legacy receipt uniqueness was retained.");
            try (Statement sql = connection.createStatement(); ResultSet rows = sql.executeQuery("""
                    SELECT COUNT(*) FROM RECEIPT r LEFT JOIN RECEIPT_PAYMENT p ON p.ID=r.PAYMENT_ID
                    WHERE p.ID IS NULL OR p.BRANCH_ID<>r.BRANCH_ID
                       OR p.NUMBER_KEY<>UPPER(TRIM(r.RECEIPT_NO))
                    """)) {
                rows.next();
                if (rows.getLong(1) != 0)
                    throw new IllegalStateException("Receipt headers are incomplete or inconsistent; legacy receipt uniqueness was retained.");
            }
            Set<String> allocationKey = Set.of("BRANCH_ID", "RECEIPT_NO");
            for (String constraint : uniqueConstraints(connection, "RECEIPT", allocationKey)) {
                try (Statement sql = connection.createStatement()) {
                    sql.execute("ALTER TABLE PUBLIC.RECEIPT DROP CONSTRAINT " + identifier(constraint));
                }
            }
            // Also handle installations where the same obsolete rule was created as a standalone index.
            Map<String, Set<String>> indexes = new LinkedHashMap<>();
            try (ResultSet rows = connection.getMetaData().getIndexInfo(null, "PUBLIC", "RECEIPT", true, false)) {
                while (rows.next()) {
                    String name = rows.getString("INDEX_NAME");
                    String column = rows.getString("COLUMN_NAME");
                    if (name != null && column != null) indexes.computeIfAbsent(name, k -> new HashSet<>()).add(column);
                }
            }
            for (var index : indexes.entrySet()) {
                if (!allocationKey.equals(index.getValue())) continue;
                try (Statement sql = connection.createStatement()) {
                    sql.execute("DROP INDEX PUBLIC." + identifier(index.getKey()));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not replace legacy receipt-row uniqueness with physical-payment uniqueness.", e);
        }
    }

    private static List<String> uniqueConstraints(Connection connection, String table, Set<String> key) throws SQLException {
        Map<String, Set<String>> constraints = new LinkedHashMap<>();
        try (PreparedStatement sql = connection.prepareStatement("""
                SELECT tc.CONSTRAINT_NAME, kc.COLUMN_NAME
                FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
                JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kc
                  ON tc.CONSTRAINT_CATALOG=kc.CONSTRAINT_CATALOG
                 AND tc.CONSTRAINT_SCHEMA=kc.CONSTRAINT_SCHEMA AND tc.CONSTRAINT_NAME=kc.CONSTRAINT_NAME
                WHERE tc.TABLE_SCHEMA='PUBLIC' AND tc.TABLE_NAME=? AND tc.CONSTRAINT_TYPE='UNIQUE'
                """)) {
            sql.setString(1, table);
            try (ResultSet rows = sql.executeQuery()) {
                while (rows.next()) constraints.computeIfAbsent(rows.getString(1), k -> new HashSet<>()).add(rows.getString(2));
            }
        }
        return constraints.entrySet().stream().filter(e -> key.equals(e.getValue())).map(Map.Entry::getKey).toList();
    }
    private static String identifier(String value) { return "\"" + value.replace("\"", "\"\"") + "\""; }
}
