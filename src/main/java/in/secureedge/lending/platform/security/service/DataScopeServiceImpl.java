package in.secureedge.lending.platform.security.service;

import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class DataScopeServiceImpl implements DataScopeService {

    private final MastersApi masters;

    @Override
    public Optional<Set<Long>> accessibleBranchIds(UserContext user) {
        if (user.hasPermission(ALL_BRANCHES)) {
            return Optional.empty();
        }
        if (user.branchId() == null) {
            return Optional.of(Set.of());
        }
        return Optional.of(masters.branchSubtree(user.branchId()));
    }

    @Override
    public boolean canAccessBranch(UserContext user, Long branchId) {
        return accessibleBranchIds(user).map(ids -> ids.contains(branchId)).orElse(true);
    }

    @Override
    public void assertBranchAccess(UserContext user, Long branchId) {
        if (!canAccessBranch(user, branchId)) {
            throw new AccessDeniedBusinessException("SEC-403", "This branch is outside your data scope");
        }
    }
}
