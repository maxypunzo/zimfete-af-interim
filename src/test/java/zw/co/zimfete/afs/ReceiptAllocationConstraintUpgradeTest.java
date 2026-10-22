package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import zw.co.zimfete.afs.config.ReceiptAllocationConstraintUpgrade;

class ReceiptAllocationConstraintUpgradeTest {
    private DriverManagerDataSource database(boolean headerUnique, boolean standalone) throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        try (var connection = source.getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE RECEIPT_PAYMENT (ID BIGINT PRIMARY KEY, BRANCH_ID BIGINT NOT NULL, NUMBER_KEY VARCHAR NOT NULL"
                    + (headerUnique ? ", CONSTRAINT PAYMENT_NUMBER UNIQUE(BRANCH_ID, NUMBER_KEY)" : "") + ")");
            sql.execute("CREATE TABLE RECEIPT (ID BIGINT PRIMARY KEY, BRANCH_ID BIGINT NOT NULL, RECEIPT_NO VARCHAR NOT NULL, PAYMENT_ID BIGINT REFERENCES RECEIPT_PAYMENT(ID), AMOUNT DECIMAL(14,2)"
                    + (standalone ? "" : ", CONSTRAINT UKCPKJI5GMMC3QH682J2AB7GIY0 UNIQUE(BRANCH_ID, RECEIPT_NO)") + ")");
            if (standalone) sql.execute("CREATE UNIQUE INDEX LEGACY_RECEIPT_NUMBER ON RECEIPT(BRANCH_ID, RECEIPT_NO)");
            sql.execute("INSERT INTO RECEIPT_PAYMENT VALUES (1,1,'4802')");
            sql.execute("INSERT INTO RECEIPT VALUES (4,1,'4802',1,30)");
        }
        return source;
    }
    @Test void replacesLegacyConstraintWithoutLosingRowsOrHeaderUniqueness() throws Exception {
        verifyUpgrade(false);
    }
    @Test void replacesStandaloneLegacyIndex() throws Exception { verifyUpgrade(true); }
    private void verifyUpgrade(boolean standalone) throws Exception {
        var source = database(true, standalone);
        try (var connection = source.getConnection(); var sql = connection.createStatement()) {
            assertThatThrownBy(() -> sql.execute("INSERT INTO RECEIPT VALUES (5,1,'4802',1,5)"))
                    .isInstanceOf(SQLException.class);
            ReceiptAllocationConstraintUpgrade.upgrade(source);
            ReceiptAllocationConstraintUpgrade.upgrade(source);
            sql.execute("INSERT INTO RECEIPT VALUES (5,1,'4802',1,5)");
            try (var rows = sql.executeQuery("SELECT COUNT(*), SUM(AMOUNT) FROM RECEIPT WHERE RECEIPT_NO='4802'")) {
                rows.next();
                assertThat(rows.getLong(1)).isEqualTo(2);
                assertThat(rows.getBigDecimal(2)).isEqualByComparingTo("35");
            }
            assertThatThrownBy(() -> sql.execute("INSERT INTO RECEIPT_PAYMENT VALUES (2,1,'4802')"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> sql.execute("INSERT INTO RECEIPT VALUES (6,1,'4803',999,5)"))
                    .isInstanceOf(SQLException.class);
        }
    }
    @Test void refusesToDropOldRuleWithoutReplacementHeaderUniqueness() throws Exception {
        var source = database(false, false);
        assertThatThrownBy(() -> ReceiptAllocationConstraintUpgrade.upgrade(source)).hasMessageContaining("header uniqueness is missing");
        try (var connection = source.getConnection(); var sql = connection.createStatement()) {
            assertThatThrownBy(() -> sql.execute("INSERT INTO RECEIPT VALUES (5,1,'4802',1,5)"))
                    .isInstanceOf(SQLException.class);
        }
    }
}
