package in.secureedge.lending.platform.user.service;

import in.secureedge.lending.platform.common.exception.BusinessException;
import java.util.regex.Pattern;

/** Complexity check: upper, lower, digit and special character, minimum length. */
final class PasswordPolicy {

    private static final Pattern UPPER = Pattern.compile("[A-Z]");
    private static final Pattern LOWER = Pattern.compile("[a-z]");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");
    private static final Pattern SPECIAL = Pattern.compile("[^A-Za-z0-9]");

    private PasswordPolicy() {
    }

    static void assertComplex(String password, int minLength) {
        if (password == null || password.length() < minLength || password.length() > 128
                || !UPPER.matcher(password).find() || !LOWER.matcher(password).find()
                || !DIGIT.matcher(password).find() || !SPECIAL.matcher(password).find()) {
            throw new BusinessException(UserErrors.WEAK_PASSWORD, "Password must be at least " + minLength
                    + " characters with upper case, lower case, a digit and a special character");
        }
    }
}
