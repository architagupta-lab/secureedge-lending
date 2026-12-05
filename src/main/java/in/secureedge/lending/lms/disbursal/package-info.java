/**
 * LMS disbursal (Blueprint 5.1.1, 11.2): beneficiary re-verified before payout, Idempotency-Key per request,
 * CBS payout through the transactional outbox (idempotent handler), booking to ledger + GL, schedule on full
 * disbursal, LOS application -> DISBURSED. Tranches are supported for booking; pre-EMI interest demand on
 * partially disbursed loans is a Phase 5 item.
 */
@ApplicationModule(displayName = "LMS Disbursal")
package in.secureedge.lending.lms.disbursal;

import org.springframework.modulith.ApplicationModule;
