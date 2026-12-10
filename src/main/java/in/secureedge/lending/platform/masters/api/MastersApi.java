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

    /** Pincode master entry (task 38), active or not. */
    Optional<PincodeDto> findPincode(String pincode);

    /** IFSC directory entry (task 38), active or not. */
    Optional<IfscDto> findIfsc(String ifsc);

    /**
     * Checks an IFSC before money moves to it (penny drop, mandate, disbursal, branch setup): it must be an active entry
     * of the IFSC master. With {@code secureedge.masters.ifsc-validation=FORMAT} (master not loaded yet) only the
     * format is checked. Throws BusinessException IFSC-103 otherwise.
     *
     * @return the upper-cased IFSC
     */
    String requireValidIfsc(String ifsc);
}
