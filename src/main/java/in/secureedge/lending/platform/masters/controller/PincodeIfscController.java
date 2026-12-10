package in.secureedge.lending.platform.masters.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.masters.api.IfscDto;
import in.secureedge.lending.platform.masters.api.PincodeDto;
import in.secureedge.lending.platform.masters.service.GeoMasterService;
import in.secureedge.lending.platform.masters.service.GeoMasterService.ChangeView;
import in.secureedge.lending.platform.masters.service.GeoMasterService.PincodeCommand;
import in.secureedge.lending.platform.masters.service.IfscAdminService;
import in.secureedge.lending.platform.masters.service.IfscAdminService.IfscCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Task 38: pincode and IFSC masters - lookups for staff, maintenance for masters admins. */
@Tag(name = "Masters - Pincode and IFSC")
@RestController
@RequiredArgsConstructor
class PincodeIfscController {

    private final GeoMasterService pincodes;
    private final IfscAdminService ifscs;

    record PincodeRequest(@NotBlank @Size(max = 100) String city, @NotBlank @Size(max = 100) String district,
            @NotBlank @Pattern(regexp = "^[A-Z]{2}$", message = "2-letter state code") String stateCode,
            @NotBlank @Size(max = 60) String stateName, Boolean serviceable, Boolean active) {
    }

    record NegativeRequest(@NotNull Boolean negativeArea, @NotBlank @Size(min = 5, max = 200) String reason) {
    }

    record DecisionRequest(@Size(max = 300) String remarks) {
    }

    record IfscRequest(@NotBlank @Size(max = 120) String bankName, @NotBlank @Size(max = 150) String branchName,
            @Size(max = 300) String address, @NotBlank @Size(max = 100) String city, @Size(max = 100) String district,
            @NotBlank @Size(max = 60) String stateName,
            @Pattern(regexp = "^[0-9]{9}$", message = "MICR is 9 digits") String micr, Boolean active) {
    }

    // ------------------------------------------------------------------ pincode

    @Operation(summary = "Search pincodes by pincode prefix, city or district, optionally within a state")
    @GetMapping("/api/v1/masters/pincodes")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<List<PincodeDto>> searchPincodes(@RequestParam(required = false) String q,
            @RequestParam(required = false) String state, @RequestParam(defaultValue = "false") boolean includeInactive) {
        return ApiResponse.ok(pincodes.search(q, state, includeInactive));
    }

    @Operation(summary = "Pincode details: city, district, state, serviceable, negative area (fills address forms)")
    @GetMapping("/api/v1/masters/pincodes/{pincode}")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<PincodeDto> pincode(@PathVariable String pincode) {
        return ApiResponse.ok(pincodes.get(pincode));
    }

    @Operation(summary = "Add or change a pincode (not the negative-area flag)")
    @PutMapping("/api/v1/admin/pincodes/{pincode}")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<PincodeDto> upsertPincode(@PathVariable String pincode, @Valid @RequestBody PincodeRequest r) {
        return ApiResponse.ok(pincodes.upsert(pincode, new PincodeCommand(r.city(), r.district(), r.stateCode(),
                r.stateName(), r.serviceable(), r.active())));
    }

    @Operation(summary = "Deactivate a pincode")
    @DeleteMapping("/api/v1/admin/pincodes/{pincode}")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<PincodeDto> deactivatePincode(@PathVariable String pincode) {
        return ApiResponse.ok(pincodes.deactivate(pincode));
    }

    @Operation(summary = "Request to mark / clear a negative area (maker) - applied when another admin approves")
    @PostMapping("/api/v1/admin/pincodes/{pincode}/negative-area")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<ChangeView> requestNegative(@PathVariable String pincode, @Valid @RequestBody NegativeRequest r) {
        return ApiResponse.ok(pincodes.requestNegative(pincode, r.negativeArea(), r.reason(), CurrentUser.required()));
    }

    @Operation(summary = "Pending negative-area changes")
    @GetMapping("/api/v1/admin/pincode-changes")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<List<ChangeView>> pending() {
        return ApiResponse.ok(pincodes.pendingChanges());
    }

    @Operation(summary = "Negative-area change history of a pincode")
    @GetMapping("/api/v1/admin/pincodes/{pincode}/changes")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<List<ChangeView>> history(@PathVariable String pincode) {
        return ApiResponse.ok(pincodes.history(pincode));
    }

    @Operation(summary = "Approve a negative-area change (checker - not the requester)")
    @PostMapping("/api/v1/admin/pincode-changes/{id}/approve")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<ChangeView> approve(@PathVariable Long id, @Valid @RequestBody(required = false) DecisionRequest r) {
        return ApiResponse.ok(pincodes.decide(id, true, r == null ? null : r.remarks(), CurrentUser.required()));
    }

    @Operation(summary = "Reject a negative-area change (checker - not the requester)")
    @PostMapping("/api/v1/admin/pincode-changes/{id}/reject")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<ChangeView> reject(@PathVariable Long id, @Valid @RequestBody(required = false) DecisionRequest r) {
        return ApiResponse.ok(pincodes.decide(id, false, r == null ? null : r.remarks(), CurrentUser.required()));
    }

    // ------------------------------------------------------------------ IFSC

    @Operation(summary = "IFSC lookup: bank, branch, city - 404 when the code does not exist")
    @GetMapping("/api/v1/masters/ifsc/{ifsc}")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<IfscDto> ifsc(@PathVariable String ifsc) {
        return ApiResponse.ok(ifscs.get(ifsc));
    }

    @Operation(summary = "Search IFSCs by bank (code or name) and city / branch")
    @GetMapping("/api/v1/masters/ifsc")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<List<IfscDto>> searchIfsc(@RequestParam(required = false) String bank,
            @RequestParam(required = false) String place) {
        return ApiResponse.ok(ifscs.search(bank, place));
    }

    @Operation(summary = "Add or change an IFSC")
    @PutMapping("/api/v1/admin/ifsc/{ifsc}")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<IfscDto> upsertIfsc(@PathVariable String ifsc, @Valid @RequestBody IfscRequest r) {
        return ApiResponse.ok(ifscs.upsert(ifsc, new IfscCommand(r.bankName(), r.branchName(), r.address(), r.city(),
                r.district(), r.stateName(), r.micr(), r.active())));
    }

    @Operation(summary = "Deactivate an IFSC (merged / closed bank branch)")
    @DeleteMapping("/api/v1/admin/ifsc/{ifsc}")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<IfscDto> deactivateIfsc(@PathVariable String ifsc) {
        return ApiResponse.ok(ifscs.deactivate(ifsc));
    }
}
