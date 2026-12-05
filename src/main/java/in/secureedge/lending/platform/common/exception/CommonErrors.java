package in.secureedge.lending.platform.common.exception;

/** Error codes owned by platform.common. Each module keeps its own *Errors class. */
public final class CommonErrors {
    public static final String VALIDATION = "COMMON-400";
    public static final String UNAUTHENTICATED = "COMMON-401";
    public static final String FORBIDDEN = "COMMON-403";
    public static final String NOT_FOUND = "COMMON-404";
    public static final String CONCURRENT_UPDATE = "COMMON-409";
    public static final String INTERNAL = "COMMON-500";

    private CommonErrors() {
    }
}
