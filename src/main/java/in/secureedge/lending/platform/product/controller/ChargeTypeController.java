package in.secureedge.lending.platform.product.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.product.api.ProductApi.ChargeTypeDto;
import in.secureedge.lending.platform.product.service.ChargeTypeAdminService;
import in.secureedge.lending.platform.product.service.ChargeTypeAdminService.ChargeTypeInput;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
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

/** Task 32: charge master (maker-checker through /admin/config-changes) and a product's schedule of charges. */
@Tag(name = "Admin - Charge master")
@RestController
@RequiredArgsConstructor
class ChargeTypeController {

    private final ChargeTypeAdminService service;

    record ChargeTypeRequest(@NotBlank @Size(max = 100) String name, @Size(max = 300) String description,
            @NotBlank String levyPoint, String documentType, @Min(0) @Max(99) Integer freePerYear, Boolean manualAllowed,
            Boolean gstDefault, @NotBlank @Size(min = 5, max = 300) String reason) {
    }

    @Operation(summary = "Charge master: every charge the bank levies, when it is levied, GST, free document copies")
    @GetMapping("/api/v1/admin/charge-types")
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:VIEW')")
    ApiResponse<List<ChargeTypeDto>> list() {
        return ApiResponse.ok(service.list());
    }

    @GetMapping("/api/v1/admin/charge-types/{code}")
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:VIEW')")
    ApiResponse<ChargeTypeDto> get(@PathVariable String code) {
        return ApiResponse.ok(service.get(code));
    }

    @Operation(summary = "Add or change a charge type (maker) - PENDING until another admin approves it in /admin/config-changes")
    @PutMapping("/api/v1/admin/charge-types/{code}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:UPDATE')")
    ApiResponse<ConfigChangeDto> upsert(@PathVariable String code, @Valid @RequestBody ChargeTypeRequest r) {
        return ApiResponse.ok(service.requestUpsert(code, new ChargeTypeInput(r.name(), r.description(), r.levyPoint(),
                r.documentType(), r.freePerYear(), r.manualAllowed(), r.gstDefault()), r.reason(), CurrentUser.required()));
    }

    @Operation(summary = "Deactivate a charge type (maker) - PENDING until another admin approves it")
    @DeleteMapping("/api/v1/admin/charge-types/{code}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:UPDATE')")
    ApiResponse<ConfigChangeDto> deactivate(@PathVariable String code, @RequestParam String reason) {
        return ApiResponse.ok(service.requestDeactivate(code, reason, CurrentUser.required()));
    }

    @Operation(summary = "Schedule of charges of a product (all its active charges with amounts)")
    @GetMapping("/api/v1/products/{productCode}/schedule-of-charges")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<Map<String, Object>> schedule(@PathVariable String productCode) {
        return ApiResponse.ok(service.scheduleOfCharges(productCode));
    }
}
