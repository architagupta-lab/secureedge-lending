package in.secureedge.lending.platform.workflow.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.masters.api.BranchDto;
import in.secureedge.lending.platform.security.api.DataScopeService;
import in.secureedge.lending.platform.workflow.model.Task;
import in.secureedge.lending.platform.workflow.repository.TaskRepository;
import in.secureedge.lending.platform.workflow.repository.TaskUserJdbcRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Role task queue (Phase 3 task 37): GET /tasks/queue?role=, claim / release / reassign. A task is worked from the
 * queue of its role; claiming it takes it off everyone else's /tasks/my. Claims are atomic, so two people clicking at
 * once cannot both get the task. The domain action (approve, release the case...) is still done through the domain API
 * and closes the task; the queue only decides who is on it.
 */
@Service
@RequiredArgsConstructor
public class TaskQueueService {

    private static final String AUDIT = "WF_TASK";

    private final TaskRepository tasks;
    private final TaskUserJdbcRepository users;
    private final MastersApi masters;
    private final DataScopeService dataScope;
    private final AuditApi audit;

    /** Filter values: ALL (default), UNASSIGNED, MINE. A role the user does not hold needs TASK:VIEW_ALL. */
    @Transactional(readOnly = true)
    public List<Task> queue(UserContext user, String role, String assigned) {
        boolean supervisor = user.hasPermission("TASK:VIEW_ALL");
        if (role == null || role.isBlank()) {
            throw new BusinessException("TSK-100", "role is required (one of your roles" + (supervisor ? " or any role" : "") + ")");
        }
        if (!user.hasRole(role) && !supervisor) {
            throw new AccessDeniedBusinessException("TSK-101", "You do not hold role " + role + " and cannot view its queue");
        }
        Optional<Set<Long>> scope = dataScope.accessibleBranchIds(user);
        List<Task> found;
        if (user.hasRole(role) && !supervisor) {
            String branchType = branchType(user.branchId());
            found = tasks.findQueue(Set.of(role), branchType, scope.isEmpty(), scope.orElse(Set.of(-1L)));
        } else {
            found = tasks.findRoleQueue(role, scope.isEmpty(), scope.orElse(Set.of(-1L)));
        }
        String f = assigned == null ? "ALL" : assigned.toUpperCase();
        return switch (f) {
            case "ALL" -> found;
            case "UNASSIGNED" -> found.stream().filter(t -> t.getAssignedUser() == null).toList();
            case "MINE" -> found.stream().filter(t -> user.userId().equals(t.getAssignedUser())).toList();
            default -> throw new BusinessException("TSK-100", "assigned must be ALL, UNASSIGNED or MINE");
        };
    }

    @Transactional
    public Task claim(UserContext user, Long taskId) {
        Task t = open(taskId);
        if (!canWork(user, t)) {
            throw new NotFoundException("TSK-404", "Task not found");
        }
        if (user.userId().equals(t.getAssignedUser())) {
            return t; // already yours: idempotent
        }
        if (tasks.claim(taskId, user.userId(), Instant.now()) == 0) {
            throw new BusinessException("TSK-103", "This task was just taken by someone else", HttpStatus.CONFLICT);
        }
        audit.record(AUDIT, taskId, "CLAIMED", Map.of("assignedUser", String.valueOf(t.getAssignedUser())),
                Map.of("assignedUser", user.userId(), "stage", t.getStage(), "reference", String.valueOf(t.getReference())));
        return tasks.findById(taskId).orElseThrow();
    }

    /** The assignee puts it back in the queue; a supervisor (TASK:REASSIGN) can release anyone's. */
    @Transactional
    public Task release(UserContext user, Long taskId) {
        Task t = open(taskId);
        boolean mine = user.userId().equals(t.getAssignedUser());
        boolean supervisor = user.hasPermission("TASK:REASSIGN") && dataScope.canAccessBranch(user, t.getBranchId());
        if (t.getAssignedUser() == null) {
            return t;
        }
        if (!mine && !supervisor) {
            throw new AccessDeniedBusinessException("TSK-105", "Only the person working on this task, or a supervisor, can release it");
        }
        int n = mine ? tasks.release(taskId, user.userId()) : tasks.assign(taskId, null, Instant.now());
        if (n == 0) {
            throw new BusinessException("TSK-104", "The task changed while you were releasing it - reload and retry", HttpStatus.CONFLICT);
        }
        audit.record(AUDIT, taskId, "RELEASED", Map.of("assignedUser", t.getAssignedUser()), Map.of("releasedBy", user.userId()));
        return tasks.findById(taskId).orElseThrow();
    }

    /** Supervisor moves the task to another active user who holds its role and covers its branch. */
    @Transactional
    public Task reassign(UserContext user, Long taskId, Long targetUserId, String reason) {
        Task t = open(taskId);
        dataScope.assertBranchAccess(user, t.getBranchId());
        var target = users.find(targetUserId).orElseThrow(() -> new BusinessException("TSK-106", "Unknown user " + targetUserId));
        if (!target.active() || !target.roles().contains(t.getAssignedRole())) {
            throw new BusinessException("TSK-106", "User " + target.username() + " is not active or does not hold role "
                    + t.getAssignedRole());
        }
        if (!masters.branchSubtree(target.branchId()).contains(t.getBranchId())) {
            throw new BusinessException("TSK-106", "User " + target.username() + " does not cover the branch of this task");
        }
        String level = t.getAssignedBranchType();
        if (level != null && !level.equals(branchType(target.branchId()))) {
            throw new BusinessException("TSK-106", "User " + target.username() + " is not at the required approver level " + level);
        }
        if (tasks.assign(taskId, targetUserId, Instant.now()) == 0) {
            throw new BusinessException("TSK-104", "The task was closed while you were reassigning it", HttpStatus.CONFLICT);
        }
        audit.record(AUDIT, taskId, "REASSIGNED", Map.of("assignedUser", String.valueOf(t.getAssignedUser())),
                Map.of("assignedUser", targetUserId, "by", user.userId(), "reason", reason));
        return tasks.findById(taskId).orElseThrow();
    }

    private Task open(Long taskId) {
        Task t = tasks.findById(taskId).orElseThrow(() -> new NotFoundException("TSK-404", "Task not found"));
        if (!"OPEN".equals(t.getStatus())) {
            throw new BusinessException("TSK-102", "Task is already " + t.getStatus());
        }
        return t;
    }

    /** Holds the task's role, is at its approver level and has its branch in scope. */
    private boolean canWork(UserContext user, Task t) {
        return user.hasRole(t.getAssignedRole())
                && (t.getAssignedBranchType() == null || t.getAssignedBranchType().equals(branchType(user.branchId())))
                && dataScope.canAccessBranch(user, t.getBranchId());
    }

    private String branchType(Long branchId) {
        return masters.findBranch(branchId).map(BranchDto::type).orElse("BRANCH");
    }
}
