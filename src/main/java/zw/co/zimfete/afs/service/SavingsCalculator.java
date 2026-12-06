package zw.co.zimfete.afs.service;

import java.math.*;
import java.time.LocalDate;
import java.util.*;
import zw.co.zimfete.afs.domain.SavingsEntry;

/** Each deposit has its own 30-day anniversaries. Retained interest compounds on that same cycle. */
public final class SavingsCalculator {
    private SavingsCalculator() {}
    public record Line(LocalDate date, String description, BigDecimal credit, BigDecimal debit, BigDecimal balance) {}
    public record Balance(BigDecimal principal, BigDecimal interest, BigDecimal earned, List<Line> lines) {
        public BigDecimal getTotal() { return principal.add(interest); }
    }
    private static class Lot {
        BigDecimal principal, interest = BigDecimal.ZERO;
        LocalDate next;
        Lot(BigDecimal amount, LocalDate date) { principal = amount; next = date.plusDays(30); }
        BigDecimal total() { return principal.add(interest); }
    }
    public static Balance calculate(List<SavingsEntry> entries, LocalDate asOf, BigDecimal rate) {
        List<Lot> lots = new ArrayList<>();
        List<Line> lines = new ArrayList<>();
        BigDecimal earned = BigDecimal.ZERO;
        for (SavingsEntry e : entries) {
            if (e.getDate().isAfter(asOf)) break;
            if (e.isReversed()) continue;
            earned = earned.add(accrue(lots, e.getDate(), rate, lines));
            if (e.getKind() != SavingsEntry.Kind.WITHDRAWAL) {
                lots.add(new Lot(e.getAmount(), e.getDate()));
                lines.add(new Line(e.getDate(), e.getKind() + " · " + e.getReference(), e.getAmount(), BigDecimal.ZERO, total(lots)));
            } else {
                take(lots, e.getInterestPart(), true);
                take(lots, e.getAmount().subtract(e.getInterestPart()), false);
                lines.add(new Line(e.getDate(), "Withdrawal · " + e.getReference(), BigDecimal.ZERO, e.getAmount(), total(lots)));
            }
        }
        earned = earned.add(accrue(lots, asOf, rate, lines));
        return new Balance(lots.stream().map(l -> l.principal).reduce(BigDecimal.ZERO, BigDecimal::add),
                lots.stream().map(l -> l.interest).reduce(BigDecimal.ZERO, BigDecimal::add), earned, List.copyOf(lines));
    }
    private static BigDecimal accrue(List<Lot> lots, LocalDate to, BigDecimal rate, List<Line> lines) {
        BigDecimal earned = BigDecimal.ZERO;
        while (true) {
            LocalDate next = lots.stream().filter(l -> l.total().signum() > 0).map(l -> l.next)
                    .filter(d -> !d.isAfter(to)).min(LocalDate::compareTo).orElse(null);
            if (next == null) return earned;
            BigDecimal credit = BigDecimal.ZERO;
            for (Lot lot : lots) if (lot.next.equals(next) && lot.total().signum() > 0) {
                BigDecimal interest = lot.total().multiply(rate).setScale(2, RoundingMode.HALF_UP);
                lot.interest = lot.interest.add(interest);
                lot.next = lot.next.plusDays(30);
                credit = credit.add(interest);
            }
            earned = earned.add(credit);
            lines.add(new Line(next, "10% interest · completed 30-day cycle", credit, BigDecimal.ZERO, total(lots)));
        }
    }
    private static BigDecimal total(List<Lot> lots) { return lots.stream().map(Lot::total).reduce(BigDecimal.ZERO, BigDecimal::add); }
    private static void take(List<Lot> lots, BigDecimal amount, boolean interest) {
        BigDecimal remaining = amount;
        for (Lot lot : lots) {
            BigDecimal available = interest ? lot.interest : lot.principal;
            BigDecimal used = available.min(remaining);
            if (interest) lot.interest = lot.interest.subtract(used); else lot.principal = lot.principal.subtract(used);
            remaining = remaining.subtract(used);
        }
        if (remaining.signum() != 0) throw new IllegalStateException("Savings ledger would become negative.");
    }
}
