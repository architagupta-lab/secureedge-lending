package in.secureedge.lending.platform.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Base exception for expected business failures. {@code code} follows {@code <MODULE>-<NNN>}
 * (e.g. LOS-104). GlobalExceptionHandler turns it into the standard error JSON (Blueprint 7.6).
 */
public class BusinessException extends RuntimeException {

    private final String code;
    private final HttpStatus status;

    public BusinessException(String code, String message) {
        this(code, message, HttpStatus.UNPROCESSABLE_ENTITY);
    }

    public BusinessException(String code, String message, HttpStatus status) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
