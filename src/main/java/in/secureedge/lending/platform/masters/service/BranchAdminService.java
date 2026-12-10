package in.secureedge.lending.platform.masters.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.masters.api.BranchDto;
import in.secureedge.lending.platform.masters.model.Branch;
import in.secureedge.lending.platform.masters.repository.BranchRepository;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Maintains the branch hierarchy (HO -> RO -> BRANCH). The hierarchy drives data scope, so the
 * parent rules below are strict: a BRANCH sits under an RO or HO, an RO under the HO, the HO has no parent.
 */
@Service
@RequiredArgsConstructor
public class BranchAdminService {

    private static final Map<String, List<String>> ALLOWED_PARENTS = Map.of(
            "HO", List.of(), "RO", List.of("HO"), "BRANCH", List.of("RO", "HO"));

    private final BranchRepository branches;
    private final AuditApi audit;
    private final MastersService masters;

    /** active: null (left out of the request) keeps the branch's current value on update. */
    public record BranchCommand(String code, String name, String ifsc, String type, String parentCode, Boolean active) {
    }

    @Transactional(readOnly = true)
    public List<BranchDto> listAll() {
        return branches.findAllByOrderByTypeAscCodeAsc().stream().map(BranchAdminService::toDto).toList();
    }

    @Transactional
    public BranchDto create(BranchCommand c) {
        if (branches.existsByCode(c.code())) {
            throw new BusinessException("MST-101", "Branch code already exists");
        }
        Branch b = new Branch(c.code(), c.name(), ifsc(c.ifsc()), c.type(), resolveParent(c.type(), c.parentCode()));
        branches.save(b);
        BranchDto dto = toDto(b);
        audit.record("MST_BRANCH", b.getId(), "CREATE", null, dto);
        return dto;
    }

    @Transactional
    public BranchDto update(Long id, BranchCommand c) {
        Branch b = branches.findById(id).orElseThrow(() -> new NotFoundException("MST-404", "Branch not found"));
        if (!b.getCode().equals(c.code()) || !b.getType().equals(c.type())) {
            throw new BusinessException("MST-102", "Branch code and type cannot change");
        }
        Long parentId = resolveParent(c.type(), c.parentCode());
        if (id.equals(parentId)) {
            throw new BusinessException("MST-103", "A branch cannot be its own parent");
        }
        BranchDto before = toDto(b);
        // an unchanged IFSC is kept as is (branches set up before the IFSC master was loaded keep working)
        String ifsc = java.util.Objects.equals(c.ifsc(), b.getIfsc()) ? b.getIfsc() : ifsc(c.ifsc());
        b.update(c.name(), ifsc, parentId, c.active() != null ? c.active() : b.isActive());
        BranchDto after = toDto(b);
        audit.record("MST_BRANCH", b.getId(), "UPDATE", before, after);
        return after;
    }

    /** Task 38: a branch IFSC must be in the IFSC master (customers send money to it). */
    private String ifsc(String code) {
        return code == null || code.isBlank() ? null : masters.requireValidIfsc(code);
    }

    private Long resolveParent(String type, String parentCode) {
        List<String> allowed = ALLOWED_PARENTS.get(type);
        if (allowed.isEmpty()) {
            if (parentCode != null && !parentCode.isBlank()) {
                throw new BusinessException("MST-104", "Head office cannot have a parent");
            }
            return null;
        }
        Branch parent = branches.findByCode(parentCode == null ? "" : parentCode)
                .orElseThrow(() -> new BusinessException("MST-105", "Parent branch not found"));
        if (!allowed.contains(parent.getType())) {
            throw new BusinessException("MST-106", type + " must sit under " + String.join(" or ", allowed));
        }
        return parent.getId();
    }

    private static BranchDto toDto(Branch b) {
        return new BranchDto(b.getId(), b.getCode(), b.getName(), b.getIfsc(), b.getType(), b.getParentId(), b.isActive());
    }
}
