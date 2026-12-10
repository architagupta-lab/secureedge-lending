package in.secureedge.lending.los.documentation.controller;

import in.secureedge.lending.los.documentation.service.LanguagePreferenceService;
import in.secureedge.lending.los.documentation.service.LegalClauseAdminService;
import in.secureedge.lending.los.documentation.service.LegalClauseAdminService.ClauseDto;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Task 36: customer language (Hindi KFS / SMS) and the bank's legal clauses for the agreement and DP note. */
@Tag(name = "LOS - Language and legal text")
@RestController
@RequiredArgsConstructor
class LanguageAndLegalTextController {

    private static final String CLAUSE = "/api/v1/admin/legal-clauses/{documentType}/{language}/{clauseNo}";

    private final LanguagePreferenceService languages;
    private final LegalClauseAdminService legal;

    record LanguageRequest(@NotBlank @Pattern(regexp = "en|hi", message = "en or hi") String language,
            @Size(max = 200) String remarks) {
    }

    record ClauseRequest(@NotBlank @Size(min = 3, max = 150) String title, @NotBlank @Size(min = 20, max = 4000) String body,
            @NotBlank @Size(min = 3, max = 60) String legalRef, @NotBlank @Size(min = 5, max = 300) String reason) {
    }

    @Operation(summary = "Customer's language for documents and SMS (en when never set)")
    @GetMapping("/api/v1/los/applications/{id}/language")
    @PreAuthorize("hasAuthority('LOS_APPLICATION:VIEW') or hasAuthority('LOS_APPLICATION:VIEW_BRANCH')")
    ApiResponse<LanguagePreferenceService.View> language(@PathVariable Long id) {
        return ApiResponse.ok(languages.get(id, CurrentUser.required()));
    }

    @Operation(summary = "Set the customer's language (en / hi) - until KFS acceptance; regenerates an un-accepted KFS")
    @PutMapping("/api/v1/los/applications/{id}/language")
    @PreAuthorize("hasAuthority('LOS_LANGUAGE:SET')")
    ApiResponse<LanguagePreferenceService.View> setLanguage(@PathVariable Long id, @Valid @RequestBody LanguageRequest r) {
        return ApiResponse.ok(languages.set(id, r.language(), r.remarks(), CurrentUser.required()));
    }

    @Operation(summary = "Bank legal clauses printed in the loan agreement / DP note")
    @GetMapping("/api/v1/admin/legal-clauses")
    @PreAuthorize("hasAuthority('ADMIN_LEGAL:VIEW')")
    ApiResponse<List<ClauseDto>> clauses(@RequestParam(required = false) String documentType) {
        return ApiResponse.ok(legal.list(documentType));
    }

    @GetMapping(CLAUSE)
    @PreAuthorize("hasAuthority('ADMIN_LEGAL:VIEW')")
    ApiResponse<ClauseDto> clause(@PathVariable String documentType, @PathVariable String language,
            @PathVariable int clauseNo) {
        return ApiResponse.ok(legal.get(documentType, language, clauseNo));
    }

    @Operation(summary = "Add or reword a clause (maker) - PENDING until another admin approves it in /admin/config-changes")
    @PutMapping(CLAUSE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_LEGAL:UPDATE')")
    ApiResponse<ConfigChangeDto> upsertClause(@PathVariable String documentType, @PathVariable String language,
            @PathVariable int clauseNo, @Valid @RequestBody ClauseRequest r) {
        return ApiResponse.ok(legal.requestUpsert(documentType, language, clauseNo, r.title(), r.body(), r.legalRef(),
                r.reason(), CurrentUser.required()));
    }

    @Operation(summary = "Withdraw a clause from future documents (maker) - PENDING until another admin approves it")
    @DeleteMapping(CLAUSE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_LEGAL:UPDATE')")
    ApiResponse<ConfigChangeDto> withdrawClause(@PathVariable String documentType, @PathVariable String language,
            @PathVariable int clauseNo, @RequestParam String reason) {
        return ApiResponse.ok(legal.requestWithdraw(documentType, language, clauseNo, reason, CurrentUser.required()));
    }
}
