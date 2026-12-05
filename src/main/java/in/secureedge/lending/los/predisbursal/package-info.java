/**
 * LOS stage 8: pre-disbursal check and handoff (Blueprint 4.1 stage 8, 11.2). Operations clears the
 * sanction's pre-disbursal conditions; when every check passes, PRE_DISBURSAL_CHECK -> READY_FOR_DISBURSAL
 * and ApplicationReadyForDisbursalEvent is published for LMS (loan account creation, disbursal).
 */
@ApplicationModule(displayName = "LOS Pre-disbursal")
package in.secureedge.lending.los.predisbursal;

import org.springframework.modulith.ApplicationModule;
