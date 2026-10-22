package zw.co.zimfete.afs;
import static org.assertj.core.api.Assertions.*;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.hibernate.cfg.Configuration;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import zw.co.zimfete.afs.domain.*;
class WaterSurveySchemaTest {
 private static final String URL="jdbc:h2:mem:survey-schema-upgrade;DB_CLOSE_DELAY=-1";
 private SessionFactory factory(String action) {
  return new Configuration().setPhysicalNamingStrategy(new org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy())
   .addAnnotatedClass(Branch.class).addAnnotatedClass(Client.class)
   .addAnnotatedClass(AssetAccount.class).addAnnotatedClass(Project.class)
   .setProperty("hibernate.connection.url",URL).setProperty("hibernate.connection.username","sa")
   .setProperty("hibernate.connection.password","").setProperty("hibernate.hbm2ddl.auto",action).buildSessionFactory();
 }
 @Test void schemaUpdateAllowsWaterSurveyAndPreservesAnExistingBorehole() throws Exception {
  long oldId;
  try(var sf=factory("create");var s=sf.openSession()){
   var tx=s.beginTransaction();var b=new Branch("TST","Test","Test",false);s.persist(b);
   var c=new Client();c.setClientNo("TEST-C1");c.setFirstName("Schema test");c.setBranch(b);s.persist(c);
   var a=new AssetAccount();a.setClient(c);a.setBranch(b);s.persist(a);
   var p=new Project();p.setAccount(a);p.setAssetType(AssetType.BOREHOLE);s.persist(p);tx.commit();oldId=p.getId();
  }
  String oldValues=Arrays.stream(AssetType.values()).filter(a->a!=AssetType.WATER_SURVEY).map(a->"'"+a.name()+"'").collect(Collectors.joining(","));
  try(var c=DriverManager.getConnection(URL,"sa","");var st=c.createStatement()){st.execute("ALTER TABLE PROJECT ALTER COLUMN ASSET_TYPE ENUM("+oldValues+")");}
  try(var sf=factory("update");var s=sf.openSession()){
   var ds=new org.h2.jdbcx.JdbcDataSource();ds.setURL(URL);ds.setUser("sa");
   var upgrade=new zw.co.zimfete.afs.config.ProjectAssetTypeUpgrade(ds);
   upgrade.run(null);upgrade.run(null); // Ordinary startup and repeat startup must both be safe.
   var tx=s.beginTransaction();Project old=s.find(Project.class,oldId);assertThat(old.getAssetType()).isEqualTo(AssetType.BOREHOLE);
   var survey=new Project();survey.setAccount(old.getAccount());survey.setAssetType(AssetType.WATER_SURVEY);s.persist(survey);tx.commit();
   s.clear();assertThat(s.find(Project.class,survey.getId()).getAssetType()).isEqualTo(AssetType.WATER_SURVEY);
  }
  try(var c=DriverManager.getConnection(URL,"sa","");var st=c.createStatement();var rows=st.executeQuery("SELECT COUNT(*) FROM PROJECT")) {
   rows.next();assertThat(rows.getInt(1)).isEqualTo(2);
  }
  assertThat(AssetType.parse("Borehole water survey")).isEqualTo(AssetType.WATER_SURVEY);
 }
}
