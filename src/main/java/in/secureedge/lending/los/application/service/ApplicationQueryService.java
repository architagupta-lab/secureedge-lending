package in.secureedge.lending.los.application.service;

import in.secureedge.lending.los.application.dto.ApplicationViews;

import static in.secureedge.lending.los.application.model.ApplicationSpecifications.branchEquals;
import static in.secureedge.lending.los.application.model.ApplicationSpecifications.branchIn;
import static in.secureedge.lending.los.application.model.ApplicationSpecifications.dateBetween;
import static in.secureedge.lending.los.application.model.ApplicationSpecifications.sourcedBy;
import static in.secureedge.lending.los.application.model.ApplicationSpecifications.statusIn;
import static in.secureedge.lending.los.application.model.ApplicationSpecifications.text;

import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.application.dto.ApplicationViews.Actions;
import in.secureedge.lending.los.application.dto.ApplicationViews.Detail;
import in.secureedge.lending.los.application.dto.ApplicationViews.ListItem;
import in.secureedge.lending.los.application.enums.ApplicationStatus;
import in.secureedge.lending.los.application.model.LoanApplication;
import in.secureedge.lending.los.application.repository.LoanApplicationRepository;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductDto;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side: work-queue search, 360 view, and ApplicationApi for other modules. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApplicationQueryService {

    private final LoanApplicationRepository applications;
    private final DataScopeService dataScope;
    private final ProductApi products;
    private final MastersApi masters;
    private final ApplicationViewMapper mapper;

    public record SearchFilter(Set<ApplicationStatus> statuses, Long branchId, LocalDate from, LocalDate to,
            String query) {
    }

    public Page<ListItem> search(SearchFilter f, UserContext user, Pageable pageable) {
        Specification<LoanApplication> spec = Specification.where(statusIn(f.statuses()))
                .and(branchEquals(f.branchId()))
                .and(dateBetween(f.from(), f.to()))
                .and(text(f.query()))
                .and(scope(user));
        return applications.findAll(spec, pageable).map(mapper::toListItem);
    }

    public Detail get(Long id, UserContext user) {
        LoanApplication a = applications.findOne(Specification.<LoanApplication>where(
                        (root, q, cb) -> cb.equal(root.get("id"), id)).and(scope(user)))
                .orElseThrow(() -> new NotFoundException(LosErrors.NOT_FOUND, "Application not found"));
        ProductDto p = products.findById(a.getProductId()).orElseThrow();
        var branch = masters.findBranch(a.getBranchId()).orElseThrow();
        BigDecimal emi = EmiCalculator.emi(Money.of(a.getRequestedAmount()), new Rate(p.cardRate()),
                a.getTenureMonths(), EmiCalculator.EmiRounding.valueOf(p.emiRounding())).amount();
        boolean draft = a.getStatus() == ApplicationStatus.DRAFT;
        Actions actions = new Actions(
                draft && user.hasPermission(LosPermissions.UPDATE),
                draft && user.hasPermission(LosPermissions.SUBMIT),
                !a.getStatus().isFinal() && user.hasPermission(LosPermissions.CANCEL));
        return new Detail(a.getId(), a.getApplicationNo(), a.getChannel().name(), a.getStatus().name(),
                a.getApplicationDate(), a.getSubmittedAt(), a.getStageEnteredAt(),
                new ApplicationViews.Product(p.id(), p.code(), p.name(), p.minAmount(), p.maxAmount(),
                        p.minTenureMonths(), p.maxTenureMonths(), p.cardRate()),
                new ApplicationViews.Branch(branch.id(), branch.code(), branch.name()),
                new ApplicationViews.Loan(a.getRequestedAmount(), a.getTenureMonths(), a.getPurpose(), emi),
                mapper.applicants(a), mapper.history(a), actions, a.getCancelReasonCode(), a.getRejectionReasonCode(),
                a.getVersion());
    }

    public Optional<ApplicationSummaryDto> findSummary(Long id) {
        return applications.findById(id).map(a -> new ApplicationSummaryDto(a.getId(), a.getApplicationNo(),
                a.getChannel().name(), a.getProductId(), a.getProductCode(), a.getBranchId(), a.getPrimaryCustomerId(),
                a.getRequestedAmount(), a.getTenureMonths(), a.getPurpose(), a.getStatus().name(),
                a.getApplicationDate(), a.getCreatedBy()));
    }

    /** Visible = matches the same scope rule as search; out of scope looks like "not found". */
    public ApplicationSummaryDto getVisible(Long id, UserContext user) {
        return applications.findOne(Specification.<LoanApplication>where(
                        (root, q, cb) -> cb.equal(root.get("id"), id)).and(scope(user)))
                .flatMap(a -> findSummary(a.getId()))
                .orElseThrow(() -> new NotFoundException(LosErrors.NOT_FOUND, "Application not found"));
    }

    public java.util.List<in.secureedge.lending.los.application.api.ApplicantRef> applicants(Long id) {
        return applications.findById(id).map(a -> a.getApplicants().stream()
                        .map(x -> new in.secureedge.lending.los.application.api.ApplicantRef(x.getId(), x.getCustomerId(),
                                x.getRole().name(), x.getDisplayName()))
                        .toList())
                .orElseThrow(() -> new NotFoundException(LosErrors.NOT_FOUND, "Application not found"));
    }

    public java.util.List<in.secureedge.lending.los.application.api.ApplicantIncome> incomes(Long id) {
        return applications.findById(id).map(a -> a.getApplicants().stream()
                        .map(x -> new in.secureedge.lending.los.application.api.ApplicantIncome(x.getId(), x.getCustomerId(),
                                x.getRole().name(), x.getDisplayName(), x.isIncomeConsidered(),
                                x.getEmployment() == null ? null : x.getEmployment().getType().name(),
                                x.getEmployment() == null ? null : x.getEmployment().getMonthlyIncome()))
                        .toList())
                .orElseThrow(() -> new NotFoundException(LosErrors.NOT_FOUND, "Application not found"));
    }

    /** Branch subtree for VIEW_BRANCH holders, otherwise only applications the user sourced. */
    private Specification<LoanApplication> scope(UserContext user) {
        if (user.hasPermission(LosPermissions.VIEW_BRANCH)) {
            return branchIn(dataScope.accessibleBranchIds(user).orElse(null));
        }
        return sourcedBy(user.userId());
    }
}
