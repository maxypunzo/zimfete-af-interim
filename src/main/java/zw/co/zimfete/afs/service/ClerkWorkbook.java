package zw.co.zimfete.afs.service;

import java.util.Arrays;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.*;
import zw.co.zimfete.afs.domain.*;

/**
 * The validated workbook a district asset finance clerk (AFC) keeps offline and sends on WhatsApp, and HQ imports
 * without retyping. Entries are checked as they are typed (dates, amounts, lists, repeated receipt numbers) and a
 * Check column says in plain words what is still wrong with each row. Headings and formulas are locked.
 */
final class ClerkWorkbook {
    static final int ROWS = 1500;
    private static final int LAST = ROWS + 1; // last Excel row number of the input area

    // Receipts columns (0-based), in the order of ExcelExportService.RETURN_RECEIPT_COLUMNS
    private static final int DATE = 0, RECEIPT_NO = 1, TYPE = 2, FIRST = 3, ID = 5, PHONE = 6, GENDER = 7,
            CATEGORY = 11, ACCOUNT = 12, ASSET_TYPE = 13, QUOTE = 15, TARGET = 16, AMOUNT = 17, MONTHS = 18, METHOD = 19,
            CHECK = ExcelExportService.RETURN_RECEIPT_COLUMNS.length;

    private static final String[] METHODS = {"Cash", "EcoCash", "Bank transfer", "Swipe", "InnBucks", "OneMoney"};

    private final XSSFWorkbook wb;
    private final Branch branch;
    private final CellStyle head, input, inputDate, inputMoney, check, title, note, exampleText, exampleDate, exampleMoney,
            lockedDate, lockedMoney;

    /** Enhance the current template rather than rebuilding an older column layout. */
    ClerkWorkbook(Branch branch, XSSFWorkbook workbook) {
        this.branch = branch;
        this.wb = workbook;
        Font base = wb.getFontAt(0);
        base.setFontName("Arial");
        base.setFontHeightInPoints((short) 10);
        DataFormat fmt = wb.createDataFormat();

        Font bold = wb.createFont();
        bold.setFontName("Arial");
        bold.setBold(true);
        bold.setColor(IndexedColors.WHITE.getIndex());
        head = wb.createCellStyle();
        head.setFont(bold);
        head.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        head.setWrapText(true);
        head.setVerticalAlignment(VerticalAlignment.CENTER);

        input = unlocked(null);
        inputDate = unlocked(fmt.getFormat("dd/mm/yyyy"));
        inputMoney = unlocked(fmt.getFormat("#,##0.00"));

        Font checkFont = wb.createFont();
        checkFont.setFontName("Arial");
        checkFont.setBold(true);
        check = wb.createCellStyle();
        check.setFont(checkFont);
        check.setLocked(true);

        Font big = wb.createFont();
        big.setFontName("Arial");
        big.setBold(true);
        big.setFontHeightInPoints((short) 13);
        title = wb.createCellStyle();
        title.setFont(big);
        Font italic = wb.createFont();
        italic.setFontName("Arial");
        italic.setItalic(true);
        italic.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
        note = wb.createCellStyle();
        note.setFont(italic);

        exampleText = wb.createCellStyle();
        exampleText.setFillForegroundColor(IndexedColors.LIGHT_YELLOW.getIndex());
        exampleText.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        exampleDate = wb.createCellStyle();
        exampleDate.cloneStyleFrom(exampleText);
        exampleDate.setDataFormat(fmt.getFormat("dd/mm/yyyy"));
        exampleMoney = wb.createCellStyle();
        exampleMoney.cloneStyleFrom(exampleText);
        exampleMoney.setDataFormat(fmt.getFormat("#,##0.00"));
        lockedDate = wb.createCellStyle();
        lockedDate.setDataFormat(fmt.getFormat("dd/mm/yyyy"));
        lockedMoney = wb.createCellStyle();
        lockedMoney.setDataFormat(fmt.getFormat("#,##0.00"));
    }

    void enhance() {
        receipts();
        expenditure();
        example();
        java.util.Map<Short,CellStyle> unlocked = new java.util.HashMap<>();
        Sheet daily = wb.getSheet("Daily return");
        for (int r=1; r<=ROWS; r++) {
            Row row = daily.getRow(r);
            for (int c=0; c<ExcelExportService.RETURN_DAILY_COLUMNS.length; c++) {
                Cell cell = row.getCell(c);
                if (cell == null) cell = row.createCell(c);
                CellStyle style = unlocked.computeIfAbsent(cell.getCellStyle().getIndex(), key -> {
                    CellStyle st = wb.createCellStyle(); st.cloneStyleFrom(wb.getCellStyleAt(key)); st.setLocked(false); return st;
                });
                cell.setCellStyle(style);
            }
        }
        Sheet summary = wb.getSheet("Summary");
        for (int r : new int[]{2,3}) summary.getRow(r).getCell(1).setCellStyle(inputDate);
        int problems = summary.getLastRowNum()+2;
        for (String[] source : new String[][]{{"Receipts", org.apache.poi.ss.util.CellReference.convertNumToColString(CHECK)},
                {"Expenditure", org.apache.poi.ss.util.CellReference.convertNumToColString(ExcelExportService.RETURN_EXPENSE_COLUMNS.length)}}) {
            Row row = summary.createRow(problems++);
            row.createCell(0).setCellValue(source[0]+" rows needing attention");
            String range=source[0]+"!$"+source[1]+"$2:$"+source[1]+"$"+LAST;
            row.createCell(1).setCellFormula("COUNTIFS("+range+",\"<>\","+range+",\"<>OK\")");
        }
        Sheet help = wb.getSheet("How to fill");
        help.createRow(help.getLastRowNum()+2).createCell(0).setCellValue("CHECK columns flag missing information. White input cells stay editable; headings and formulas are protected. See Example. Complete Daily return even on zero-activity days.");
        for (Sheet sheet : wb) lockSheet(sheet);
        wb.setSheetHidden(wb.getSheetIndex("Lists"), true);
        wb.setForceFormulaRecalculation(true);
    }

    // ------------------------------------------------------------------------------------------ sheets

    private void receipts() {
        XSSFSheet s = wb.getSheet("Receipts");
        String[] cols = Arrays.copyOf(ExcelExportService.RETURN_RECEIPT_COLUMNS, ExcelExportService.RETURN_RECEIPT_COLUMNS.length + 1);
        cols[CHECK] = "Check";
        header(s, cols);
        for (int r = 1; r <= ROWS; r++) {
            Row row = s.createRow(r);
            for (int c = 0; c < CHECK; c++) {
                row.createCell(c).setCellStyle(c == DATE || c == TARGET ? inputDate : c == QUOTE || c == AMOUNT || c == 22 || c == 23 ? inputMoney : input);
            }
            Cell ck = row.createCell(CHECK);
            ck.setCellFormula(receiptCheck(r + 1));
            ck.setCellStyle(check);
        }
        int[] widths = {12, 11, 18, 15, 14, 15, 13, 9, 15, 11, 16, 18, 13, 16, 22, 12, 12, 11, 9, 13, 14, 20, 34};
        for (int i = 0; i < widths.length; i++) s.setColumnWidth(i, widths[i] * 256);
        s.createFreezePane(3, 1);

        DataValidationHelper h = s.getDataValidationHelper();
        date(s, h, DATE, "Date", true);
        date(s, h, TARGET, "Target date", false);
        custom(s, h, RECEIPT_NO, "AND(LEN(B2)<=20,COUNTIF($B$2:$B$" + LAST + ",B2)=1)", "Receipt No",
                "This receipt number is already in the file. Each receipt number can be used once.");
        list(s, h, TYPE, "Lists!$A$2:$A$" + (ReceiptType.values().length + 1), "Type", "Pick the type from the list.");
        list(s, h, GENDER, "Lists!$F$2:$F$3", "Gender", "Pick Female or Male.");
        list(s, h, CATEGORY, "Lists!$E$2:$E$" + (veteranCategories().length + 1), "Category",
                "Pick the veteran category from the list (members only).");
        list(s, h, ASSET_TYPE, "Lists!$B$2:$B$" + (AssetType.values().length + 1), "Asset type", "Pick the asset type from the list.");
        list(s, h, METHOD, "Lists!$D$2:$D$" + (METHODS.length + 1), "Payment method", "Pick the payment method from the list.");
        decimal(s, h, AMOUNT, "0.01", "100000", "Amount", "Amount must be a number greater than 0 (no $ sign).");
        decimal(s, h, QUOTE, "1", "1000000", "Quotation cost", "Quotation cost must be a number (no $ sign).");
        DataValidation months = h.createValidation(h.createIntegerConstraint(DataValidationConstraint.OperatorType.BETWEEN, "1", "120"),
                range(MONTHS));
        stop(months, "Months", "Months must be a whole number from 1 to 120.");
        s.addValidationData(months);
        custom(s, h, ID, "LEN(F2)<=20", "National ID", "National ID is too long.");
        custom(s, h, PHONE, "LEN(G2)<=20", "Phone", "Phone number is too long.");
        custom(s, h, ACCOUNT, "LEN(M2)<=20", "Account No", "Account number is too long.");
        custom(s, h, FIRST, "LEN(D2)<=60", "First name", "Name is too long.");

        redWhenProblem(s, org.apache.poi.ss.util.CellReference.convertNumToColString(CHECK), CHECK);
        s.setColumnWidth(CHECK, 48*256);
        CellStyle receiptText = unlocked(wb.createDataFormat().getFormat("@"));
        for (int r=1; r<=ROWS; r++) s.getRow(r).getCell(RECEIPT_NO).setCellStyle(receiptText);
        s.setAutoFilter(new CellRangeAddress(0, ROWS, 0, CHECK));
        lockSheet(s);
    }

    /** Plain-words check of one receipts row (Excel row n). */
    private static String receiptCheck(int n) {
        String t = "$C" + n, amt = "$R" + n, acc = "$M" + n;
        String accountKnown = "OR(COUNTIF(Accounts!$A:$A," + acc + ")>0,COUNTIFS($M$2:$M$" + LAST + "," + acc + ",$C$2:$C$" + LAST
                + ",\"ACCOUNT_OPENING\")>0)";
        return "IF(COUNTA($A" + n + ":$Y" + n + ")=0,\"\","
                + "IF($A" + n + "=\"\",\"Date missing\","
                + "IF($B" + n + "=\"\",\"Receipt No missing\","
                + "IF(" + t + "=\"\",\"Type missing\","
                + "IF(" + amt + "=\"\",\"Amount missing\","
                + "IF(AND(OR(" + t + "=\"ASSET_DEPOSIT\"," + t + "=\"LOAN_REPAYMENT\")," + acc + "=\"\"),\"Account No needed\","
                + "IF(AND(OR(" + t + "=\"JOINING_FEE\"," + t + "=\"SUBSCRIPTION\"),$L" + n + "=\"\"),\"Category needed (members only)\","
                + "IF(AND(" + t + "=\"JOINING_FEE\"," + amt + "<>10),\"Joining fee is $10\","
                + "IF(AND(" + t + "=\"ACCOUNT_OPENING\"," + "IF($W" + n + "=\"\"," + amt + ",$W" + n + ")>50),\"Opening fee is at most $50\","
                + "IF(AND(" + acc + "=\"\",$D" + n + "=\"\",$F" + n + "=\"\"),\"Name or Account No needed\","
                + "IF(AND(OR(" + t + "=\"ASSET_DEPOSIT\"," + t + "=\"LOAN_REPAYMENT\"),NOT(" + accountKnown + ")),"
                + "\"Account No not on the Accounts list: check it\","
                + "\"OK\")))))))))))";
    }

    private void expenditure() {
        XSSFSheet s = wb.getSheet("Expenditure");
        String[] cols = Arrays.copyOf(ExcelExportService.RETURN_EXPENSE_COLUMNS, ExcelExportService.RETURN_EXPENSE_COLUMNS.length + 1);
        cols[ExcelExportService.RETURN_EXPENSE_COLUMNS.length] = "Check";
        header(s, cols);
        for (int r = 1; r <= ROWS; r++) {
            Row row = s.createRow(r);
            for (int c = 0; c < ExcelExportService.RETURN_EXPENSE_COLUMNS.length; c++) row.createCell(c).setCellStyle(c == 0 || c == 7 ? inputDate : c == 5 ? inputMoney : input);
            int n = r + 1;
            Cell ck = row.createCell(ExcelExportService.RETURN_EXPENSE_COLUMNS.length);
            String formula="\"OK\"";
            for (String[] required : new String[][]{{"J","Currency missing"},{"I","Payment Kind missing"},{"F","Amount missing"},
                    {"E","Recipient missing"},{"D","Description missing"},{"C","Category missing"},{"B","Voucher No missing"},{"A","Date missing"}})
                formula="IF($"+required[0]+n+"=\"\",\""+required[1]+"\","+formula+")";
            ck.setCellFormula("IF(COUNTA($A"+n+":$K"+n+")=0,\"\","+formula+")");
            ck.setCellStyle(check);
        }
        int[] widths = {12, 11, 22, 30, 20, 11, 14, 22};
        for (int i = 0; i < widths.length; i++) s.setColumnWidth(i, widths[i] * 256);
        s.createFreezePane(0, 1);
        DataValidationHelper h = s.getDataValidationHelper();
        date(s, h, 0, "Date", true);
        date(s, h, 7, "Report date", true);
        decimal(s, h, 5, "0.01", "100000", "Amount", "Amount must be a number greater than 0 (no $ sign).");
        custom(s, h, 1, "LEN(B2)<=20", "Voucher No", "Voucher number is too long.");
        redWhenProblem(s, org.apache.poi.ss.util.CellReference.convertNumToColString(ExcelExportService.RETURN_EXPENSE_COLUMNS.length), ExcelExportService.RETURN_EXPENSE_COLUMNS.length);
        s.setColumnWidth(ExcelExportService.RETURN_EXPENSE_COLUMNS.length, 35*256);
        lockSheet(s);
    }

    /** The clerk's report for any period, worked out from what they typed. */
    private void example() {
        Sheet s = wb.createSheet("Example");
        String code = branch.getCode();
        Cell t = s.createRow(0).createCell(0);
        t.setCellValue("Example rows (for reference only; this sheet is not imported). Type your own rows on the Receipts sheet.");
        t.setCellStyle(note);
        Row h = s.createRow(1);
        String[] cols = ExcelExportService.RETURN_RECEIPT_COLUMNS;
        for (int i = 0; i < cols.length; i++) {
            h.createCell(i).setCellValue(cols[i]);
            h.getCell(i).setCellStyle(head);
        }
        Object[][] rows = {
                {d(5), "4901", "JOINING_FEE", "Tendai", "Moyo", "63-123456A75", "0772000000", "Male", "Chitate", "Ward 7", null,
                        "WAR_VETERAN", null, null, null, null, null, 10, null, "Cash", "AFC name", "New SACCO member"},
                {d(5), "4902", "SUBSCRIPTION", null, null, "63-123456A75", null, null, null, null, null, "WAR_VETERAN", null, null,
                        null, null, null, 3, 3, "Cash", "AFC name", "3 months"},
                {d(5), "4903", "ACCOUNT_OPENING", "Rudo", "Chari", null, "0773000000", "Female", "Plot 4", "Ward 9", null, null,
                        code + "2641ME", "BOREHOLE", "40m borehole + pump", 1500, d(60), 20, null, "EcoCash", "AFC name", "Part payment"},
                {d(12), "4910", "ACCOUNT_OPENING", null, null, null, null, null, null, null, null, null, code + "2641ME", null, null,
                        null, null, 30, null, "Cash", "AFC name", "Balance of $50"},
                {d(12), "4911", "ASSET_DEPOSIT", null, null, null, null, null, null, null, null, null, code + "2641ME", null, null,
                        null, null, 400, null, "Cash", "AFC name", null},
                {d(12), "4912", "ACCOUNT_OPENING", "Farai", "Banda", null, "0774000000", "Male", "Banket", null, "Harare", null, null,
                        "SOLAR", "Solar for home", 900, null, 50, null, "Cash", "AFC name", "Client from outside our areas"},
        };
        for (int i = 0; i < rows.length; i++) {
            Row row = s.createRow(i + 2);
            for (int c = 0; c < rows[i].length; c++) {
                Object v = rows[i][c];
                Cell cell = row.createCell(c);
                if (v instanceof java.time.LocalDate ld) {
                    cell.setCellValue(ld);
                    cell.setCellStyle(exampleDate);
                } else if (v instanceof Number num) {
                    cell.setCellValue(num.doubleValue());
                    cell.setCellStyle(c == AMOUNT || c == QUOTE ? exampleMoney : exampleText);
                } else {
                    if (v != null) cell.setCellValue(v.toString());
                    cell.setCellStyle(exampleText);
                }
            }
        }
        Row eh = s.createRow(rows.length + 4);
        String[] ecols = ExcelExportService.RETURN_EXPENSE_COLUMNS;
        for (int i = 0; i < ecols.length; i++) {
            eh.createCell(i).setCellValue(ecols[i]);
            eh.getCell(i).setCellStyle(head);
        }
        Object[] e = {d(12), "V031", "Airtime & travel", "Airtime for client follow-ups", "Econet", 1, "AFC name", d(12), "OPERATING", "USD", null};
        Row er = s.createRow(rows.length + 5);
        for (int c = 0; c < e.length; c++) {
            Cell cell = er.createCell(c);
            if (e[c] instanceof java.time.LocalDate ld) {
                cell.setCellValue(ld);
                cell.setCellStyle(exampleDate);
            } else if (e[c] instanceof Number num) {
                cell.setCellValue(num.doubleValue());
                cell.setCellStyle(exampleMoney);
            } else {
                if (e[c] != null) cell.setCellValue(e[c].toString());
                cell.setCellStyle(exampleText);
            }
        }
        int[] widths = {12, 11, 18, 15, 14, 15, 13, 9, 15, 11, 16, 18, 13, 16, 22, 12, 12, 11, 9, 13, 14, 26};
        for (int i = 0; i < widths.length; i++) s.setColumnWidth(i, widths[i] * 256);
        lockSheet(s);
    }

    private static java.time.LocalDate d(int day) {
        java.time.LocalDate base = java.time.LocalDate.of(2026, 10, 1);
        return day <= 31 ? base.withDayOfMonth(day) : base.plusDays(day);
    }

    private static MemberCategory[] veteranCategories() {
        return Arrays.stream(MemberCategory.values()).filter(MemberCategory::isVeteranCommunity).toArray(MemberCategory[]::new);
    }

    private CellStyle unlocked(Short format) {
        CellStyle st = wb.createCellStyle();
        st.setLocked(false);
        st.setBorderBottom(BorderStyle.HAIR);
        st.setBottomBorderColor(IndexedColors.GREY_25_PERCENT.getIndex());
        st.setBorderRight(BorderStyle.HAIR);
        st.setRightBorderColor(IndexedColors.GREY_25_PERCENT.getIndex());
        if (format != null) st.setDataFormat(format);
        return st;
    }

    private void header(Sheet s, String[] cols) {
        Row h = s.createRow(0);
        h.setHeightInPoints(30);
        for (int i = 0; i < cols.length; i++) {
            Cell c = h.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(head);
        }
    }

    /** Protects the sheet (no password) so headings and formulas cannot be changed; input cells stay editable. */
    private static void lockSheet(Sheet sheet) {
        XSSFSheet s = (XSSFSheet) sheet;
        s.lockFormatColumns(false);
        s.lockFormatRows(false);
        s.lockAutoFilter(false);
        s.lockSort(true);
        s.lockInsertRows(true);
        s.lockDeleteRows(true);
        s.enableLocking();
    }

    private static CellRangeAddressList range(int col) {
        return new CellRangeAddressList(1, ROWS, col, col);
    }

    private static void stop(DataValidation dv, String title, String message) {
        dv.setErrorStyle(DataValidation.ErrorStyle.STOP);
        dv.setShowErrorBox(true);
        dv.createErrorBox(title, message);
        dv.setEmptyCellAllowed(true);
    }

    private static void date(Sheet s, DataValidationHelper h, int col, String title, boolean notFuture) {
        DataValidation dv = h.createValidation(h.createDateConstraint(DataValidationConstraint.OperatorType.BETWEEN,
                "DATE(2024,1,1)", notFuture ? "TODAY()" : "DATE(2100,12,31)", "dd/mm/yyyy"), range(col));
        stop(dv, title, notFuture ? "Type a date as dd/mm/yyyy. It cannot be in the future." : "Type a date as dd/mm/yyyy.");
        dv.createPromptBox(title, "dd/mm/yyyy");
        dv.setShowPromptBox(true);
        s.addValidationData(dv);
    }

    private static void list(Sheet s, DataValidationHelper h, int col, String formula, String title, String message) {
        DataValidation dv = h.createValidation(h.createFormulaListConstraint(formula), range(col));
        stop(dv, title, message);
        s.addValidationData(dv);
    }

    private static void decimal(Sheet s, DataValidationHelper h, int col, String min, String max, String title, String message) {
        DataValidation dv = h.createValidation(h.createDecimalConstraint(DataValidationConstraint.OperatorType.BETWEEN, min, max), range(col));
        stop(dv, title, message);
        s.addValidationData(dv);
    }

    private static void custom(Sheet s, DataValidationHelper h, int col, String formula, String title, String message) {
        DataValidation dv = h.createValidation(h.createCustomConstraint(formula), range(col));
        stop(dv, title, message);
        s.addValidationData(dv);
    }

    /** Check column: green when OK, red with the message otherwise. */
    private static void redWhenProblem(Sheet s, String colLetter, int col) {
        SheetConditionalFormatting cf = s.getSheetConditionalFormatting();
        ConditionalFormattingRule bad = cf.createConditionalFormattingRule("AND(" + colLetter + "2<>\"\"," + colLetter + "2<>\"OK\")");
        bad.createPatternFormatting().setFillBackgroundColor(IndexedColors.ROSE.getIndex());
        bad.createFontFormatting().setFontColorIndex(IndexedColors.DARK_RED.getIndex());
        ConditionalFormattingRule ok = cf.createConditionalFormattingRule(colLetter + "2=\"OK\"");
        ok.createFontFormatting().setFontColorIndex(IndexedColors.GREEN.getIndex());
        cf.addConditionalFormatting(new CellRangeAddress[] {new CellRangeAddress(1, ROWS, col, col)}, bad, ok);
    }
}
