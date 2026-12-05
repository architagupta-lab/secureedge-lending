package in.secureedge.lending.los.application.model;

import in.secureedge.lending.los.application.enums.ApplicationStatus;

import static in.secureedge.lending.los.application.enums.ApplicationStatus.*;

import in.secureedge.lending.platform.common.exception.BusinessException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The only way to change an application's status (Blueprint 4.3). Every transition is checked
 * against the table below and written to los_status_history with user, time and stage duration.
 * To add a transition: update this table, the Blueprint table 4.3 and ApplicationStateMachineTest.
 */
public final class ApplicationStateMachine {

    private static final Map<ApplicationStatus, Set<ApplicationStatus>> ALLOWED = new EnumMap<>(ApplicationStatus.class);

    static {
        allow(DRAFT, SUBMITTED);
        allow(SUBMITTED, KYC_PENDING);
        allow(KYC_PENDING, KYC_VERIFIED, REJECTED);
        allow(KYC_VERIFIED, DOCS_PENDING);
        allow(DOCS_PENDING, CREDIT_ASSESSMENT);
        allow(CREDIT_ASSESSMENT, UNDERWRITING, REJECTED);
        allow(UNDERWRITING, PENDING_SANCTION, DEVIATION_APPROVAL);
        allow(DEVIATION_APPROVAL, PENDING_SANCTION, REJECTED);
        allow(PENDING_SANCTION, SANCTIONED, REJECTED, QUERY_RAISED);
        allow(QUERY_RAISED, UNDERWRITING, DOCS_PENDING);
        allow(SANCTIONED, CUSTOMER_ACCEPTED, EXPIRED);
        allow(CUSTOMER_ACCEPTED, DOCUMENTATION);
        allow(DOCUMENTATION, PRE_DISBURSAL_CHECK);
        allow(PRE_DISBURSAL_CHECK, READY_FOR_DISBURSAL);
        allow(READY_FOR_DISBURSAL, DISBURSED);
        // "Any non-final -> CANCELLED" (customer / maker cancels, reason mandatory)
        for (ApplicationStatus s : ApplicationStatus.values()) {
            if (!s.isFinal()) {
                allow(s, CANCELLED);
            }
        }
    }

    private ApplicationStateMachine() {
    }

    private static void allow(ApplicationStatus from, ApplicationStatus... to) {
        ALLOWED.computeIfAbsent(from, k -> EnumSet.noneOf(ApplicationStatus.class)).addAll(Set.of(to));
    }

    public static boolean canTransition(ApplicationStatus from, ApplicationStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static Set<ApplicationStatus> nextStatuses(ApplicationStatus from) {
        Set<ApplicationStatus> next = ALLOWED.get(from);
        return next == null ? Set.of() : EnumSet.copyOf(next);
    }

    /**
     * Moves the application to {@code to} and records history.
     *
     * @return the previous status
     */
    public static ApplicationStatus transition(LoanApplication app, ApplicationStatus to, String action, Long userId,
            String remarks, Instant now) {
        ApplicationStatus from = app.getStatus();
        if (!canTransition(from, to)) {
            throw new BusinessException("LOS-120", "Application cannot move from " + from + " to " + to);
        }
        app.applyTransition(to, action, userId, remarks, now);
        return from;
    }
}
