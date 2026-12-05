package in.secureedge.lending.platform.user.service;

/** Error codes of the user module. */
public final class UserErrors {
    public static final String NOT_FOUND = "USR-404";
    public static final String DUPLICATE_USERNAME = "USR-101";
    public static final String UNKNOWN_ROLE = "USR-102";
    public static final String WEAK_PASSWORD = "USR-103";
    public static final String PASSWORD_REUSED = "USR-104";
    public static final String WRONG_CURRENT_PASSWORD = "USR-105";
    public static final String UNKNOWN_BRANCH = "USR-106";

    private UserErrors() {
    }
}
