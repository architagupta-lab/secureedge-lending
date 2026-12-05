/**
 * LMS repayment (Blueprint 5.1.2-5.1.3, 5.3): receipts from any channel with Idempotency-Key and unique
 * external reference, appropriation (charges -> overdue interest -> overdue principal -> current interest ->
 * current principal -> excess), ledger + GL. NACH presentation/response, UPI webhooks and reversal
 * (maker-checker) are the next increments.
 */
@ApplicationModule(displayName = "LMS Repayment")
package in.secureedge.lending.lms.repayment;

import org.springframework.modulith.ApplicationModule;
