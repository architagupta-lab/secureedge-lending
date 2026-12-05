package in.secureedge.lending.platform.accounting.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface AccountingApi {

    /**
     * Posts a balanced journal. {@code account} is a logical account (LOAN_PRINCIPAL, DISBURSAL_PAYABLE,
     * FEE_INCOME, GST_PAYABLE, INTEREST_RECEIVABLE, INTEREST_INCOME, COLLECTION_CLEARING, EXCESS_PAYABLE ...).
     * Throws when debits != credits or an account has no GL mapping.
     */
    void post(String txnRef, Long branchId, LocalDate valueDate, List<Line> lines);

    record Line(String account, String drCr, BigDecimal amount) {
        public static Line dr(String account, BigDecimal amount) {
            return new Line(account, "DR", amount);
        }

        public static Line cr(String account, BigDecimal amount) {
            return new Line(account, "CR", amount);
        }
    }
}
