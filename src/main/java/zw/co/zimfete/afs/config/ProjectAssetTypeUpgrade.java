package zw.co.zimfete.afs.config;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import zw.co.zimfete.afs.domain.AssetType;

/** Hibernate update does not extend an existing H2 native ENUM when Java gains a project type. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class ProjectAssetTypeUpgrade implements ApplicationRunner {
    private final DataSource dataSource;
    public ProjectAssetTypeUpgrade(DataSource dataSource) { this.dataSource = dataSource; }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (var connection = dataSource.getConnection()) {
            if (!"H2".equals(connection.getMetaData().getDatabaseProductName())) return;
            var allowed = new LinkedHashSet<String>();
            try (var query = connection.prepareStatement("""
                    select e.VALUE_NAME from INFORMATION_SCHEMA.ENUM_VALUES e
                    join INFORMATION_SCHEMA.COLUMNS c
                      on c.TABLE_SCHEMA = e.OBJECT_SCHEMA and c.TABLE_NAME = e.OBJECT_NAME
                     and c.DTD_IDENTIFIER = e.ENUM_IDENTIFIER
                    where c.TABLE_SCHEMA = ? and c.TABLE_NAME = 'PROJECT' and c.COLUMN_NAME = 'ASSET_TYPE'
                    order by e.VALUE_ORDINAL
                    """)) {
                query.setString(1, connection.getSchema());
                try (var rows = query.executeQuery()) { while (rows.next()) allowed.add(rows.getString(1)); }
            }
            // No native enum, or no project table: there is nothing for this narrow upgrade to change.
            if (allowed.isEmpty()) return;
            boolean changed = allowed.addAll(Arrays.stream(AssetType.values()).map(Enum::name).toList());
            if (!changed) return;
            // Keep every existing enum value; only extend the allowed set, without dropping rows or columns.
            String values = allowed.stream().map(v -> "'" + v.replace("'", "''") + "'").collect(Collectors.joining(","));
            try (var statement = connection.createStatement()) {
                statement.execute("ALTER TABLE PROJECT ALTER COLUMN ASSET_TYPE ENUM(" + values + ")");
            }
        }
    }
}
