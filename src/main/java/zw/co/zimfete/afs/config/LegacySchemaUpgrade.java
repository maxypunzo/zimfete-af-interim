package zw.co.zimfete.afs.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Repairs obsolete required columns before Hibernate starts, without removing historical data. */
@Configuration
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "afs.legacy-upgrade.enabled", havingValue = "true")
public class LegacySchemaUpgrade {
    @Bean
    static BeanPostProcessor legacyAccountSchemaUpgrade() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (bean instanceof DataSource source) upgrade(source);
                return bean;
            }
        };
    }

    public static void upgrade(DataSource source) {
        try (Connection connection = source.getConnection()) {
            if (!"H2".equals(connection.getMetaData().getDatabaseProductName())) return;
            for (String column : new String[]{"STATUS", "MEMBER_ID", "ACCOUNT_NO", "OPENED_DATE", "TOTAL_DEPOSITED", "TOTAL_REPAID"}) {
                try (ResultSet columns = connection.getMetaData().getColumns(null, "PUBLIC", "ASSET_ACCOUNT", column)) {
                    if (!columns.next()) continue;
                    String action = column.startsWith("TOTAL_") ? " SET DEFAULT 0" : " DROP NOT NULL";
                    try (var statement = connection.createStatement()) {
                        statement.execute("ALTER TABLE PUBLIC.ASSET_ACCOUNT ALTER COLUMN " + column + action);
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not apply the data-preserving legacy account schema upgrade.", e);
        }
    }
}
