package in.secureedge.lending.platform.workflow.service;

import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.masters.api.BranchDto;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import in.secureedge.lending.platform.workflow.api.DelegationApi;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import in.secureedge.lending.platform.workflow.model.DelegationRule;
import in.secureedge.lending.platform.workflow.repository.DelegationRuleRepository;
import in.secureedge.lending.platform.workflow.model.Task;
import in.secureedge.lending.platform.workflow.repository.TaskRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Delegation of powers and the work queue. */
@Service
@RequiredArgsConstructor
public class WorkflowService implements DelegationApi, TaskApi {

    private static final Duration DEFAULT_SLA = Duration.ofDays(2);

    private final DelegationRuleRepository matrix;
    private final TaskRepository tasks;
    private final MastersApi masters;
    private final DataScopeService dataScope;

    @Override
    @Transactional(readOnly = true)
    public Optional<Authority> authorityOf(UserContext user, String productCode) {
        String branchType = masters.findBranch(user.branchId()).map(BranchDto::type).orElse(null);
        return matrix.findForProduct(productCode).stream()
                .filter(r -> user.hasRole(r.getRoleCode()) && r.getBranchType().equals(branchType))
                .max(Comparator.comparingInt(DelegationRule::getRank))
                .map(WorkflowService::toAuthority);
    }

    @Override
    @Transactional(readOnly = true)
    public void assertCanApprove(UserContext user, String productCode, BigDecimal amount, int deviationLevel) {
        Authority a = authorityOf(user, productCode).orElseThrow(() -> new AccessDeniedBusinessException("WF-101",
                "You have no sanctioning powers for this product"));
        if (!a.covers(amount, deviationLevel)) {
            throw new AccessDeniedBusinessException("WF-101", "Beyond your delegation (up to " + a.maxAmount().toPlainString()
                    + ", deviation level L" + a.maxDeviationLevel() + "). Recommend it to a higher authority.");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Authority requiredAuthority(String productCode, BigDecimal amount, int deviationLevel) {
        return matrix.findForProduct(productCode).stream()
                .filter(r -> r.getMaxAmount().compareTo(amount) >= 0 && r.getMaxDeviationLevel() >= deviationLevel)
                .min(Comparator.comparingInt(DelegationRule::getRank))
                .map(WorkflowService::toAuthority)
                .orElseThrow(() -> new BusinessException("WF-102",
                        "No authority in the delegation matrix can approve this amount / deviation level",
                        HttpStatus.UNPROCESSABLE_ENTITY));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void open(String entityType, Long entityId, String reference, String stage, String role, String branchType,
            Long branchId, String remarks) {
        Instant now = Instant.now();
        tasks.findByEntityTypeAndEntityIdAndStatus(entityType, entityId, "OPEN")
                .forEach(t -> t.close("SUPERSEDED", null, now));
        tasks.save(new Task(entityType, entityId, reference, stage, role, branchType, branchId, now.plus(DEFAULT_SLA),
                remarks));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void close(String entityType, Long entityId, String action, Long userId) {
        Instant now = Instant.now();
        tasks.findByEntityTypeAndEntityIdAndStatus(entityType, entityId, "OPEN").forEach(t -> t.close(action, userId, now));
    }

    /** GET /tasks/my: open tasks for the user's roles, at their approver level, inside their data scope, not claimed by someone else. */
    @Transactional(readOnly = true)
    public List<Task> myQueue(UserContext user) {
        String branchType = masters.findBranch(user.branchId()).map(BranchDto::type).orElse("BRANCH");
        Optional<Set<Long>> scope = dataScope.accessibleBranchIds(user);
        return tasks.findQueue(user.roles(), branchType, scope.isEmpty(), scope.orElse(Set.of(-1L))).stream()
                .filter(t -> t.getAssignedUser() == null || t.getAssignedUser().equals(user.userId())).toList();
    }

    private static Authority toAuthority(DelegationRule r) {
        return new Authority(r.getRoleCode(), r.getBranchType(), r.getMaxAmount(), r.getMaxDeviationLevel(), r.getRank());
    }
}
