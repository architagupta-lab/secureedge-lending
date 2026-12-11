package in.secureedge.lending.platform.security.controller;

import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.security.service.AuthService;
import in.secureedge.lending.platform.security.service.AuthService.LoginResult;
import in.secureedge.lending.platform.security.service.TwoFactorService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** /api/v1/auth: login, refresh, logout, me, change-password (Blueprint 9.1). */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
class AuthController {

    private final AuthService auth;

    record LoginRequest(@NotBlank @Size(max = 50) String username, @NotBlank @Size(max = 128) String password) {
        @Override
        public String toString() {
            return "LoginRequest[username=" + username + "]";
        }
    }

    record RefreshRequest(@NotBlank String refreshToken) {
    }

    record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank String newPassword) {
    }

    record TwoFactorVerifyRequest(@NotBlank String challengeToken, @NotBlank @Pattern(regexp = "^[0-9]{6}$") String otp) {
        @Override
        public String toString() {
            return "TwoFactorVerifyRequest[redacted]";
        }
    }

    record TwoFactorResendRequest(@NotBlank String challengeToken) {
        @Override
        public String toString() {
            return "TwoFactorResendRequest[redacted]";
        }
    }

    /**
     * A session, or - when {@code twoFactorRequired} is true - only the OTP step: {@code challengeToken} (send it back with the OTP
     * to /auth/2fa/verify), the masked mobile and how long the OTP is valid. Without 2FA the last four fields are null / false.
     */
    record SessionResponse(String accessToken, String tokenType, long expiresIn, String refreshToken,
            UserInfo user, boolean twoFactorRequired, String challengeToken, String maskedMobile, Long otpExpiresIn) {
    }

    record UserInfo(Long id, String username, String fullName, Long branchId, List<String> roles,
            List<String> permissions, boolean mustChangePassword) {
    }

    @PostMapping("/login")
    ApiResponse<SessionResponse> login(@Valid @RequestBody LoginRequest req) {
        return ApiResponse.ok(toResponse(auth.login(req.username(), req.password())));
    }

    @PostMapping("/2fa/verify")
    ApiResponse<SessionResponse> verifyTwoFactor(@Valid @RequestBody TwoFactorVerifyRequest req) {
        return ApiResponse.ok(toResponse(auth.verifyTwoFactor(req.challengeToken(), req.otp())));
    }

    @PostMapping("/2fa/resend")
    ApiResponse<SessionResponse> resendTwoFactor(@Valid @RequestBody TwoFactorResendRequest req) {
        return ApiResponse.ok(challengeResponse(auth.resendTwoFactor(req.challengeToken())));
    }

    @PostMapping("/refresh")
    ApiResponse<SessionResponse> refresh(@Valid @RequestBody RefreshRequest req) {
        return ApiResponse.ok(toResponse(auth.refresh(req.refreshToken())));
    }

    @PostMapping("/logout")
    ApiResponse<Void> logout() {
        UserContext user = CurrentUser.required();
        auth.logout(user.userId(), user.username(), CurrentUser.sessionId().orElse(null));
        return ApiResponse.ok(null);
    }

    @PostMapping("/change-password")
    ApiResponse<SessionResponse> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        UserContext user = CurrentUser.required();
        return ApiResponse.ok(toResponse(auth.changePassword(user.userId(), req.currentPassword(), req.newPassword())));
    }

    @GetMapping("/me")
    ApiResponse<UserContext> me() {
        return ApiResponse.ok(CurrentUser.required());
    }

    private static SessionResponse challengeResponse(TwoFactorService.Started c) {
        return new SessionResponse(null, null, 0, null, null, true, c.challengeToken(), c.maskedMobile(), c.otpExpiresInSeconds());
    }

    private static SessionResponse toResponse(LoginResult r) {
        if (r.challenge() != null) {
            return challengeResponse(r.challenge());
        }
        var u = r.user();
        return new SessionResponse(r.tokens().accessToken(), "Bearer", r.tokens().expiresInSeconds(),
                r.tokens().refreshToken(), new UserInfo(u.id(), u.username(), u.fullName(), u.branchId(),
                        u.roles().stream().sorted().toList(), u.permissions().stream().sorted().toList(),
                        u.mustChangePassword()), false, null, null, null);
    }
}
