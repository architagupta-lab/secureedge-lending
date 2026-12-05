package in.secureedge.lending.platform.masters.api;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Read access to master data for other modules. */
public interface MastersApi {

    Optional<BranchDto> findBranch(Long id);

    Optional<BranchDto> findBranchByCode(String code);

    /** The branch itself plus every branch below it in the hierarchy (RO -> its branches, HO -> all). */
    Set<Long> branchSubtree(Long branchId);

    boolean isActiveReasonCode(String type, String code);

    boolean isActiveLookup(String type, String code);

    List<MasterItemDto> list(String type);
}
