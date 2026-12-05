package in.secureedge.lending.platform.communication.api;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A promise to pay captured by the voice bot or the WhatsApp bot; collections records it on the case. */
public record PromiseToPayCaptured(Long loanId, LocalDate ptpDate, BigDecimal amount, String channel, Long callId) {
}
