import java.nio.file.*;
import javax.xml.parsers.DocumentBuilderFactory;
/** Uses the already-tested Maven runtime; no additional dependencies or credentials in arguments. */
public class RunMatchedDatabase {
 public static void main(String[] args)throws Exception {
  var f=DocumentBuilderFactory.newInstance();f.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
  var doc=f.newDocumentBuilder().parse("target/surefire-reports/TEST-zw.co.zimfete.afs.SplitReceiptTest.xml");
  var nodes=doc.getElementsByTagName("property");String cp=null;
  for(int i=0;i<nodes.getLength();i++){var e=(org.w3c.dom.Element)nodes.item(i);if(e.getAttribute("name").equals("java.class.path"))cp=e.getAttribute("value");}
  if(cp==null)throw new IllegalStateException("Run Maven tests first");
  var command=new java.util.ArrayList<String>();command.add(Path.of(System.getProperty("java.home"),"bin","java.exe").toString());command.add("-cp");command.add(cp);command.add("scripts/RebuildMatchedDatabase.java");command.addAll(java.util.Arrays.asList(args));
  int result=new ProcessBuilder(command).inheritIO().start().waitFor();if(result!=0)throw new IllegalStateException("Reconstruction failed: "+result);
 }
}
