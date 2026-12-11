package in.secureedge.lending.los.documents.service;

import in.secureedge.lending.los.documents.dto.LosDocumentViews;

import in.secureedge.lending.los.application.api.ApplicantRef;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.documents.dto.LosDocumentViews.ApplicantDocs;
import in.secureedge.lending.los.documents.dto.LosDocumentViews.Doc;
import in.secureedge.lending.los.documents.dto.LosDocumentViews.Item;
import in.secureedge.lending.los.documents.model.ChecklistItem;
import in.secureedge.lending.los.documents.repository.ChecklistItemRepository;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.document.api.DocumentApi.DocumentContent;
import in.secureedge.lending.platform.document.api.DocumentApi.ReviewDecision;
import in.secureedge.lending.platform.document.api.DocumentApi.StoreRequest;
import in.secureedge.lending.platform.document.api.DocumentDto;
import in.secureedge.lending.platform.masters.api.MasterItemDto;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.user.api.UserApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import in.secureedge.lending.los.application.api.ApplicantIncome;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Document collection use-cases for an application. */
@Service
@RequiredArgsConstructor
public class LosDocumentService {

    static final String OWNER = "LOS_APPLICATION";
    /** Documents may be collected from capture onwards; review happens in DOCS_PENDING. */
    private static final Set<String> UPLOAD_STAGES = Set.of("DRAFT", "KYC_PENDING", "KYC_VERIFIED", "DOCS_PENDING");
    private static final String REVIEW_STAGE = "DOCS_PENDING";

    private final ApplicationApi applications;
    private final DocumentApi documents;
    private final ChecklistItemRepository checklist;
    private final MastersApi masters;
    private final UserApi users;

    @Transactional
    public DocumentDto upload(Long applicationId, Long applicantId, String docType, String fileName, byte[] content,
            UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        if (!UPLOAD_STAGES.contains(app.status())) {
            throw new BusinessException("LDOC-101", "Documents cannot be added at stage " + app.status());
        }
        if (!masters.isActiveLookup("DOCUMENT_TYPE", docType)) {
            throw new BusinessException("LDOC-102", "Unknown document type");
        }
        boolean onApplication = applications.applicants(applicationId).stream()
                .anyMatch(a -> a.applicantId().equals(applicantId));
        if (!onApplication) {
            throw new BusinessException("LDOC-103", "Applicant is not on this application");
        }
        return documents.store(new StoreRequest(OWNER, applicationId, applicantId, docType, fileName, content,
                user.userId()));
    }

    @Transactional
    public void review(Long applicationId, Long documentId, ReviewDecision decision, String remarks, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        if (!REVIEW_STAGE.equals(app.status())) {
            throw new BusinessException("LDOC-104", "Documents are reviewed in the documents stage (current: "
                    + app.status() + ")");
        }
        owned(applicationId, documentId);
        documents.review(documentId, decision, user.userId(), remarks);
    }

    @Transactional
    public DocumentContent download(Long applicationId, Long documentId, UserContext user) {
        applications.getVisible(applicationId, user);
        owned(applicationId, documentId);
        return documents.open(documentId);
    }

    @Transactional
    public void complete(Long applicationId, String remarks, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        if (!REVIEW_STAGE.equals(app.status())) {
            throw new BusinessException("LDOC-104", "Application is not in the documents stage");
        }
        LosDocumentViews.Summary s = summarize(app, user);
        if (!s.allMandatoryVerified()) {
            List<String> missing = s.applicants().stream().flatMap(a -> a.items().stream()
                            .filter(i -> i.mandatory() && !"VERIFIED".equals(i.state()))
                            .map(i -> a.name() + ": " + i.label()))
                    .toList();
            throw new BusinessException("LDOC-105", "Mandatory documents not verified: " + String.join(", ", missing));
        }
        applications.completeDocuments(applicationId, user, remarks);
    }

    @Transactional(readOnly = true)
    public LosDocumentViews.Summary summary(Long applicationId, UserContext user) {
        return summarize(applications.getVisible(applicationId, user), user);
    }

    // ------------------------------------------------------------------ internals

    private LosDocumentViews.Summary summarize(ApplicationSummaryDto app, UserContext user) {
        Map<String, String> labels = masters.list("DOCUMENT_TYPE").stream()
                .collect(Collectors.toMap(MasterItemDto::code, MasterItemDto::label));
        List<ChecklistItem> applicable = checklist.findApplicable(app.productCode());
        Map<Long, String> employment = applications.incomes(app.id()).stream().filter(i -> i.employmentType() != null)
                .collect(Collectors.toMap(ApplicantIncome::applicantId, ApplicantIncome::employmentType, (x, y) -> x));
        List<DocumentDto> all = documents.list(OWNER, app.id());
        Map<Long, String> names = users.displayNames(all.stream()
                .flatMap(d -> Stream.of(d.uploadedBy(), d.reviewedBy())).filter(Objects::nonNull)
                .collect(Collectors.toSet()));

        boolean reviewStage = REVIEW_STAGE.equals(app.status());
        boolean canReview = reviewStage && user.hasPermission("LOS_DOC:VERIFY");
        boolean allOk = true;
        List<ApplicantDocs> out = new ArrayList<>();
        for (ApplicantRef a : applications.applicants(app.id())) {
            Map<String, ChecklistItem> roleRules = rulesFor(applicable, a.role(), employment.get(a.applicantId()));
            Map<String, List<DocumentDto>> byType = all.stream().filter(d -> a.applicantId().equals(d.partyId()))
                    .collect(Collectors.groupingBy(DocumentDto::docType, LinkedHashMap::new, Collectors.toList()));
            List<Item> items = new ArrayList<>();
            for (ChecklistItem rule : roleRules.values()) {
                Item item = item(rule.getDocType(), labels, rule.isMandatory(), true,
                        byType.getOrDefault(rule.getDocType(), List.of()), names, canReview, user);
                if (item.mandatory() && !"VERIFIED".equals(item.state())) {
                    allOk = false;
                }
                items.add(item);
            }
            byType.forEach((type, docs) -> {
                if (!roleRules.containsKey(type)) {
                    items.add(item(type, labels, false, false, docs, names, canReview, user));
                }
            });
            out.add(new ApplicantDocs(a.applicantId(), a.name(), a.role(), items));
        }
        LosDocumentViews.Actions actions = new LosDocumentViews.Actions(
                UPLOAD_STAGES.contains(app.status()) && user.hasPermission("LOS_DOC:UPLOAD"),
                canReview,
                reviewStage && allOk && user.hasPermission("LOS_DOC:COMPLETE"));
        return new LosDocumentViews.Summary(app.id(), app.status(), out, allOk, actions);
    }

    private static Item item(String type, Map<String, String> labels, boolean mandatory, boolean inChecklist,
            List<DocumentDto> docs, Map<Long, String> names, boolean canReview, UserContext user) {
        String state = docs.isEmpty() ? "MISSING"
                : docs.stream().anyMatch(d -> "VERIFIED".equals(d.status())) ? "VERIFIED"
                : docs.stream().anyMatch(d -> "UPLOADED".equals(d.status())) ? "PENDING_REVIEW"
                : "REJECTED";
        List<Doc> views = docs.stream().map(d -> new Doc(d.id(), d.fileName(), d.contentType(), d.sizeBytes(),
                d.status(), d.uploadedBy(), names.get(d.uploadedBy()), d.uploadedAt(), d.reviewedBy(),
                d.reviewedBy() == null ? null : names.get(d.reviewedBy()), d.reviewedAt(), d.reviewRemarks(),
                canReview && "UPLOADED".equals(d.status()) && !Objects.equals(d.uploadedBy(), user.userId())))
                .toList();
        return new Item(type, labels.getOrDefault(type, type), mandatory, inChecklist, state, views);
    }

    /**
     * docType -> rule for one applicant (role + employment type). For the same document the most specific row wins:
     * product + employment type, then product, then default + employment type, then default.
     */
    private static Map<String, ChecklistItem> rulesFor(List<ChecklistItem> applicable, String role, String employmentType) {
        Map<String, ChecklistItem> out = new LinkedHashMap<>();
        applicable.stream().filter(c -> role.equals(c.getApplicantRole()) && c.appliesTo(employmentType))
                .sorted(java.util.Comparator.comparingInt(ChecklistItem::specificity))
                .forEach(c -> out.put(c.getDocType(), c));
        return out;
    }

    /** The document must belong to this application (prevents reading another case's files by id). */
    private void owned(Long applicationId, Long documentId) {
        documents.find(documentId)
                .filter(x -> OWNER.equals(x.ownerType()) && applicationId.equals(x.ownerId()))
                .orElseThrow(() -> new NotFoundException("DOC-404", "Document not found"));
    }
}
