package in.secureedge.lending.platform.user.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Getter;

/** Staff user (sec_user). Lockout and password-age rules live on the aggregate. */
@Getter
@Entity
@Table(name = "sec_user")
public class User extends AuditableEntity {

    public enum Status { ACTIVE, INACTIVE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String username;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    private String mobile;
    private String email;

    @Column(name = "branch_id", nullable = false)
    private Long branchId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "sec_user_role",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    protected User() {
    }

    public static User create(String username, String fullName, String mobile, String email, Long branchId,
            String passwordHash, Set<Role> roles, Instant now) {
        User u = new User();
        u.username = username;
        u.fullName = fullName;
        u.mobile = mobile;
        u.email = email;
        u.branchId = branchId;
        u.status = Status.ACTIVE;
        u.passwordHash = passwordHash;
        u.passwordChangedAt = now;
        u.mustChangePassword = true;
        u.roles = new HashSet<>(roles);
        return u;
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public boolean isPasswordExpired(Instant now, int maxAgeDays) {
        return passwordChangedAt == null || passwordChangedAt.plus(Duration.ofDays(maxAgeDays)).isBefore(now);
    }

    /** @return true when this failure locked the account */
    public boolean registerFailedLogin(Instant now, int maxAttempts, Duration lockFor) {
        failedAttempts++;
        if (failedAttempts >= maxAttempts) {
            lockedUntil = now.plus(lockFor);
            failedAttempts = 0;
            return true;
        }
        return false;
    }

    public void registerSuccessfulLogin(Instant now) {
        failedAttempts = 0;
        lockedUntil = null;
        lastLoginAt = now;
    }

    public void changePassword(String newHash, Instant now) {
        passwordHash = newHash;
        passwordChangedAt = now;
        mustChangePassword = false;
    }

    public void update(String fullName, String mobile, String email, Long branchId, Status status, Set<Role> roles) {
        this.fullName = fullName;
        this.mobile = mobile;
        this.email = email;
        this.branchId = branchId;
        this.status = status;
        this.roles = new HashSet<>(roles);
    }

    public void unlock() {
        lockedUntil = null;
        failedAttempts = 0;
    }

    public Set<String> roleCodes() {
        return roles.stream().map(Role::getCode).collect(Collectors.toSet());
    }

    public Set<String> permissionCodes() {
        return roles.stream().flatMap(r -> r.getPermissions().stream()).map(Permission::getCode)
                .collect(Collectors.toSet());
    }
}
