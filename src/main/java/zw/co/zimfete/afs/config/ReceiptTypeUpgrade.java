package zw.co.zimfete.afs.config;
import java.util.*;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.boot.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import zw.co.zimfete.afs.domain.ReceiptType;
/** Extend H2 native receipt enums without discarding historical values or receipts. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 21)
public class ReceiptTypeUpgrade implements ApplicationRunner {
    private final DataSource source;
    public ReceiptTypeUpgrade(DataSource source) { this.source=source; }
    @Override public void run(ApplicationArguments args) throws Exception {
        try (var c=source.getConnection()) {
            if (!"H2".equals(c.getMetaData().getDatabaseProductName())) return;
            Set<String> values=new LinkedHashSet<>();
            try (var q=c.prepareStatement("""
                    select e.VALUE_NAME from INFORMATION_SCHEMA.ENUM_VALUES e
                    join INFORMATION_SCHEMA.COLUMNS c on c.TABLE_SCHEMA=e.OBJECT_SCHEMA
                    and c.TABLE_NAME=e.OBJECT_NAME and c.DTD_IDENTIFIER=e.ENUM_IDENTIFIER
                    where c.TABLE_SCHEMA=? and c.TABLE_NAME='RECEIPT' and c.COLUMN_NAME='TYPE'
                    order by e.VALUE_ORDINAL
                    """)) {
                q.setString(1,c.getSchema());
                try (var rows=q.executeQuery()) { while(rows.next()) values.add(rows.getString(1)); }
            }
            if (values.isEmpty() || !values.addAll(Arrays.stream(ReceiptType.values()).map(Enum::name).toList())) return;
            String allowed=values.stream().map(v -> "'"+v.replace("'","''")+"'").collect(Collectors.joining(","));
            try (var sql=c.createStatement()) { sql.execute("ALTER TABLE RECEIPT ALTER COLUMN TYPE ENUM("+allowed+")"); }
        }
    }
}
