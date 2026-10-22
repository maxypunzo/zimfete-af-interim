package zw.co.zimfete.afs;

import static org.assertj.core.api.Assertions.assertThat;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;

/** Uses a real servlet multipart request, session cookies and CSRF tokens. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:district-http-test;DB_CLOSE_DELAY=-1")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DistrictUploadHttpTest {
    @LocalServerPort int port;
    @Autowired ExcelExportService export;
    @Autowired BranchRepository branches;
    @Autowired ReceiptRepository receipts;
    final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    URI uri(String path) { return URI.create("http://localhost:" + port + path); }
    HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    String token(String html) {
        var inputs = Pattern.compile("<input[^>]+>").matcher(html);
        while (inputs.find()) {
            String input = inputs.group();
            if (!input.contains("name=\"_csrf\"")) continue;
            var value = Pattern.compile("value=\"([^\"]+)\"").matcher(input);
            if (value.find()) return value.group(1);
        }
        throw new AssertionError("CSRF input missing");
    }
    HttpResponse<String> upload(byte[] file, Long branch, String csrf) throws Exception {
        String boundary = "ZimFeteTestBoundary";
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"branchId\"\r\n\r\n" + branch
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"return.xlsx\"\r\n"
                + "Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(file); body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return http.send(HttpRequest.newBuilder(uri("/import?_csrf=" + URLEncoder.encode(csrf, StandardCharsets.UTF_8)))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
    }
    @Test void uploadShowsResultsAndExpiredTokenExplainsWhyNothingWasPosted() throws Exception {
        String loginToken = token(get("/login").body());
        var login = http.send(HttpRequest.newBuilder(uri("/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=afm&password=test&_csrf=" + URLEncoder.encode(loginToken, StandardCharsets.UTF_8)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(302);
        var branch = branches.findByCode("UMP").orElseThrow();
        byte[] file;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(export.districtReturnTemplate(branch.getId())))) {
            Row r = wb.getSheet("Receipts").getRow(1);
            r.getCell(0).setCellValue(LocalDate.now());
            r.getCell(1).setCellValue("HTTP0001");
            r.createCell(2).setCellValue("ACCOUNT_OPENING");
            r.createCell(3).setCellValue("UploadTestClient");
            r.getCell(17).setCellValue(50);
            Row failed = wb.getSheet("Receipts").getRow(2);
            failed.getCell(0).setCellValue(LocalDate.now());
            failed.getCell(1).setCellValue("HTTP0002");
            failed.createCell(2).setCellValue("ASSET_DEPOSIT");
            failed.createCell(3).setCellValue("=Needs, \"Review\"");
            // Deliberately leave Amount blank: the report must identify this row without posting it.
            ByteArrayOutputStream out = new ByteArrayOutputStream(); wb.write(out); file = out.toByteArray();
        }
        assertThat(upload(file, branch.getId(), token(get("/import").body())).statusCode()).isEqualTo(302);
        String result = get("/import").body();
        assertThat(result).contains("Import finished: 1 posted", "Result for return.xlsx", "View receipt");
        assertThat(result).contains("Records needing attention", "HTTP0002", "Amount is missing.", "Excel row");
        assertThat(result.indexOf("Records needing attention")).isLessThan(result.indexOf("2. Upload a return"));
        assertThat(get("/import").body()).contains("HTTP0002", "Amount is missing."); // Survives refresh.
        var reportLink = Pattern.compile("href=\"(/import/attention.csv\\?review=([^\"]+))\"").matcher(result);
        assertThat(reportLink.find()).isTrue();
        String path = reportLink.group(1), review = reportLink.group(2);
        var csv = get(path);
        assertThat(csv.statusCode()).isEqualTo(200);
        assertThat(csv.body()).contains("\"Receipts\",\"3\"", "HTTP0002", "Amount is missing.", "\"'=Needs, \"\"Review\"\"\"")
                .doesNotContain("HTTP0001");
        assertThat(get("/import/attention.csv?review=not-in-session").statusCode()).isEqualTo(404);
        assertThat(upload(file, branch.getId(), token(get("/import").body())).statusCode()).isEqualTo(302);
        assertThat(get("/import").body()).contains("0 posted, 1 already captured, 1 need attention");
        assertThat(get("/import?review=" + review).body()).contains("HTTP0002", "Amount is missing.");
        assertThat(receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), "HTTP0001")).hasSize(1);
        assertThat(upload(file, branch.getId(), "expired-token").statusCode()).isEqualTo(302);
        assertThat(get("/import").body()).contains("session or security token expired");
        assertThat(receipts.findByBranchIdAndReceiptNoIgnoreCaseOrderByIdAsc(branch.getId(), "HTTP0001")).hasSize(1);
    }
}
