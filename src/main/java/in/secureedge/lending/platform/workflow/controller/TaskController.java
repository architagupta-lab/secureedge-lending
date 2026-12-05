package in.secureedge.lending.platform.workflow.controller;

import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.workflow.service.WorkflowService;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Work inbox (Blueprint 9.1 /tasks/my). */
@RestController
@RequestMapping("/api/v1/tasks")
@RequiredArgsConstructor
class TaskController {

    private final WorkflowService workflow;

    record TaskView(Long id, String entityType, Long entityId, String reference, String stage, String assignedRole,
            String assignedBranchType, Instant dueAt, boolean overdue, String remarks, Instant createdAt) {
    }

    @GetMapping("/my")
    ApiResponse<List<TaskView>> my() {
        Instant now = Instant.now();
        return ApiResponse.ok(workflow.myQueue(CurrentUser.required()).stream()
                .map(t -> new TaskView(t.getId(), t.getEntityType(), t.getEntityId(), t.getReference(), t.getStage(),
                        t.getAssignedRole(), t.getAssignedBranchType(), t.getDueAt(),
                        t.getDueAt() != null && t.getDueAt().isBefore(now), t.getRemarks(), t.getCreatedAt()))
                .toList());
    }
}
