package in.secureedge.lending.los.application.api;

/** An applicant on an application: role is PRIMARY, CO_APPLICANT or GUARANTOR. */
public record ApplicantRef(Long applicantId, Long customerId, String role, String name) {
}
