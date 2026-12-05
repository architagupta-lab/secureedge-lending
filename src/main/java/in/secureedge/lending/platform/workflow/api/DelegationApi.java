package in.secureedge.lending.platform.workflow.api;

import in.secureedge.lending.platform.common.security.UserContext;
import java.math.BigDecimal;
import java.util.Optional;

/** Delegation of powers (Blueprint 10.9). */
public interface DelegationApi {

    /** The user's highest authority for this product (from their roles and their branch's level). */
    Optional<Authority> authorityOf(UserContext user, String productCode);

    /** Throws WF-101 (403) when amount or deviation level exceeds the user's delegation. */
    void assertCanApprove(UserContext user, String productCode, BigDecimal amount, int deviationLevel);

    /**
     * The lowest authority that may approve this case: role + approver branch level. Used to route the
     * task. Throws WF-102 when nobody in the matrix can approve it.
     */
    Authority requiredAuthority(String productCode, BigDecimal amount, int deviationLevel);

    /** @param branchType BRANCH, RO or HO - the approver's own branch level */
    record Authority(String roleCode, String branchType, BigDecimal maxAmount, int maxDeviationLevel, int rank) {
        public boolean covers(BigDecimal amount, int level) {
            return maxAmount.compareTo(amount) >= 0 && maxDeviationLevel >= level;
        }
    }
}
