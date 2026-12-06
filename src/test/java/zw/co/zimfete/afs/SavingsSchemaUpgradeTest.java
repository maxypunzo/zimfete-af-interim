package zw.co.zimfete.afs;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.boot.DefaultApplicationArguments;
import zw.co.zimfete.afs.config.ReceiptTypeUpgrade;
class SavingsSchemaUpgradeTest {
    @Test void extendsNativeReceiptEnumAndRetainsExistingRowsIdempotently() throws Exception {
        var source=new DriverManagerDataSource("jdbc:h2:mem:savings-upgrade;DB_CLOSE_DELAY=-1","sa","");
        try(var c=source.getConnection();var s=c.createStatement()) {
            s.execute("create table receipt(id bigint primary key, type enum('ASSET_DEPOSIT','OTHER_INCOME'))");
            s.execute("insert into receipt values(1,'ASSET_DEPOSIT')");
        }
        var upgrade=new ReceiptTypeUpgrade(source);
        upgrade.run(new DefaultApplicationArguments()); upgrade.run(new DefaultApplicationArguments());
        try(var c=source.getConnection();var s=c.createStatement()) {
            s.execute("insert into receipt values(2,'SAVINGS_DEPOSIT')");
            try(var rows=s.executeQuery("select count(*) from receipt")) { rows.next(); assertThat(rows.getLong(1)).isEqualTo(2); }
        }
    }
}
