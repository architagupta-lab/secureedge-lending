package in.secureedge.lending.platform.masters.service;

import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.masters.api.BranchDto;
import in.secureedge.lending.platform.masters.api.MasterItemDto;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.masters.model.Branch;
import in.secureedge.lending.platform.masters.repository.BranchRepository;
import in.secureedge.lending.platform.masters.repository.LookupRepository;
import in.secureedge.lending.platform.masters.repository.ReasonCodeRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Master data queries. Dropdown types for GET /api/v1/masters/{type}:
 * {@code branches}, {@code reason-<TYPE>} (e.g. reason-CANCELLATION) and any mst_lookup type
 * (e.g. LOAN_PURPOSE, EMPLOYMENT_TYPE).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MastersService implements MastersApi {

    private static final String REASON_PREFIX = "reason-";

    private final BranchRepository branches;
    private final ReasonCodeRepository reasonCodes;
    private final LookupRepository lookups;
    private final in.secureedge.lending.platform.masters.repository.PincodeRepository pincodes;
    private final in.secureedge.lending.platform.masters.repository.BankIfscRepository ifscs;

    /** MASTER (default): an IFSC must be in the IFSC master; FORMAT: format only, until the RBI file is loaded. */
    @org.springframework.beans.factory.annotation.Value("${secureedge.masters.ifsc-validation:MASTER}")
    private String ifscValidation = "MASTER";

    private static final java.util.regex.Pattern IFSC = java.util.regex.Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");

    @Override
    public Optional<BranchDto> findBranch(Long id) {
        return branches.findById(id).map(MastersService::toDto);
    }

    @Override
    public Optional<BranchDto> findBranchByCode(String code) {
        return branches.findByCodeAndActiveTrue(code).map(MastersService::toDto);
    }

    @Override
    public Set<Long> branchSubtree(Long branchId) {
        return new HashSet<>(branches.findSubtreeIds(branchId));
    }

    @Override
    public boolean isActiveReasonCode(String type, String code) {
        return reasonCodes.existsByTypeAndCodeAndActiveTrue(type, code);
    }

    @Override
    public boolean isActiveLookup(String type, String code) {
        return lookups.existsByTypeAndCodeAndActiveTrue(type, code);
    }

    @Override
    public List<MasterItemDto> list(String type) {
        if ("branches".equalsIgnoreCase(type)) {
            return branches.findByActiveTrueOrderByCode().stream()
                    .map(b -> new MasterItemDto(b.getId(), b.getCode(), b.getName()))
                    .toList();
        }
        if (type.startsWith(REASON_PREFIX)) {
            return reasonCodes.findByTypeAndActiveTrueOrderBySortOrder(
                            type.substring(REASON_PREFIX.length()).toUpperCase(Locale.ROOT)).stream()
                    .map(r -> new MasterItemDto(null, r.getCode(), r.getDescription()))
                    .toList();
        }
        List<MasterItemDto> items = lookups.findByTypeAndActiveTrueOrderBySortOrder(type.toUpperCase(Locale.ROOT))
                .stream().map(l -> new MasterItemDto(null, l.getCode(), l.getDescription())).toList();
        if (items.isEmpty()) {
            throw new NotFoundException("MST-404", "Unknown master type: " + type);
        }
        return items;
    }

    @Override
    public Optional<in.secureedge.lending.platform.masters.api.PincodeDto> findPincode(String pincode) {
        return pincode == null ? Optional.empty() : pincodes.findByPincode(pincode.trim()).map(GeoMasterService::toDto);
    }

    @Override
    public Optional<in.secureedge.lending.platform.masters.api.IfscDto> findIfsc(String ifsc) {
        return ifsc == null ? Optional.empty()
                : ifscs.findByIfsc(ifsc.trim().toUpperCase(Locale.ROOT)).map(IfscAdminService::toDto);
    }

    @Override
    public String requireValidIfsc(String ifsc) {
        String code = ifsc == null ? "" : ifsc.trim().toUpperCase(Locale.ROOT);
        if (!IFSC.matcher(code).matches()) {
            throw new in.secureedge.lending.platform.common.exception.BusinessException("IFSC-101",
                    "Invalid IFSC format (4 letters, 0, 6 letters/digits)");
        }
        if ("FORMAT".equalsIgnoreCase(ifscValidation)) {
            return code;
        }
        if (!ifscs.findByIfsc(code).map(i -> i.isActive()).orElse(false)) {
            throw new in.secureedge.lending.platform.common.exception.BusinessException("IFSC-103",
                    "IFSC " + code + " is not in the IFSC master (or is inactive) - check the code with the customer");
        }
        return code;
    }

    private static BranchDto toDto(Branch b) {
        return new BranchDto(b.getId(), b.getCode(), b.getName(), b.getIfsc(), b.getType(), b.getParentId(), b.isActive());
    }
}
