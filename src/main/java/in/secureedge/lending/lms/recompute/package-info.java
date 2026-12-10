/**
 * LMS backdated recompute (Phase 3 task 35). A receipt posted with a past value date, or an approved receipt reversal,
 * changes what the nightly jobs would have computed on the days since. This module re-derives that history from
 * value-dated ledger facts: DPD history rows, interest accrual rows, late-payment charges that would not have been levied,
 * and the borrower's current asset classification. Ledger, receipts and frozen report snapshots are never rewritten.
 * Loans whose schedule changed since the date, and dates beyond the look-back limit, are recorded as UNSUPPORTED for manual handling.
 */
@ApplicationModule(displayName = "LMS Backdated Recompute")
package in.secureedge.lending.lms.recompute;

import org.springframework.modulith.ApplicationModule;
