/**
 * Accounting (Blueprint 7.1 platform/accounting, 5.4): every financial transaction posts a balanced
 * journal (sum of debits = sum of credits) to acc_gl_entry using logical accounts mapped to the bank's
 * GL codes in acc_gl_code (configuration, not code). Sending to CBS is the EOD GlPostingJob.
 */
@ApplicationModule(displayName = "Accounting")
package in.secureedge.lending.platform.accounting;

import org.springframework.modulith.ApplicationModule;
