package in.secureedge.lending.platform.security.api;

import in.secureedge.lending.platform.common.security.UserContext;
import java.util.Optional;
import java.util.Set;

/**
 * Branch / region data scope (Blueprint 3). A user sees records of their own branch and every
 * branch below it in the hierarchy; users holding {@link #ALL_BRANCHES} see everything.
 */
public interface DataScopeService {

    String ALL_BRANCHES = "DATA_SCOPE:ALL";

    /** Empty = unrestricted; otherwise the set of branch ids the user may access. */
    Optional<Set<Long>> accessibleBranchIds(UserContext user);

    boolean canAccessBranch(UserContext user, Long branchId);

    /** Throws AccessDeniedBusinessException (SEC-403) when the branch is out of scope. */
    void assertBranchAccess(UserContext user, Long branchId);
}
