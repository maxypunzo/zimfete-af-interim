package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import zw.co.zimfete.afs.config.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:clean-schema;DB_CLOSE_DELAY=-1",
        "afs.legacy-upgrade.enabled=false", "afs.correct-kuodza-receipt-4802=true"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CleanSchemaTest {
    @Autowired JdbcTemplate sql;
    @Autowired ApplicationContext context;
    @Autowired zw.co.zimfete.afs.repo.BranchRepository branches;
    @Autowired DataSeeder seeder;
    @Test
    @org.springframework.transaction.annotation.Transactional
    void customizedBranchCodesDoNotCreateDuplicateDistrictsOnRestart() {
        long before=branches.count();
        for (String[] codes : new String[][]{{"MRE", "MRW"}, {"MDA", "MRD"}, {"WED", "HWZ"}}) {
            sql.update("UPDATE BRANCH SET CODE=? WHERE CODE=?", codes[1], codes[0]);
        }
        seeder.run(null);
        assertThat(branches.count()).isEqualTo(before);
        assertThat(branches.findByCode("MRE")).isEmpty();
        assertThat(branches.findByCode("MDA")).isEmpty();
        assertThat(branches.findByCode("WED")).isEmpty();
    }
    @Test void currentSchemaStartsEmptyWithoutLegacyColumnsOrCustomerCorrection() {
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM BRANCH", Long.class)).isGreaterThanOrEqualTo(8);
        for (String table : new String[]{"CLIENT", "ASSET_ACCOUNT", "PROJECT", "RECEIPT", "RECEIPT_PAYMENT", "EXPENSE", "SAVINGS_ACCOUNT", "SAVINGS_ENTRY", "SAVINGS_NOTICE"})
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).isZero();
        assertThat(sql.queryForList("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME='ASSET_ACCOUNT'", String.class))
                .doesNotContain("STATUS", "TOTAL_DEPOSITED", "TOTAL_REPAID", "MEMBER_ID");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME='MEMBER'", Long.class)).isZero();
        assertThat(context.getBeansOfType(LegacySchemaUpgrade.class)).isEmpty();
        assertThat(context.getBeansOfType(ReceiptPaymentUpgrade.class)).isEmpty();
        assertThat(context.getBeansOfType(ReceiptAllocationConstraintUpgrade.class)).isEmpty();
        assertThat(context.getBeansOfType(KuodzaReceiptCorrection.class)).isEmpty();
    }
}
