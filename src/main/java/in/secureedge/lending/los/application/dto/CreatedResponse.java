package in.secureedge.lending.los.application.dto;

/** Returned by POST /applications (Blueprint 9.4 sample). */
public record CreatedResponse(Long applicationId, String applicationNo, String status) {
}
