package in.secureedge.lending.platform.product.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.product.repository.ProductChargeAdminJdbcRepository.Charge;
import in.secureedge.lending.platform.product.service.ProductChargeAdminService;
import in.secureedge.lending.platform.product.service.ProductChargeAdminService.ChargeInput;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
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
 * Product charges (Blueprint 9.1): /api/v1/admin/products/{id}/charges. Writes are maker-checker: they return 202 with a PENDING
 * change request that another admin approves under /api/v1/admin/config-changes.
 */
@RestController
@RequestMapping("/api/v1/admin/products/{id}/charges")
@RequiredArgsConstructor
class ProductChargeAdminController {

    private final ProductChargeAdminService charges;

    record ChargeRequest(@NotBlank String calcType, @NotNull BigDecimal value, BigDecimal minAmount, BigDecimal maxAmount,
            Boolean gstApplicable, @NotBlank @Size(min = 5, max = 300) String reason) {
        ChargeInput toInput() {
            return new ChargeInput(calcType, value, minAmount, maxAmount, gstApplicable);
        }
    }

    /** All charges of the product, including inactive ones. */
    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:VIEW')")
    ApiResponse<List<Charge>> list(@PathVariable Long id) {
        return ApiResponse.ok(charges.list(id));
    }

    /** Adds the charge, or changes (and re-activates) it. */
    @PutMapping("/{chargeCode}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:UPDATE')")
    ApiResponse<ConfigChangeDto> upsert(@PathVariable Long id, @PathVariable String chargeCode, @Valid @RequestBody ChargeRequest r) {
        return ApiResponse.ok(charges.requestUpsert(id, chargeCode, r.toInput(), r.reason(), CurrentUser.required()));
    }

    /** Deactivates the charge (it is never deleted). */
    @DeleteMapping("/{chargeCode}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:UPDATE')")
    ApiResponse<ConfigChangeDto> deactivate(@PathVariable Long id, @PathVariable String chargeCode, @RequestParam String reason) {
        return ApiResponse.ok(charges.requestDeactivate(id, chargeCode, reason, CurrentUser.required()));
    }
}
