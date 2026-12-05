package in.secureedge.lending.platform.ai.controller;

import com.fasterxml.jackson.databind.JsonNode;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.ai.service.AiAdminService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** AI switches, kill switch, monitoring (admin) and human feedback on AI results (any user who saw one). */
@Tag(name = "AI")
@RestController
@RequiredArgsConstructor
class AiController {

    private final AiAdminService ai;

    record ChangeRequest(@NotNull @Valid AiAdminService.SwitchChange change, @NotBlank @Size(min = 10, max = 300) String reason) {
    }

    record KillRequest(boolean on, @NotBlank String reason) {
    }

    record Feedback(@NotBlank @Pattern(regexp = "ACCEPTED|EDITED|REJECTED") String action, JsonNode correctedValue,
            @Size(max = 500) String reason) {
    }

    @GetMapping("/api/v1/admin/ai/features")
    @PreAuthorize("hasAuthority('AI_CONFIG:VIEW')")
    ApiResponse<List<Map<String, Object>>> features() {
        return ApiResponse.ok(ai.features());
    }

    @Operation(summary = "Request an AI switch change (maker); takes effect when another admin approves")
    @PostMapping("/api/v1/admin/ai/features/{code}/changes")
    @PreAuthorize("hasAuthority('AI_CONFIG:UPDATE')")
    ApiResponse<Map<String, Object>> request(@PathVariable String code, @Valid @RequestBody ChangeRequest r) {
        return ApiResponse.ok(ai.requestChange(feature(code), r.change(), r.reason(), CurrentUser.required()));
    }

    @GetMapping("/api/v1/admin/ai/changes")
    @PreAuthorize("hasAuthority('AI_CONFIG:VIEW')")
    ApiResponse<List<Map<String, Object>>> pending() {
        return ApiResponse.ok(ai.pendingChanges());
    }

    @PostMapping("/api/v1/admin/ai/changes/{id}/approve")
    @PreAuthorize("hasAuthority('AI_CONFIG:UPDATE')")
    ApiResponse<List<Map<String, Object>>> approve(@PathVariable Long id) {
        ai.approveChange(id, CurrentUser.required());
        return ApiResponse.ok(ai.pendingChanges());
    }

    @Operation(summary = "Global AI kill switch - all AI OFF instantly (audited, ops alerted)")
    @PostMapping("/api/v1/admin/ai/kill-switch")
    @PreAuthorize("hasAuthority('AI_CONFIG:UPDATE')")
    ApiResponse<Map<String, Object>> kill(@Valid @RequestBody KillRequest r) {
        return ApiResponse.ok(ai.killSwitch(r.on(), r.reason(), CurrentUser.required()));
    }

    @GetMapping("/api/v1/admin/ai/monitoring")
    @PreAuthorize("hasAuthority('AI_CONFIG:VIEW')")
    ApiResponse<Map<String, Object>> monitoring() {
        return ApiResponse.ok(ai.monitoring());
    }

    @Operation(summary = "AI results recorded for a record (e.g. LOS_APPLICATION / id) with model and prompt versions")
    @GetMapping("/api/v1/ai/inferences")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<List<Map<String, Object>>> inferences(@RequestParam String entityType, @RequestParam Long entityId) {
        return ApiResponse.ok(ai.inferences(entityType, entityId));
    }

    @Operation(summary = "Human accept / edit / reject of an AI result (Blueprint 16.7 ai_feedback)")
    @PostMapping("/api/v1/ai/inferences/{id}/feedback")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<Map<String, Object>> feedback(@PathVariable Long id, @Valid @RequestBody Feedback f) {
        ai.feedback(id, f.action(), f.correctedValue(), f.reason(), CurrentUser.required());
        return ApiResponse.ok(Map.of("recorded", true));
    }

    private static AiFeature feature(String code) {
        try {
            return AiFeature.valueOf(code);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("AI-101", "Unknown AI feature " + code);
        }
    }
}
