package in.secureedge.lending.platform.common.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Reads the current user and client info. JWT claim names are defined here once
 * ({@link #CLAIM_USER_ID} etc.) and used by the token issuer in platform.security.
 */
public final class CurrentUser {

    public static final String CLAIM_USER_ID = "uid";
    public static final String CLAIM_BRANCH_ID = "branchId";
    public static final String CLAIM_ROLES = "roles";
    public static final String CLAIM_PERMISSIONS = "perms";

    private CurrentUser() {
    }

    public static Optional<UserContext> optional() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            return Optional.empty();
        }
        Number uid = jwt.getClaim(CLAIM_USER_ID);
        Number branch = jwt.getClaim(CLAIM_BRANCH_ID);
        return Optional.of(new UserContext(
                uid == null ? null : uid.longValue(),
                jwt.getSubject(),
                branch == null ? null : branch.longValue(),
                toSet(jwt.getClaim(CLAIM_ROLES)),
                toSet(jwt.getClaim(CLAIM_PERMISSIONS))));
    }

    /** Current user or an exception: use in services that must never run anonymously. */
    public static UserContext required() {
        return optional().orElseThrow(() -> new IllegalStateException("No authenticated user in context"));
    }

    public static Optional<String> clientIp() {
        return request().map(r -> {
            String fwd = r.getHeader("X-Forwarded-For");
            return fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : r.getRemoteAddr();
        });
    }

    public static Optional<String> userAgent() {
        return request().map(r -> r.getHeader("User-Agent"));
    }

    private static Optional<HttpServletRequest> request() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return Optional.of(attrs.getRequest());
        }
        return Optional.empty();
    }

    private static Set<String> toSet(Object claim) {
        Set<String> out = new HashSet<>();
        if (claim instanceof Collection<?> c) {
            c.forEach(v -> out.add(String.valueOf(v)));
        }
        return out;
    }
}
