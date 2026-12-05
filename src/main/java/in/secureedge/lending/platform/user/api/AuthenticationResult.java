package in.secureedge.lending.platform.user.api;

/** Outcome of a login attempt. {@code user} is set only when {@code status == SUCCESS}. */
public record AuthenticationResult(Status status, AuthenticatedUser user, Long userId) {

    public enum Status { SUCCESS, BAD_CREDENTIALS, LOCKED, INACTIVE, PASSWORD_EXPIRED }

    public static AuthenticationResult success(AuthenticatedUser user) {
        return new AuthenticationResult(Status.SUCCESS, user, user.id());
    }

    public static AuthenticationResult failure(Status status, Long userId) {
        return new AuthenticationResult(status, null, userId);
    }
}
