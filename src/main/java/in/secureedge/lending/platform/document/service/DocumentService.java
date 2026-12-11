package in.secureedge.lending.platform.document.service;

import in.secureedge.lending.platform.document.config.DocumentProperties;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.document.api.DocumentDto;
import in.secureedge.lending.platform.document.model.Document;
import in.secureedge.lending.platform.document.repository.DocumentRepository;
import in.secureedge.lending.platform.document.model.FileTypeDetector;
import in.secureedge.lending.platform.document.model.FileTypeDetector.FileType;
import in.secureedge.lending.platform.integration.api.DocumentStoragePort;
import in.secureedge.lending.platform.integration.api.VirusScanPort;
import in.secureedge.lending.platform.integration.api.VirusScanPort.ScanResult;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Objects;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Upload pipeline: size -> antivirus -> type (magic bytes) -> encrypt + store -> metadata + audit. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(DocumentProperties.class)
public class DocumentService implements DocumentApi {

    private static final String AUDIT_ENTITY = "DOC_DOCUMENT";

    private final DocumentRepository documents;
    private final DocumentStoragePort storage;
    private final VirusScanPort antivirus;
    private final AuditApi audit;
    private final DocumentProperties props;
    private final PdfRenderer pdf;

    @Override
    @Transactional
    public DocumentDto store(StoreRequest r) {
        byte[] content = r.content();
        if (content == null || content.length == 0) {
            throw new BusinessException("DOC-102", "The file is empty");
        }
        if (content.length > props.maxSizeBytes()) {
            throw new BusinessException("DOC-102", "File is larger than " + props.maxSizeBytes() / (1024 * 1024) + " MB");
        }
        ScanResult scan = antivirus.scan(content, r.ownerType() + "/" + r.ownerId() + "/" + r.docType());
        if (scan.error() != null) {
            throw new BusinessException("DOC-104", "Virus scanning is unavailable, so the file was not accepted. "
                    + "Please try again shortly.", HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (!scan.clean()) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("ownerType", r.ownerType());
            v.put("ownerId", r.ownerId());
            v.put("docType", r.docType());
            v.put("signature", scan.signature());
            // Own transaction: the upload is rejected (rolled back) but the attempt must stay on record.
            audit.recordSecurityEvent(AUDIT_ENTITY, null, "UPLOAD_BLOCKED_INFECTED", v);
            throw new BusinessException("DOC-103", "The file failed the virus scan and was not stored");
        }
        // Type check after the scan, so every malware attempt is audited whatever it pretends to be.
        FileType type = FileTypeDetector.detect(content).orElseThrow(() -> new BusinessException("DOC-101",
                "Only PDF, JPG and PNG files are accepted"));

        String key = storage.put(content);
        Document d = documents.save(new Document(r.ownerType(), r.ownerId(), r.partyId(), r.docType(),
                safeName(r.originalFileName(), type), type.contentType(), content.length, key, sha256(content),
                scan.engine(), r.uploadedBy()));
        DocumentDto dto = toDto(d);
        audit.record(AUDIT_ENTITY, d.getId(), "UPLOAD", null, dto);
        return dto;
    }

    @Override
    @Transactional
    public DocumentDto generatePdf(String ownerType, Long ownerId, Long partyId, String docType, String template,
            Map<String, Object> model, String fileName) {
        return generatePdf(ownerType, ownerId, partyId, docType, template, model, fileName, "en");
    }

    @Override
    @Transactional
    public DocumentDto generatePdf(String ownerType, Long ownerId, Long partyId, String docType, String template,
            Map<String, Object> model, String fileName, String language) {
        return storeSystem(ownerType, ownerId, partyId, docType, fileName, pdf.render(template, model, language),
                "generated", "GENERATE");
    }

    @Override
    @Transactional
    public DocumentDto storeTrusted(String ownerType, Long ownerId, Long partyId, String docType, String fileName,
            byte[] content) {
        FileTypeDetector.detect(content).filter(t -> "application/pdf".equals(t.contentType()))
                .orElseThrow(() -> new BusinessException("DOC-101", "Integration returned a non-PDF document"));
        return storeSystem(ownerType, ownerId, partyId, docType, fileName, content, "trusted", "STORE_TRUSTED");
    }

    @Override
    @Transactional
    public DocumentDto storeGeneratedFile(String ownerType, Long ownerId, String docType, String fileName,
            String contentType, byte[] content) {
        String key = storage.put(content);
        Document d = new Document(ownerType, ownerId, null, docType, fileName, contentType, content.length, key,
                sha256(content), "generated", in.secureedge.lending.platform.common.security.CurrentUser.optional()
                .map(u -> u.userId()).orElse(null));
        d.markSystemVerified(Instant.now());
        documents.save(d);
        return toDto(d);
    }

    private DocumentDto storeSystem(String ownerType, Long ownerId, Long partyId, String docType, String fileName,
            byte[] content, String engine, String action) {
        String key = storage.put(content);
        Document d = new Document(ownerType, ownerId, partyId, docType, fileName, "application/pdf", content.length, key,
                sha256(content), engine, in.secureedge.lending.platform.common.security.CurrentUser.optional()
                .map(u -> u.userId()).orElse(null));
        d.markSystemVerified(Instant.now());
        documents.save(d);
        DocumentDto dto = toDto(d);
        audit.record(AUDIT_ENTITY, d.getId(), action, null, Map.of("docType", docType, "sha256", dto.sha256(),
                "ownerId", ownerId));
        return dto;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DocumentDto> list(String ownerType, Long ownerId) {
        return documents.findByOwnerTypeAndOwnerIdOrderByIdDesc(ownerType, ownerId).stream()
                .map(DocumentService::toDto).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DocumentDto> find(Long id) {
        return documents.findById(id).map(DocumentService::toDto);
    }

    @Override
    @Transactional
    public DocumentContent open(Long id) {
        Document d = load(id);
        if (d.getStatus() == Document.Status.ERASED) {
            throw new NotFoundException("DOC-404", "The document was erased after its retention period");
        }
        byte[] content = storage.get(d.getStorageKey());
        if (!sha256(content).equals(d.getSha256())) {
            throw new IllegalStateException("Document " + id + " failed integrity check");
        }
        audit.record(AUDIT_ENTITY, d.getId(), "DOWNLOAD", null, Map.of("fileName", d.getFileName()));
        return new DocumentContent(d.getFileName(), d.getContentType(), content);
    }

    @Override
    @Transactional
    public DocumentDto review(Long id, ReviewDecision decision, Long reviewerId, String remarks) {
        Document d = load(id);
        String before = d.getStatus().name();
        d.review(Document.Status.valueOf(decision.name()), reviewerId, remarks, Instant.now());
        DocumentDto dto = toDto(d);
        audit.record(AUDIT_ENTITY, d.getId(), decision.name(), Map.of("status", before),
                Map.of("status", dto.status(), "remarks", remarks == null ? "" : remarks));
        return dto;
    }

    @Override
    @Transactional
    public int erase(String ownerType, Long ownerId, Long partyId) {
        int n = 0;
        Instant now = Instant.now();
        for (Document d : documents.findByOwnerTypeAndOwnerIdOrderByIdDesc(ownerType, ownerId)) {
            if (d.getStatus() == Document.Status.ERASED || !Objects.equals(d.getPartyId(), partyId)) {
                continue;
            }
            storage.delete(d.getStorageKey());
            d.markErased(now);
            audit.record(AUDIT_ENTITY, d.getId(), "ERASE", null, Map.of("ownerType", ownerType, "ownerId", ownerId,
                    "docType", d.getDocType()));
            n++;
        }
        return n;
    }

    private Document load(Long id) {
        return documents.findById(id).orElseThrow(() -> new NotFoundException("DOC-404", "Document not found"));
    }

    /** Keeps a readable base name, removes path parts and odd characters, forces the detected extension. */
    static String safeName(String original, FileType type) {
        String base = original == null ? "document" : original.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        base = base.replaceAll("[^A-Za-z0-9 ._-]", "_").trim();
        if (base.isEmpty()) {
            base = "document";
        }
        if (base.length() > 100) {
            base = base.substring(0, 100);
        }
        return base + "." + type.extension();
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DocumentDto toDto(Document d) {
        return new DocumentDto(d.getId(), d.getOwnerType(), d.getOwnerId(), d.getPartyId(), d.getDocType(),
                d.getFileName(), d.getContentType(), d.getSizeBytes(), d.getSha256(), d.getStatus().name(),
                d.getUploadedBy(), d.getCreatedAt(), d.getReviewedBy(), d.getReviewedAt(), d.getReviewRemarks(),
                d.getScanEngine());
    }
}
