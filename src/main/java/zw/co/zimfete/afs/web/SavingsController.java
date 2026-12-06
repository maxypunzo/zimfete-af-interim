package zw.co.zimfete.afs.web;
import java.time.*;
import java.math.BigDecimal;
import java.security.Principal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import zw.co.zimfete.afs.domain.*;
import zw.co.zimfete.afs.repo.*;
import zw.co.zimfete.afs.service.*;
@Controller
@RequestMapping("/savings")
public class SavingsController {
    private final SavingsService service;
    private final SavingsAccountRepository accounts;
    private final SavingsNoticeRepository notices;
    private final SavingsEntryRepository entries;
    private final ClientRepository clients;
    private final ReceiptRepository receipts;
    public SavingsController(SavingsService service, SavingsAccountRepository accounts, SavingsNoticeRepository notices,
            SavingsEntryRepository entries, ClientRepository clients, ReceiptRepository receipts) {
        this.service=service; this.accounts=accounts; this.notices=notices; this.entries=entries; this.clients=clients; this.receipts=receipts;
    }
    @GetMapping
    public String list(@RequestParam(required=false) Long branchId, @RequestParam(required=false) Long clientId, Model model) {
        if (clientId!=null) {
            var account=accounts.findByClientId(clientId);
            if (account.isPresent()) return "redirect:/savings/"+account.get().getId();
            model.addAttribute("client",clients.findById(clientId).orElseThrow());
        }
        var rows=accounts.findAll().stream().filter(a -> branchId==null || a.getBranch().getId().equals(branchId)).toList();
        model.addAttribute("accounts",rows); model.addAttribute("branchId",branchId);
        java.util.Map<Long,BigDecimal> balances=new java.util.HashMap<>();
        rows.forEach(a -> balances.put(a.getId(),service.balance(a.getId(),LocalDate.now()).getTotal()));
        model.addAttribute("balances",balances);
        return "savings/list";
    }
    @PostMapping("/open")
    public String open(@RequestParam Long clientId, RedirectAttributes ra) {
        try { return "redirect:/savings/"+service.open(clientId,LocalDate.now()).getId(); }
        catch (BusinessException e) { ra.addFlashAttribute("error",e.getMessage()); return "redirect:/savings?clientId="+clientId; }
    }
    @GetMapping("/{id}")
    public String view(@PathVariable Long id, @RequestParam(required=false) LocalDate asOf, Model model) {
        SavingsAccount a=accounts.findById(id).orElseThrow();
        LocalDate date=asOf==null || asOf.isAfter(LocalDate.now()) ? LocalDate.now() : asOf;
        model.addAttribute("a",a); model.addAttribute("b",service.balance(id,date)); model.addAttribute("asOf",date);
        model.addAttribute("today",LocalDate.now()); model.addAttribute("notices",notices.findByAccountIdOrderByIdDesc(id));
        model.addAttribute("entries",entries.findByAccountIdOrderByDateAscIdAsc(id));
        model.addAttribute("deposits",receipts.findByClientIdOrderByReceiptDateDescIdDesc(a.getClient().getId()).stream().filter(Receipt::isAllocatableDeposit).toList());
        return "savings/view";
    }
    @GetMapping("/{id}/statement.xlsx")
    public org.springframework.http.ResponseEntity<byte[]> statement(@PathVariable Long id,@RequestParam(required=false) LocalDate asOf) throws java.io.IOException {
        SavingsAccount a=accounts.findById(id).orElseThrow();
        LocalDate date=asOf==null || asOf.isAfter(LocalDate.now()) ? LocalDate.now() : asOf;
        var b=service.balance(id,date);
        try (var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(); var out=new java.io.ByteArrayOutputStream()) {
            var sheet=book.createSheet("Savings statement");
            sheet.createRow(0).createCell(0).setCellValue(a.getNumber()+" | "+a.getClient().getFullName());
            sheet.createRow(1).createCell(0).setCellValue("As at "+date+" | 10% every 30 days per deposit; retained interest compounds");
            sheet.createRow(2).createCell(0).setCellValue("No pro-rata interest for incomplete cycles. Transfers start from transfer date. Withdrawals use interest first, then oldest principal.");
            sheet.createRow(3).createCell(0).setCellValue("Principal "+b.principal()+" | Retained interest "+b.interest()+" | Balance "+b.getTotal());
            String[] labels={"Date","Description","Credit USD","Withdrawal USD","Balance USD"};
            var header=sheet.createRow(5);
            for(int c=0;c<labels.length;c++) header.createCell(c).setCellValue(labels[c]);
            var money=book.createCellStyle(); money.setDataFormat(book.createDataFormat().getFormat("#,##0.00"));
            int row=6;
            for(var line:b.lines()) {
                var r=sheet.createRow(row++); r.createCell(0).setCellValue(line.date().toString()); r.createCell(1).setCellValue(line.description());
                java.math.BigDecimal[] amounts={line.credit(),line.debit(),line.balance()};
                for(int c=0;c<3;c++) { var cell=r.createCell(c+2); cell.setCellValue(amounts[c].doubleValue()); cell.setCellStyle(money); }
            }
            sheet.createFreezePane(0,6);
            for(int c=0;c<labels.length;c++) { sheet.autoSizeColumn(c); sheet.setColumnWidth(c,Math.min(18000,sheet.getColumnWidth(c)+512)); }
            book.write(out); return ReportController.file(out.toByteArray(),a.getNumber()+"-"+date+".xlsx");
        }
    }
    @PostMapping("/{id}/deposit")
    public String deposit(@PathVariable Long id,@RequestParam BigDecimal amount,@RequestParam String receiptNo,
            @RequestParam LocalDate date,@RequestParam String method,Principal actor,RedirectAttributes ra) {
        return action(id,ra,() -> service.deposit(id,amount,receiptNo,date,method,actor.getName()));
    }
    @PostMapping("/{id}/transfer")
    public String transfer(@PathVariable Long id,@RequestParam Long receiptId,@RequestParam String reason,
            @RequestParam(defaultValue="false") boolean surveyNotDone,Principal actor,RedirectAttributes ra) {
        return action(id,ra,() -> service.transfer(id,receiptId,reason,surveyNotDone,actor.getName()));
    }
    @PostMapping("/{id}/notice")
    public String notice(@PathVariable Long id,@RequestParam SavingsNotice.Mode mode,@RequestParam(required=false) BigDecimal amount,
            @RequestParam int days,@RequestParam String reason,Principal actor,RedirectAttributes ra) {
        return action(id,ra,() -> service.notice(id,mode,amount,days,reason,actor.getName()));
    }
    @PostMapping("/{id}/notices/{noticeId}/pay")
    public String pay(@PathVariable Long id,@PathVariable Long noticeId,@RequestParam String reference,Principal actor,RedirectAttributes ra) {
        return action(id,ra,() -> service.pay(id,noticeId,reference,actor.getName()));
    }
    @PostMapping("/{id}/notices/{noticeId}/cancel")
    public String cancel(@PathVariable Long id,@PathVariable Long noticeId,Principal actor,RedirectAttributes ra) {
        return action(id,ra,() -> service.cancelNotice(id,noticeId,actor.getName()));
    }
    @PostMapping("/{id}/close")
    public String close(@PathVariable Long id,RedirectAttributes ra) { return action(id,ra,() -> service.close(id)); }
    @PostMapping("/{id}/reopen")
    public String reopen(@PathVariable Long id,RedirectAttributes ra) { return action(id,ra,() -> service.reopen(id)); }
    @PostMapping("/{id}/entries/{entryId}/correct")
    public String correct(@PathVariable Long id,@PathVariable Long entryId,@RequestParam String reason,Principal actor,RedirectAttributes ra) {
        return action(id,ra,() -> service.correctToday(id,entryId,reason,actor.getName()));
    }
    private String action(Long id,RedirectAttributes ra,Runnable operation) {
        try { operation.run(); ra.addFlashAttribute("message","Savings record saved."); }
        catch (BusinessException e) { ra.addFlashAttribute("error",e.getMessage()); }
        return "redirect:/savings/"+id;
    }
}
