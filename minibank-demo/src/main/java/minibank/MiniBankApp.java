package minibank;

import java.math.BigDecimal;
import java.time.LocalDate;

import minibank.account.Account;
import minibank.account.DailyInterestJob;
import minibank.account.InMemoryAccountRepository;
import minibank.money.FeeCalculator;
import minibank.money.LoanCalculator;

/** Small command-line entry point so the demo bank can be run and inspected. */
public final class MiniBankApp {

    public static void main(String[] args) {
        InMemoryAccountRepository repository = new InMemoryAccountRepository();
        repository.save(new Account("ACC-1", new BigDecimal("10000.00"), new BigDecimal("4.93")));

        DailyInterestJob job = new DailyInterestJob(repository);
        BigDecimal interest = job.postInterest("ACC-1", LocalDate.of(2024, 2, 29));

        FeeCalculator fees = new FeeCalculator();
        LoanCalculator loans = new LoanCalculator();

        System.out.println("Interest posted on 2024-02-29: " + interest);
        System.out.println("Balance after posting:         " + repository.findById("ACC-1").orElseThrow().balance());
        System.out.println("Overdraft fee at -6.00:        " + fees.overdraftFee(new BigDecimal("-6.00")));
        System.out.println("Wire fee on 2500.00:           " + fees.wireTransferFee(new BigDecimal("2500.00")));
        System.out.println("Monthly payment 20000 @ 7% 60: " + loans.monthlyPayment(new BigDecimal("20000"), new BigDecimal("7"), 60));
    }
}
