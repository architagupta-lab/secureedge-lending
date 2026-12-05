/**
 * LMS loan account (Blueprint 5, 7.1 lms/loanaccount): account created from the LOS handoff, immutable
 * ledger (every rupee is an entry; balances are derived, never updated), versioned repayment schedule,
 * instalment dues, daily interest accrual and DPD. Schedule and accrual live here for now (Blueprint lists
 * lms/schedule and lms/accrual separately); they only use this module's tables, so they can be split out.
 */
@ApplicationModule(displayName = "LMS Loan Account")
package in.secureedge.lending.lms.loanaccount;

import org.springframework.modulith.ApplicationModule;
