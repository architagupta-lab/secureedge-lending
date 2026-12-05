package in.secureedge.lending.platform.user.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.common.dto.PageResponse;
import in.secureedge.lending.platform.user.service.UserService;
import in.secureedge.lending.platform.user.service.UserService.RoleView;
import in.secureedge.lending.platform.user.service.UserService.UserView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** User and role administration (Blueprint 9.1, /api/v1/admin/users, /admin/roles). */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
class UserAdminController {

    private final UserService users;

    record CreateUserRequest(
            @NotBlank @Pattern(regexp = "^[a-zA-Z0-9._-]{3,50}$") String username,
            @NotBlank String fullName,
            @Pattern(regexp = "^[6-9][0-9]{9}$", message = "Invalid mobile") String mobile,
            @Email String email,
            @NotNull Long branchId,
            @NotEmpty List<String> roles,
            @NotBlank String temporaryPassword) {
    }

    record UpdateUserRequest(
            @NotBlank String fullName,
            @Pattern(regexp = "^[6-9][0-9]{9}$", message = "Invalid mobile") String mobile,
            @Email String email,
            @NotNull Long branchId,
            @NotBlank @Pattern(regexp = "ACTIVE|INACTIVE") String status,
            @NotEmpty List<String> roles,
            boolean unlock) {
    }

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('ADMIN_USER:VIEW')")
    ApiResponse<PageResponse<UserView>> list(@RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(PageResponse.of(users.list(q,
                PageRequest.of(page, Math.min(size, 100), Sort.by("username")))));
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_USER:CREATE')")
    ApiResponse<UserView> create(@Valid @RequestBody CreateUserRequest r) {
        return ApiResponse.ok(users.create(new UserService.CreateUserCommand(r.username(), r.fullName(), r.mobile(),
                r.email(), r.branchId(), r.roles(), r.temporaryPassword())));
    }

    @PutMapping("/users/{id}")
    @PreAuthorize("hasAuthority('ADMIN_USER:UPDATE')")
    ApiResponse<UserView> update(@PathVariable Long id, @Valid @RequestBody UpdateUserRequest r) {
        return ApiResponse.ok(users.update(id, new UserService.UpdateUserCommand(r.fullName(), r.mobile(), r.email(),
                r.branchId(), r.status(), r.roles(), r.unlock())));
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('ADMIN_USER:VIEW')")
    ApiResponse<List<RoleView>> roles() {
        return ApiResponse.ok(users.listRoles());
    }
}
