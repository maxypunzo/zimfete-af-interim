package zw.co.zimfete.afs;
import static org.assertj.core.api.Assertions.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import zw.co.zimfete.afs.domain.SavingsEntry;
import zw.co.zimfete.afs.service.SavingsCalculator;
class SavingsCalculatorTest {
    final LocalDate start=LocalDate.of(2026,1,1);
    SavingsEntry credit(int day,String amount) {
        SavingsEntry e=new SavingsEntry(); e.setDate(start.plusDays(day)); e.setKind(SavingsEntry.Kind.DEPOSIT);
        e.setAmount(new BigDecimal(amount)); e.setReference("DEPOSIT"); return e;
    }
    SavingsEntry debit(int day,String amount,String interest) {
        SavingsEntry e=credit(day,amount); e.setKind(SavingsEntry.Kind.WITHDRAWAL); e.setInterestPart(new BigDecimal(interest)); return e;
    }
    SavingsCalculator.Balance at(List<SavingsEntry> entries,int day) {
        return SavingsCalculator.calculate(entries,start.plusDays(day),new BigDecimal("0.10"));
    }
    @Test void paysOnlyAfterThirtyDaysAndCompoundsEachDepositsOwnAnniversary() {
        var entries=List.of(credit(0,"100"),credit(15,"200"));
        assertThat(at(entries,29).getTotal()).isEqualByComparingTo("300");
        assertThat(at(entries,30).getTotal()).isEqualByComparingTo("310");
        assertThat(at(entries,44).getTotal()).isEqualByComparingTo("310");
        assertThat(at(entries,45).getTotal()).isEqualByComparingTo("330");
        assertThat(at(entries,60).getTotal()).isEqualByComparingTo("341");
        assertThat(at(entries,75).getTotal()).isEqualByComparingTo("363");
        assertThat(at(entries,75).earned()).isEqualByComparingTo("63");
    }
    @Test void interestOnlyWithdrawalPreservesPrincipalAndStopsCompoundingWithdrawnInterest() {
        var entries=List.of(credit(0,"100"),debit(37,"10","10"));
        assertThat(at(entries,37).principal()).isEqualByComparingTo("100");
        assertThat(at(entries,37).interest()).isZero();
        assertThat(at(entries,60).getTotal()).isEqualByComparingTo("110");
        assertThat(at(entries,60).earned()).isEqualByComparingTo("20");
    }
    @Test void partialWithdrawalUsesSavedInterestAndRemainingPrincipalAndFullWithdrawalStopsAccrual() {
        var partial=List.of(credit(0,"100"),debit(37,"60","10"));
        assertThat(at(partial,60).getTotal()).isEqualByComparingTo("55");
        var all=List.of(credit(0,"100"),debit(37,"110","10"));
        assertThat(at(all,120).getTotal()).isZero();
        assertThat(at(all,120).earned()).isEqualByComparingTo("10");
    }
    @Test void roundsEachCycleToCentsAndDoesNotChangePastStatements() {
        var entries=List.of(credit(0,"10.05"),credit(60,"100"));
        assertThat(at(entries,30).getTotal()).isEqualByComparingTo("11.06");
        assertThat(at(entries,60).getTotal()).isEqualByComparingTo("112.17");
        assertThat(at(entries,30).lines()).hasSize(2);
    }
}
