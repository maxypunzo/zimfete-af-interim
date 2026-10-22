import java.nio.file.*;
import java.sql.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.boot.SpringApplication;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import zw.co.zimfete.afs.AssetFinanceApplication;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;

/** Offline reconstruction from an evidence-reviewed manifest. Never clears the active database. */
public class RebuildMatchedDatabase {
 static ObjectMapper json=new ObjectMapper();
 static String val(JsonNode n,String key){return n.path(key).asText("");}
 static BigDecimal amount(JsonNode n){return new BigDecimal(val(n,"amount"));}
 public static void main(String[] args)throws Exception {
  boolean verify=args[0].equals("verify");
  Path root=Path.of("").toAbsolutePath().normalize();
  Path folder=root.resolve(args[1]).normalize();
  if(!(folder.startsWith(root.resolve("target")) || verify && folder.equals(root.resolve("data"))) || folder.equals(root))throw new IllegalArgumentException("Unsafe database path");
  Path manifestPath=root.resolve(args[2]).normalize();
  if(!manifestPath.startsWith(root))throw new IllegalArgumentException("Manifest must be local to repository");
  JsonNode manifest=json.readTree(manifestPath.toFile());
  Path file=folder.resolve("afs.mv.db");
  if(!verify && Files.exists(file))throw new IllegalStateException("Staged database exists; refusing overwrite");
  if(verify && !Files.exists(file))throw new IllegalStateException("Active database missing");
  Files.createDirectories(folder);
  String url="jdbc:h2:file:"+folder.resolve("afs").toString().replace('\\','/')+(verify?";IFEXISTS=TRUE":"");
  ObjectNode ids=json.createObjectNode();
  var app=new SpringApplication(AssetFinanceApplication.class);
  try(var ctx=app.run("--spring.config.location=file:./src/main/resources/application.properties","--spring.jpa.hibernate.ddl-auto=update","--spring.datasource.url="+url,"--server.port=0","--afs.legacy-upgrade.enabled=false","--afs.correct-kuodza-receipt-4802=false")) {
   var ds=ctx.getBean(javax.sql.DataSource.class);
   if(!verify){
    // Copy branch configuration alone. Existing customer and financial data are excluded.
    Properties props=new Properties();try(var in=Files.newInputStream(root.resolve("src/main/resources/application.properties"))){props.load(in);}
    try(var old=DriverManager.getConnection(props.getProperty("spring.datasource.url")+";IFEXISTS=TRUE",props.getProperty("spring.datasource.username","sa"),props.getProperty("spring.datasource.password",""));var fresh=ds.getConnection()) {
     old.setReadOnly(true);fresh.setAutoCommit(false);
     try(var s=fresh.createStatement()){s.executeUpdate("DELETE FROM BRANCH");}
     try(var st=old.createStatement();var rs=st.executeQuery("SELECT * FROM BRANCH ORDER BY ID")) {
      var md=rs.getMetaData();List<String> cols=new ArrayList<>();for(int i=1;i<=md.getColumnCount();i++)cols.add(md.getColumnLabel(i));
      try(var ins=fresh.prepareStatement("INSERT INTO BRANCH ("+String.join(",",cols)+") VALUES ("+String.join(",",Collections.nCopies(cols.size(),"?"))+")")) {
       while(rs.next()){for(int i=1;i<=cols.size();i++)ins.setObject(i,rs.getObject(i));ins.executeUpdate();}
      }
     }
     fresh.commit();
     try(var s=fresh.createStatement();var r=s.executeQuery("SELECT MAX(ID)+1 FROM BRANCH")){r.next();long next=r.getLong(1);try(var a=fresh.createStatement()){a.execute("ALTER TABLE BRANCH ALTER COLUMN ID RESTART WITH "+next);}}
    }
    var tx=new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    tx.executeWithoutResult(t->{
     var branches=ctx.getBean(BranchRepository.class);var cr=ctx.getBean(ClientRepository.class);var ar=ctx.getBean(AssetAccountRepository.class);var pr=ctx.getBean(ProjectRepository.class);var rr=ctx.getBean(ReceiptRepository.class);var payr=ctx.getBean(ReceiptPaymentRepository.class);
     Map<String,Client> clients=new LinkedHashMap<>();Map<String,AssetAccount> accounts=new HashMap<>();Map<String,Project> projects=new HashMap<>();
     int index=1;
     for(JsonNode n:manifest.path("clients")){
      var c=new Client();String name=val(n,"name");int space=name.lastIndexOf(' ');
      c.setFirstName(space<0?name:name.substring(0,space));c.setSurname(space<0?null:name.substring(space+1));
      c.setClientNo(String.format("REC-C%05d",index++));c.setBranch(branches.findByCode(val(n,"branch")).orElseThrow());
      c.setCategory(MemberCategory.valueOf(val(n,"category")));c.setSaccoMember(n.path("sacco_member").asBoolean());
      if(!val(n,"national_id").isBlank())c.setNationalId(val(n,"national_id"));
      if(!val(n,"phone").isBlank())c.setPhone(val(n,"phone"));
      if(!val(n,"address").isBlank())c.setVillage(val(n,"address"));
      c.setNotes(val(n,"notes"));cr.saveAndFlush(c);clients.put(val(n,"key"),c);
      ObjectNode id=ids.putObject(val(n,"key"));id.put("client_id",c.getId());id.put("client_no",c.getClientNo());
     }
     for(JsonNode n:manifest.path("accounts")){
      var c=clients.get(val(n,"key"));var a=new AssetAccount();a.setClient(c);a.setBranch(c.getBranch());
      if(!val(n,"number").isBlank())a.setAccountNo(val(n,"number"));a.setNotes(val(n,"notes"));ar.saveAndFlush(a);accounts.put(val(n,"key"),a);ids.withObject(val(n,"key")).put("account_id",a.getId());
     }
     for(JsonNode n:manifest.path("projects")){
      var p=new Project();p.setAccount(accounts.get(val(n,"key")));p.setAssetDescription(val(n,"description"));
      p.setStatus(ProjectStatus.HISTORY_REVIEW);p.setNotes(val(n,"notes"));pr.saveAndFlush(p);projects.put(val(n,"key"),p);ids.withObject(val(n,"key")).put("project_id",p.getId());
     }
     for(JsonNode n:manifest.path("payments")){
      String key=val(n,"key");var b=branches.findByCode(val(n,"branch")).orElseThrow();
      var header=payr.saveAndFlush(new ReceiptPayment(b,val(n,"number"),amount(n)));
      for(JsonNode line:n.path("allocations")){
       var r=new Receipt();r.setPayment(header);r.setReceiptNo(val(n,"number"));r.setBranch(b);r.setReceiptDate(LocalDate.parse(val(n,"date")));r.setType(ReceiptType.valueOf(val(line,"type")));r.setAmount(amount(line));
       r.setClient(clients.get(key));
       if(!r.getType().isMembershipFee())r.setAccount(accounts.get(key));
       if(r.getType().needsProject() && n.path("project_link").asBoolean())r.setProject(projects.get(key));
       r.setRecordedPayer(val(n,"payer"));r.setSource(Receipt.SOURCE_RECONCILED);
       r.setDescription("Original purpose: "+val(n,"purpose")+". Evidence: "+val(n,"source")+" | "+val(n,"evidence")+". Review: "+val(n,"review"));
       rr.saveAndFlush(r);
      }
     }
     var status=ctx.getBean(StatusService.class);for(var c:clients.values())status.recalcClient(c);for(var a:accounts.values())status.recalcAccount(a);for(var p:projects.values())status.recalcProject(p);
    });
   }
   try(var c=ds.getConnection()) {
    require(scalar(c,"SELECT COUNT(*) FROM CLIENT").intValue()==manifest.path("clients").size(),"Client count");
    require(scalar(c,"SELECT COUNT(*) FROM ASSET_ACCOUNT").intValue()==manifest.path("accounts").size(),"Account count");
    require(scalar(c,"SELECT COUNT(*) FROM PROJECT").intValue()==manifest.path("projects").size(),"Project count");
    require(scalar(c,"SELECT COUNT(*) FROM RECEIPT_PAYMENT").intValue()==manifest.path("payments").size(),"Physical receipt count");
    BigDecimal expected=BigDecimal.ZERO;int allocations=0;for(var p:manifest.path("payments")){expected=expected.add(amount(p));allocations+=p.path("allocations").size();}
    require(scalar(c,"SELECT COUNT(*) FROM RECEIPT").intValue()==allocations,"Allocation count");
    require(scalar(c,"SELECT SUM(AMOUNT) FROM RECEIPT").compareTo(expected)==0,"Allocation cash total");
    require(scalar(c,"SELECT SUM(TOTAL) FROM RECEIPT_PAYMENT").compareTo(expected)==0,"Physical cash total");
    require(scalar(c,"SELECT COUNT(*) FROM RECEIPT_PAYMENT p WHERE p.TOTAL <> (SELECT SUM(r.AMOUNT) FROM RECEIPT r WHERE r.PAYMENT_ID=p.ID)").signum()==0,"Every physical receipt balances");
    require(scalar(c,"SELECT COUNT(*) FROM PROJECT WHERE LOAN_PRINCIPAL IS NOT NULL OR LOAN_INTEREST IS NOT NULL OR PROJECT_START_DATE IS NOT NULL").signum()==0,"No invented loan balances/disbursements");
    require(scalar(c,"SELECT COUNT(*) FROM RECEIPT WHERE SOURCE <> 'RECONCILED' OR PAYMENT_METHOD IS NOT NULL OR CAPTURED_BY IS NOT NULL OR MONTHS IS NOT NULL").signum()==0,"No invented payment methods, clerks or subscription months");
    require(scalar(c,"SELECT COUNT(*) FROM CLIENT WHERE DATE_REGISTERED IS NOT NULL OR MEMBER_SINCE IS NOT NULL OR SUBS_PAID_UNTIL IS NOT NULL").signum()==0,"No invented membership dates/coverage");
    for(var p:manifest.path("payments")){
     try(var q=c.prepareStatement("SELECT COUNT(*),COALESCE(SUM(AMOUNT),0) FROM RECEIPT r JOIN BRANCH b ON b.ID=r.BRANCH_ID WHERE b.CODE=? AND r.RECEIPT_NO=? AND r.RECEIPT_DATE=?")){
      q.setString(1,val(p,"branch"));q.setString(2,val(p,"number"));q.setObject(3,LocalDate.parse(val(p,"date")));try(var r=q.executeQuery()){r.next();require(r.getInt(1)==p.path("allocations").size() && r.getBigDecimal(2).compareTo(amount(p))==0,"Receipt "+val(p,"number")+" date/branch/total");}
     }
    }
    require(scalar(c,"SELECT OPENING_FEE_PAID FROM ASSET_ACCOUNT a JOIN CLIENT c ON c.ID=a.CLIENT_ID WHERE c.SURNAME='Kuodza'").compareTo(new BigDecimal("50"))==0,"Kuodza fee balance");
    require(scalar(c,"SELECT TOTAL_DEPOSITED FROM PROJECT p JOIN ASSET_ACCOUNT a ON a.ID=p.ACCOUNT_ID JOIN CLIENT c ON c.ID=a.CLIENT_ID WHERE c.SURNAME='Kuodza'").compareTo(new BigDecimal("255"))==0,"Kuodza matched project deposits");
    require(scalar(c,"SELECT COUNT(*) FROM RECEIPT WHERE RECEIPT_NO IN ('4816','6403','4824','6477')").signum()==0,"Unconfirmed receipts withheld");
    for(var n:manifest.path("clients")){
     String key=val(n,"key");BigDecimal fee=BigDecimal.ZERO;
     for(var p:manifest.path("payments"))if(val(p,"key").equals(key))for(var line:p.path("allocations"))if(val(line,"type").equals("ACCOUNT_OPENING"))fee=fee.add(amount(line));
     try(var q=c.prepareStatement("SELECT a.OPENING_FEE_PAID FROM ASSET_ACCOUNT a JOIN CLIENT c ON c.ID=a.CLIENT_ID WHERE c.CLIENT_NO=?")){
      if(!verify)q.setString(1,ids.path(key).path("client_no").asText());else {int i=1;for(var item:manifest.path("clients")){if(val(item,"key").equals(key))break;i++;}q.setString(1,String.format("REC-C%05d",i));}
      try(var r=q.executeQuery()){if(r.next())require(r.getBigDecimal(1).compareTo(fee)==0,"Opening fees "+key);}
     }
    }
    System.out.println("VERIFIED matched database: clients="+manifest.path("clients").size()+", accounts="+manifest.path("accounts").size()+", projects="+manifest.path("projects").size()+", physical receipts="+manifest.path("payments").size()+", allocations="+allocations+", cash=$"+expected);
   }
   // Exercise production reports and exports against the reconstructed links, including null owners/projects.
   var tx=new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
   tx.executeWithoutResult(t->{
    var report=ctx.getBean(ReportService.class).cashReport(LocalDate.of(2026,1,1),LocalDate.of(2026,12,31),null);
    BigDecimal expected=BigDecimal.ZERO;for(var p:manifest.path("payments"))expected=expected.add(amount(p));require(report.receiptsTotal().compareTo(expected)==0,"Production cash report total");
    try{byte[] data=ctx.getBean(ExcelExportService.class).masterRegister(LocalDate.of(2026,10,11));require(data.length>0,"Production register export");}catch(Exception ex){throw new RuntimeException(ex);}
   });
   System.out.println("VERIFIED production cash report and master export.");
   var web=(org.springframework.web.context.WebApplicationContext)ctx;
   var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(web)
       .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
   java.util.List<String> pages=new java.util.ArrayList<>(java.util.List.of("/", "/clients", "/register?tab=deposits", "/register?tab=projects", "/register?tab=loans", "/register?tab=subs", "/receipts?from=2026-01-01&to=2026-12-31", "/reports/daily?all=true&from=2026-01-01&to=2026-12-31"));
   try(var c=ds.getConnection()) {
    for(String table:java.util.List.of("CLIENT","ASSET_ACCOUNT","PROJECT","RECEIPT")) {
     String route=switch(table){case "CLIENT"->"/clients/";case "ASSET_ACCOUNT"->"/accounts/";case "PROJECT"->"/projects/";default->"/receipts/";};
     try(var st=c.createStatement();var r=st.executeQuery("SELECT ID FROM "+table)){while(r.next())pages.add(route+r.getLong(1));}
    }
   }
   for(String page:pages) {
    var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(page)
        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("verification"))).andReturn().getResponse();
    require(response.getStatus()==200,"Production screen "+page);
   }
   System.out.println("VERIFIED "+pages.size()+" production screens against reconstructed records.");

  }
  if(!verify){json.writerWithDefaultPrettyPrinter().writeValue(folder.resolve("imported-ids.json").toFile(),ids);Files.writeString(folder.resolve("verified.txt"),"Matched reconstruction; all database assertions and production reports passed. Manifest: "+manifestPath);}
 }
 static void require(boolean value,String message){if(!value)throw new IllegalStateException("Verification failed: "+message);}
 static BigDecimal scalar(Connection c,String sql)throws SQLException{try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next())throw new IllegalStateException("Missing verification record");return r.getBigDecimal(1);}}
}
