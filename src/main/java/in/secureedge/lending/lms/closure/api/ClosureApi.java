package in.secureedge.lending.lms.closure.api;

import java.time.LocalDate;

public interface ClosureApi {

    /** Closes a fully-paid loan (reason NORMAL / FORECLOSED). Idempotent. */
    void close(Long loanId, String reason, LocalDate date);
}
