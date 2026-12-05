package in.secureedge.lending.los.application.service;

import in.secureedge.lending.los.application.api.ApplicantIncome;
import in.secureedge.lending.los.application.api.ApplicantRef;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.platform.common.security.UserContext;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Implements the public ApplicationApi by delegating to the query and command services. */
@Component
@RequiredArgsConstructor
class ApplicationApiFacade implements ApplicationApi {

    private final ApplicationQueryService queries;
    private final ApplicationService commands;

    @Override
    public Optional<ApplicationSummaryDto> findSummary(Long applicationId) {
        return queries.findSummary(applicationId);
    }

    @Override
    public ApplicationSummaryDto getVisible(Long applicationId, UserContext user) {
        return queries.getVisible(applicationId, user);
    }

    @Override
    public List<ApplicantRef> applicants(Long applicationId) {
        return queries.applicants(applicationId);
    }

    @Override
    public void completeKyc(Long applicationId, UserContext user, String remarks) {
        commands.completeKyc(applicationId, user, remarks);
    }

    @Override
    public void moveStage(Long applicationId, String expectedFrom, String to, String action, String remarks,
            UserContext user) {
        commands.moveStage(applicationId, expectedFrom, to, action, remarks, user);
    }

    @Override
    public List<ApplicantIncome> incomes(Long applicationId) {
        return queries.incomes(applicationId);
    }

    @Override
    public void completeCreditAssessment(Long applicationId, UserContext user, String remarks) {
        commands.completeCreditAssessment(applicationId, user, remarks);
    }

    @Override
    public void completeDocuments(Long applicationId, UserContext user, String remarks) {
        commands.completeDocuments(applicationId, user, remarks);
    }

    @Override
    public void reject(Long applicationId, String reasonCode, String remarks, UserContext user) {
        commands.reject(applicationId, reasonCode, remarks, user);
    }
}
