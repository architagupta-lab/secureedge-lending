package in.secureedge.lending.platform.masters.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.masters.api.BranchDto;
import in.secureedge.lending.platform.masters.service.BranchAdminService;
import in.secureedge.lending.platform.masters.service.BranchAdminService.BranchCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Branch hierarchy maintenance: /api/v1/admin/branches. */
@RestController
@RequestMapping("/api/v1/admin/branches")
@RequiredArgsConstructor
class BranchAdminController {

    private final BranchAdminService branches;

    record BranchRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9-]{2,20}$", message = "2-20 chars: A-Z, 0-9, -") String code,
            @NotBlank @Size(max = 150) String name,
            @Pattern(regexp = "^[A-Z]{4}0[A-Z0-9]{6}$", message = "Invalid IFSC") String ifsc,
            @NotBlank @Pattern(regexp = "HO|RO|BRANCH") String type,
            String parentCode,
            Boolean active) {

        BranchCommand toCommand() {
            return new BranchCommand(code, name, ifsc, type, parentCode, active);
        }
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE') or hasAuthority('ADMIN_USER:VIEW')")
    ApiResponse<List<BranchDto>> list() {
        return ApiResponse.ok(branches.listAll());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<BranchDto> create(@Valid @RequestBody BranchRequest request) {
        return ApiResponse.ok(branches.create(request.toCommand()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ADMIN_MASTERS:MANAGE')")
    ApiResponse<BranchDto> update(@PathVariable Long id, @Valid @RequestBody BranchRequest request) {
        return ApiResponse.ok(branches.update(id, request.toCommand()));
    }
}
