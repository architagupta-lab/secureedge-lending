package in.secureedge.lending.platform.common.exception;

import org.springframework.http.HttpStatus;

/** Requested record does not exist or is outside the caller's data scope. */
public class NotFoundException extends BusinessException {
    public NotFoundException(String code, String message) {
        super(code, message, HttpStatus.NOT_FOUND);
    }
}
