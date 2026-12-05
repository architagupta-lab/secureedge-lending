package in.secureedge.lending.platform.communication.controller;

import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import in.secureedge.lending.platform.communication.conversation.ScriptService;
import in.secureedge.lending.platform.communication.journey.JourneyAdminService;
import in.secureedge.lending.platform.communication.journey.JourneyAdminService.StepDef;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Journeys, frequency caps and call scripts (Blueprint 16.4 / 16.5 / 16.7). */
@Tag(name = "Communication admin")
@RestController
@RequiredArgsConstructor
class CommunicationAdminController {

    private static final String BASE = "/api/v1/admin/communication";

    private final JourneyAdminService journeys;
    private final ScriptService scripts;
    private final CommunicationApi communication;

    record CapRequest(@Min(1) @Max(20) int perDay, @Min(1) @Max(50) int perWeek) {
    }

    record ScriptRequest(@NotBlank @Size(max = 40) @Pattern(regexp = "[A-Z0-9_]+") String code,
            @NotBlank @Pattern(regexp = "[a-z]{2}") String language, @NotBlank @Pattern(regexp = "REMINDER|RECOVERY") String purpose,
            @NotBlank @Size(max = 4000) String body) {
    }

    record RejectRequest(@NotBlank @Size(max = 300) String reason) {
    }

    @GetMapping(BASE + "/journeys")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<Map<String, Object>> journeys() {
        return ApiResponse.ok(journeys.journeys());
    }

    @Operation(summary = "Add a journey step (guardrails validated: hours, 90+ DPD, approved templates, grievance officer)")
    @PostMapping(BASE + "/journeys/steps")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<Map<String, Object>> addStep(@RequestBody StepDef def) {
        return ApiResponse.ok(journeys.addStep(def, CurrentUser.required().userId()));
    }

    @Operation(summary = "Change a journey step (null fields unchanged; audited)")
    @PatchMapping(BASE + "/journeys/steps/{id}")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<Map<String, Object>> updateStep(@PathVariable Long id, @RequestBody StepDef def) {
        return ApiResponse.ok(journeys.updateStep(id, def, CurrentUser.required().userId()));
    }

    @PutMapping(BASE + "/frequency-caps/{channel}")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<List<Map<String, Object>>> cap(@PathVariable String channel, @Valid @RequestBody CapRequest r) {
        return ApiResponse.ok(journeys.updateCap(channel, r.perDay(), r.perWeek(), CurrentUser.required().userId()));
    }

    @GetMapping(BASE + "/scripts")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<List<Map<String, Object>>> scripts() {
        return ApiResponse.ok(scripts.scripts());
    }

    @Operation(summary = "Submit a new script version (maker); checked for disclosure, opt-out, grievance and conduct")
    @PostMapping(BASE + "/scripts")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<Map<String, Object>> submit(@Valid @RequestBody ScriptRequest r) {
        return ApiResponse.ok(scripts.submit(r.code(), r.language(), r.purpose(), r.body(), CurrentUser.required().userId()));
    }

    @Operation(summary = "Approve a script version (checker - not the author); the previous version is retired")
    @PostMapping(BASE + "/scripts/{id}/approve")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<Map<String, Object>> approve(@PathVariable Long id) {
        return ApiResponse.ok(scripts.approve(id, CurrentUser.required().userId()));
    }

    @PostMapping(BASE + "/scripts/{id}/reject")
    @PreAuthorize("hasAuthority('COMMUNICATION:CONFIG')")
    ApiResponse<Map<String, Object>> reject(@PathVariable Long id, @Valid @RequestBody RejectRequest r) {
        return ApiResponse.ok(scripts.reject(id, r.reason(), CurrentUser.required().userId()));
    }

    @Operation(summary = "Send due messages now (only those inside their permitted window go out)")
    @PostMapping("/api/v1/communication/dispatch")
    @PreAuthorize("hasAuthority('COMMUNICATION:MANAGE')")
    ApiResponse<Map<String, Integer>> dispatch() {
        return ApiResponse.ok(Map.of("sent", communication.dispatchDue()));
    }
}
