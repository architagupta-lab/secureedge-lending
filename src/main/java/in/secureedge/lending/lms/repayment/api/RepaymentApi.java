package in.secureedge.lending.lms.repayment.api;

import in.secureedge.lending.platform.common.security.UserContext;
import java.math.BigDecimal;
import java.time.LocalDate;

public interface RepaymentApi {

    /** Posts a receipt with the standard appropriation; what is left over is held as EXCESS. */
    PostedReceipt receive(Long loanId, BigDecimal amount, String mode, LocalDate valueDate, String externalRef,
            String idempotencyKey, UserContext user);

    record PostedReceipt(Long receiptId, String receiptNo, boolean replay, BigDecimal toExcess) {
    }
}
