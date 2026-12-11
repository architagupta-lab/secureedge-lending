package in.secureedge.lending.platform.user.service;

import in.secureedge.lending.platform.user.repository.UserJdbcRepository;
import in.secureedge.lending.platform.user.config.PasswordPolicyProperties;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.user.api.AuthenticatedUser;
import in.secureedge.lending.platform.user.api.AuthenticationResult;
import in.secureedge.lending.platform.user.api.AuthenticationResult.Status;
import in.secureedge.lending.platform.user.api.UserApi;
import in.secureedge.lending.platform.user.model.PasswordHistory;
import in.secureedge.lending.platform.user.repository.PasswordHistoryRepository;
import in.secureedge.lending.platform.user.model.Role;
import in.secureedge.lending.platform.user.repository.RoleRepository;
import in.secureedge.lending.platform.user.model.User;
import in.secureedge.lending.platform.user.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Authentication, password policy and user administration. */
@Service
@RequiredArgsConstructor
public class UserService implements UserApi {

    /** Hash of a random string, compared on unknown usernames so response time does not leak existence. */
    private volatile String dummyHash;

    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordHistoryRepository history;
    private final PasswordEncoder encoder;
    private final PasswordPolicyProperties policy;
    private final MastersApi masters;
    private final AuditApi audit;
    private final UserJdbcRepository userJdbcRepository;

    @Override
    @Transactional
    public AuthenticationResult authenticate(String username, String rawPassword) {
        Instant now = Instant.now();
        Optional<User> found = users.findByUsernameIgnoreCase(username);
        if (found.isEmpty()) {
            encoder.matches(rawPassword, dummyHash());
            return AuthenticationResult.failure(Status.BAD_CREDENTIALS, null);
        }
        User user = found.get();
        if (user.getStatus() != User.Status.ACTIVE) {
            return AuthenticationResult.failure(Status.INACTIVE, user.getId());
        }
        if (user.isLocked(now)) {
            return AuthenticationResult.failure(Status.LOCKED, user.getId());
        }
        if (!encoder.matches(rawPassword, user.getPasswordHash())) {
            boolean locked = user.registerFailedLogin(now, policy.maxFailedAttempts(),
                    Duration.ofMinutes(policy.lockMinutes()));
            return AuthenticationResult.failure(locked ? Status.LOCKED : Status.BAD_CREDENTIALS, user.getId());
        }
        users.recordSuccessfulLogin(user.getId(), now);
        AuthenticatedUser au = toAuthenticated(user);
        boolean expired = user.isPasswordExpired(now, policy.maxAgeDays());
        // Expired password: still issue a session, but flagged so the UI forces a change first.
        return AuthenticationResult.success(expired
                ? new AuthenticatedUser(au.id(), au.username(), au.fullName(), au.branchId(), au.roles(),
                        au.permissions(), true)
                : au);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuthenticatedUser> findActiveById(Long userId) {
        return users.findById(userId)
                .filter(u -> u.getStatus() == User.Status.ACTIVE && !u.isLocked(Instant.now()))
                .map(UserService::toAuthenticated);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, String> displayNames(Collection<Long> userIds) {
        // Always a HashMap: callers look up possibly-null ids (e.g. "decided by" of an undecided item), and
        // Map.of().get(null) throws NullPointerException whereas HashMap.get(null) returns null.
        Map<Long, String> names = new java.util.HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return names;
        }
        users.findAllById(userIds.stream().filter(java.util.Objects::nonNull).toList())
                .forEach(u -> names.put(u.getId(), u.getFullName()));
        return names;
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<AuthenticatedUser> activeUsersWithRole(String roleCode) {
        java.util.List<Long> ids = userJdbcRepository.findActiveUserIdsByRole(roleCode);
        return ids.stream().map(this::findActiveById).flatMap(java.util.Optional::stream).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> findMobile(Long userId) {
        return users.findById(userId).map(User::getMobile).filter(m -> !m.isBlank());
    }

    @Override
    @Transactional
    public void changePassword(Long userId, String currentPassword, String newPassword) {
        User user = users.findById(userId).orElseThrow(() -> new NotFoundException(UserErrors.NOT_FOUND, "User not found"));
        if (!encoder.matches(currentPassword, user.getPasswordHash())) {
            throw new BusinessException(UserErrors.WRONG_CURRENT_PASSWORD, "Current password is incorrect");
        }
        setPassword(user, newPassword);
        audit.record("SEC_USER", user.getId(), "PASSWORD_CHANGE", null, null);
    }

    // ---------------------------------------------------------------- administration

    @Transactional(readOnly = true)
    public Page<UserView> list(String query, Pageable pageable) {
        String q = query == null ? "" : query;
        return users.findByUsernameContainingIgnoreCaseOrFullNameContainingIgnoreCase(q, q, pageable)
                .map(UserService::toView);
    }

    @Transactional(readOnly = true)
    public List<RoleView> listRoles() {
        return roles.findAllByOrderByCode().stream()
                .map(r -> new RoleView(r.getCode(), r.getName(),
                        r.getPermissions().stream().map(p -> p.getCode()).sorted().toList()))
                .toList();
    }

    @Transactional
    public UserView create(CreateUserCommand cmd) {
        if (users.existsByUsernameIgnoreCase(cmd.username())) {
            throw new BusinessException(UserErrors.DUPLICATE_USERNAME, "Username already exists");
        }
        assertBranch(cmd.branchId());
        PasswordPolicy.assertComplex(cmd.temporaryPassword(), policy.minLength());
        User user = User.create(cmd.username().trim().toLowerCase(), cmd.fullName(), cmd.mobile(), cmd.email(),
                cmd.branchId(), encoder.encode(cmd.temporaryPassword()), resolveRoles(cmd.roleCodes()), Instant.now());
        users.save(user);
        UserView view = toView(user);
        audit.record("SEC_USER", user.getId(), "CREATE", null, view);
        return view;
    }

    @Transactional
    public UserView update(Long id, UpdateUserCommand cmd) {
        User user = users.findById(id).orElseThrow(() -> new NotFoundException(UserErrors.NOT_FOUND, "User not found"));
        assertBranch(cmd.branchId());
        UserView before = toView(user);
        user.update(cmd.fullName(), cmd.mobile(), cmd.email(), cmd.branchId(), User.Status.valueOf(cmd.status()),
                resolveRoles(cmd.roleCodes()));
        if (cmd.unlock()) {
            user.unlock();
        }
        UserView after = toView(user);
        audit.record("SEC_USER", user.getId(), "UPDATE", before, after);
        return after;
    }

    private String dummyHash() {
        if (dummyHash == null) {
            dummyHash = encoder.encode(java.util.UUID.randomUUID().toString());
        }
        return dummyHash;
    }

    private void setPassword(User user, String newPassword) {
        PasswordPolicy.assertComplex(newPassword, policy.minLength());
        boolean reused = encoder.matches(newPassword, user.getPasswordHash())
                || history.findTop5ByUserIdOrderByChangedAtDesc(user.getId()).stream()
                        .limit(policy.historySize())
                        .anyMatch(h -> encoder.matches(newPassword, h.getPasswordHash()));
        if (reused) {
            throw new BusinessException(UserErrors.PASSWORD_REUSED,
                    "New password must differ from your last " + policy.historySize() + " passwords");
        }
        Instant now = Instant.now();
        history.save(new PasswordHistory(user.getId(), user.getPasswordHash(), now));
        user.changePassword(encoder.encode(newPassword), now);
    }

    private Set<Role> resolveRoles(List<String> codes) {
        List<Role> found = roles.findByCodeIn(codes);
        if (found.size() != new HashSet<>(codes).size()) {
            throw new BusinessException(UserErrors.UNKNOWN_ROLE, "One or more roles do not exist");
        }
        return new HashSet<>(found);
    }

    private void assertBranch(Long branchId) {
        if (masters.findBranch(branchId).isEmpty()) {
            throw new BusinessException(UserErrors.UNKNOWN_BRANCH, "Branch does not exist");
        }
    }

    private static AuthenticatedUser toAuthenticated(User u) {
        return new AuthenticatedUser(u.getId(), u.getUsername(), u.getFullName(), u.getBranchId(), u.roleCodes(),
                u.permissionCodes(), u.isMustChangePassword());
    }

    private static UserView toView(User u) {
        return new UserView(u.getId(), u.getUsername(), u.getFullName(), u.getMobile(), u.getEmail(), u.getBranchId(),
                u.getStatus().name(), u.isLocked(Instant.now()), u.roleCodes().stream().sorted().toList(),
                u.getLastLoginAt());
    }

    public record UserView(Long id, String username, String fullName, String mobile, String email, Long branchId, String status,
            boolean locked, List<String> roles, Instant lastLoginAt) {
    }

    public record RoleView(String code, String name, List<String> permissions) {
    }

    public record CreateUserCommand(String username, String fullName, String mobile, String email, Long branchId,
            List<String> roleCodes, String temporaryPassword) {

        @Override
        public String toString() {
            return "CreateUserCommand[username=" + username + "]";
        }
    }

    public record UpdateUserCommand(String fullName, String mobile, String email, Long branchId, String status,
            List<String> roleCodes, boolean unlock) {
    }
}
