package in.secureedge.lending.los.documents.controller;

import in.secureedge.lending.los.documents.service.ChecklistAdminService;
import in.secureedge.lending.los.documents.service.ChecklistAdminService.ItemInput;
import in.secureedge.lending.los.documents.service.ChecklistAdminService.ProductChecklist;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Document checklist per product (Blueprint 9.1): /api/v1/admin/products/{id}/checklist. Writes are maker-checker: they return 202
 * with a PENDING change request that another admin approves under /api/v1/admin/config-changes.
 */
@RestController
@RequestMapping("/api/v1/admin/products/{id}/checklist")
@RequiredArgsConstructor
class ChecklistAdminController {

    private final ChecklistAdminService checklist;

    record ItemRequest(@NotNull Boolean mandatory, @NotNull Integer sortOrder, @NotBlank @Size(min = 5, max = 300) String reason) {
        ItemInput toInput() {
            return new ItemInput(mandatory, sortOrder);
        }
    }

    /** The product's own rows and the all-product defaults they add to or override. */
    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:VIEW')")
    ApiResponse<ProductChecklist> get(@PathVariable Long id) {
        return ApiResponse.ok(checklist.get(id));
    }

    /**
     * Adds the document for this applicant role, or changes (and re-activates) it. With {@code ?employmentType=}
     * (SALARIED, SELF_EMPLOYED, ...) the row applies only to applicants of that type and overrides the general row.
     */
    @PutMapping("/{applicantRole}/{docType}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:UPDATE')")
    ApiResponse<ConfigChangeDto> upsert(@PathVariable Long id, @PathVariable String applicantRole, @PathVariable String docType,
            @RequestParam(required = false) String employmentType, @Valid @RequestBody ItemRequest r) {
        return ApiResponse.ok(checklist.requestUpsert(id, applicantRole, docType, employmentType, r.toInput(), r.reason(),
                CurrentUser.required()));
    }

    /** Deactivates the product's row (the default for that role and document, if any, applies again). */
    @DeleteMapping("/{applicantRole}/{docType}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:UPDATE')")
    ApiResponse<ConfigChangeDto> deactivate(@PathVariable Long id, @PathVariable String applicantRole, @PathVariable String docType,
            @RequestParam(required = false) String employmentType, @RequestParam String reason) {
        return ApiResponse.ok(checklist.requestDeactivate(id, applicantRole, docType, employmentType, reason,
                CurrentUser.required()));
    }
}
