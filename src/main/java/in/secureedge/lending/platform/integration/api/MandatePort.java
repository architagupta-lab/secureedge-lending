package in.secureedge.lending.platform.integration.api;

import java.math.BigDecimal;

/** e-NACH (NPCI via sponsor bank) / UPI AutoPay mandate registration (Blueprint 11). */
public interface MandatePort {

    /** Account number is unmasked here - never log the request object. */
    Registration register(String type, String accountNumber, String ifsc, String holderName, BigDecimal maxAmount,
            String referenceId);

    /** Cancels a mandate at loan closure (Blueprint 5.1.7). @return provider reference */
    String cancel(String umrn, String referenceId);

    /** status ACTIVE, PENDING (customer authorisation outstanding) or REJECTED. */
    record Registration(String status, String umrn, String message, Long apiLogId) {
    }
}
