package in.secureedge.lending.platform.workflow.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.workflow.model.Task;
import in.secureedge.lending.platform.workflow.service.TaskQueueService;
import in.secureedge.lending.platform.workflow.service.WorkflowService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Work inbox (Blueprint 9.1 /tasks/my) and the role task queue with claim / release / reassign (task 37). */
@RestController
@RequestMapping("/api/v1/tasks")
@RequiredArgsConstructor
class TaskController {

    private final WorkflowService workflow;
    private final TaskQueueService queue;

    record TaskView(Long id, String entityType, Long entityId, String reference, String stage, String assignedRole,
            String assignedBranchType, Instant dueAt, boolean overdue, String remarks, Instant createdAt, Long assignedUser,
            Instant claimedAt, boolean claimedByMe) {
    }

    record ReassignRequest(@NotNull Long userId, @NotBlank @Size(min = 5, max = 300) String reason) {
    }

    @Operation(summary = "My inbox: open tasks of my roles that nobody else has claimed")
    @GetMapping("/my")
    ApiResponse<List<TaskView>> my() {
        var user = CurrentUser.required();
        return ApiResponse.ok(workflow.myQueue(user).stream().map(t -> view(t, user.userId())).toList());
    }

    @Operation(summary = "Task queue of a role (assigned = ALL | UNASSIGNED | MINE)")
    @GetMapping("/queue")
    ApiResponse<List<TaskView>> queue(@RequestParam String role, @RequestParam(required = false) String assigned) {
        var user = CurrentUser.required();
        return ApiResponse.ok(queue.queue(user, role, assigned).stream().map(t -> view(t, user.userId())).toList());
    }

    @Operation(summary = "Claim a task from the queue (atomic: one person wins)")
    @PostMapping("/{id}/claim")
    ApiResponse<TaskView> claim(@PathVariable Long id) {
        var user = CurrentUser.required();
        return ApiResponse.ok(view(queue.claim(user, id), user.userId()));
    }

    @Operation(summary = "Put a claimed task back in the queue (assignee, or a supervisor)")
    @PostMapping("/{id}/release")
    ApiResponse<TaskView> release(@PathVariable Long id) {
        var user = CurrentUser.required();
        return ApiResponse.ok(view(queue.release(user, id), user.userId()));
    }

    @Operation(summary = "Supervisor reassigns a task to another user holding its role")
    @PostMapping("/{id}/reassign")
    @PreAuthorize("hasAuthority('TASK:REASSIGN')")
    ApiResponse<TaskView> reassign(@PathVariable Long id, @Valid @RequestBody ReassignRequest r) {
        var user = CurrentUser.required();
        return ApiResponse.ok(view(queue.reassign(user, id, r.userId(), r.reason()), user.userId()));
    }

    private static TaskView view(Task t, Long me) {
        Instant now = Instant.now();
        return new TaskView(t.getId(), t.getEntityType(), t.getEntityId(), t.getReference(), t.getStage(), t.getAssignedRole(),
                t.getAssignedBranchType(), t.getDueAt(), t.getDueAt() != null && t.getDueAt().isBefore(now), t.getRemarks(),
                t.getCreatedAt(), t.getAssignedUser(), t.getClaimedAt(), me != null && me.equals(t.getAssignedUser()));
    }
}
