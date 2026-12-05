package in.secureedge.lending.platform.integration.api;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * NACH / UPI AutoPay debit presentation through the sponsor bank (Blueprint 11). Results arrive later as a
 * response file / webhook and are ingested via POST /api/v1/lms/nach/responses.
 */
public interface NachPort {

    /** @return sponsor-bank acknowledgement reference */
    String present(String presentationRef, String umrn, BigDecimal amount, LocalDate settlementDate);
}
