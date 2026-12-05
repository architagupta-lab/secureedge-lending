package in.secureedge.lending.platform.common.exception;

import org.springframework.http.HttpStatus;

/** Caller is authenticated but not allowed (data scope, maker-checker, delegation limit). */
public class AccessDeniedBusinessException extends BusinessException {
    public AccessDeniedBusinessException(String code, String message) {
        super(code, message, HttpStatus.FORBIDDEN);
    }
}
