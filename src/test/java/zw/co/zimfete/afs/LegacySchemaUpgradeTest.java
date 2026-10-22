package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import zw.co.zimfete.afs.config.LegacySchemaUpgrade;

class LegacySchemaUpgradeTest {
    @Test void legacyColumnsStopBlockingNewAccountsWithoutLosingHistoricalValues() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:legacy-upgrade;DB_CLOSE_DELAY=-1", "sa", "");
        try (var connection = source.getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE ASSET_ACCOUNT (ID BIGINT PRIMARY KEY, STATUS VARCHAR NOT NULL, MEMBER_ID BIGINT NOT NULL, ACCOUNT_NO VARCHAR NOT NULL, OPENED_DATE DATE NOT NULL, TOTAL_DEPOSITED DECIMAL NOT NULL, TOTAL_REPAID DECIMAL NOT NULL)");
            sql.execute("INSERT INTO ASSET_ACCOUNT VALUES (1, 'ACTIVE', 7, '00001', DATE '2026-01-02', 200, 30)");
            LegacySchemaUpgrade.upgrade(source);
            LegacySchemaUpgrade.upgrade(source);
            sql.execute("INSERT INTO ASSET_ACCOUNT (ID) VALUES (2)");
            try (var row = sql.executeQuery("SELECT * FROM ASSET_ACCOUNT WHERE ID=1")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString("ACCOUNT_NO")).isEqualTo("00001");
                assertThat(row.getLong("MEMBER_ID")).isEqualTo(7);
                assertThat(row.getBigDecimal("TOTAL_DEPOSITED")).isEqualByComparingTo("200");
                assertThat(row.getBigDecimal("TOTAL_REPAID")).isEqualByComparingTo("30");
            }
            try (var row = sql.executeQuery("SELECT * FROM ASSET_ACCOUNT WHERE ID=2")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getBigDecimal("TOTAL_REPAID")).isEqualByComparingTo("0");
                assertThat(row.getObject("MEMBER_ID")).isNull();
            }
        }
    }
}
