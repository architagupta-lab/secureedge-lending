package in.secureedge.lending.platform.masters.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.masters.api.PincodeDto;
import in.secureedge.lending.platform.masters.model.Pincode;
import in.secureedge.lending.platform.masters.model.PincodeChange;
import in.secureedge.lending.platform.masters.repository.PincodeChangeRepository;
import in.secureedge.lending.platform.masters.repository.PincodeRepository;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pincode master (task 38). Lookups for any staff user (address forms). A masters admin maintains city / district /
 * state / serviceable directly; the negative-area flag needs a second admin's approval (mst_pincode_change) because it
 * turns away new applications.
 */
@Service
@RequiredArgsConstructor
public class GeoMasterService {

    private static final String AUDIT = "MST_PINCODE";
    private static final Pattern PIN = Pattern.compile("^[1-9][0-9]{5}$");
    private static final Pattern STATE = Pattern.compile("^[A-Z]{2}$");
    private static final int MAX_RESULTS = 50;

    private final PincodeRepository pincodes;
    private final PincodeChangeRepository changes;
    private final AuditApi audit;

    public record PincodeCommand(String city, String district, String stateCode, String stateName, Boolean serviceable,
            Boolean active) {
    }

    public record ChangeView(Long id, String pincode, boolean negativeArea, String reason, String status, Long requestedBy,
            Instant requestedAt, Long decidedBy, Instant decidedAt, String decisionRemarks) {
    }

    @Transactional(readOnly = true)
    public PincodeDto get(String pincode) {
        return toDto(load(pincode));
    }

    @Transactional(readOnly = true)
    public List<PincodeDto> search(String q, String stateCode, boolean includeInactive) {
        String query = q == null || q.isBlank() ? null : q.trim();
        String state = stateCode == null || stateCode.isBlank() ? null : stateCode.trim().toUpperCase(Locale.ROOT);
        return pincodes.search(query, state, includeInactive, PageRequest.of(0, MAX_RESULTS)).stream()
                .map(GeoMasterService::toDto).toList();
    }

    /** Adds the pincode or changes its details (not the negative-area flag). */
    @Transactional
    public PincodeDto upsert(String pincode, PincodeCommand c) {
        String pin = checkFormat(pincode);
        if (c.stateCode() == null || !STATE.matcher(c.stateCode()).matches()) {
            throw new BusinessException("PIN-102", "stateCode must be the 2-letter state code, e.g. BR");
        }
        var existing = pincodes.findByPincode(pin);
        PincodeDto before = existing.map(GeoMasterService::toDto).orElse(null);
        Pincode p = existing.orElseGet(() -> new Pincode(pin, c.city().trim(), c.district().trim(), c.stateCode(),
                c.stateName().trim(), c.serviceable() == null || c.serviceable()));
        p.update(c.city().trim(), c.district().trim(), c.stateCode(), c.stateName().trim(),
                c.serviceable() != null ? c.serviceable() : p.isServiceable(), c.active() != null ? c.active() : p.isActive());
        pincodes.saveAndFlush(p);
        PincodeDto after = toDto(p);
        audit.record(AUDIT, p.getId(), before == null ? "CREATE" : "UPDATE", before, after);
        return after;
    }

    @Transactional
    public PincodeDto deactivate(String pincode) {
        Pincode p = load(pincode);
        PincodeDto before = toDto(p);
        p.deactivate();
        PincodeDto after = toDto(p);
        audit.record(AUDIT, p.getId(), "DEACTIVATE", before, after);
        return after;
    }

    /** Maker: asks to mark (or clear) the pincode as a negative area. Nothing changes until another admin approves. */
    @Transactional
    public ChangeView requestNegative(String pincode, boolean negative, String reason, UserContext maker) {
        Pincode p = load(pincode);
        if (p.isNegativeArea() == negative) {
            throw new BusinessException("PIN-105", "Pincode " + p.getPincode() + " is already "
                    + (negative ? "a negative area" : "not a negative area"));
        }
        if (changes.existsByPincodeAndStatus(p.getPincode(), PincodeChange.Status.PENDING)) {
            throw new BusinessException("PIN-103", "A negative-area change for " + p.getPincode() + " is already pending");
        }
        PincodeChange ch = changes.saveAndFlush(new PincodeChange(p.getPincode(), negative, reason.trim(), maker.userId()));
        audit.record(AUDIT, p.getId(), "NEGATIVE_REQUESTED", null, view(ch));
        return view(ch);
    }

    /** Checker: approves (applies) or rejects a pending negative-area change. */
    @Transactional
    public ChangeView decide(Long changeId, boolean approve, String remarks, UserContext checker) {
        PincodeChange ch = changes.findById(changeId)
                .orElseThrow(() -> new NotFoundException("PIN-404", "No pincode change " + changeId));
        ch.decide(approve, checker.userId(), remarks, Instant.now());
        Pincode p = load(ch.getPincode());
        PincodeDto before = toDto(p);
        if (approve) {
            p.markNegative(ch.isNegativeArea(), ch.getReason());
        }
        changes.flush();
        audit.record(AUDIT, p.getId(), approve ? "NEGATIVE_APPROVED" : "NEGATIVE_REJECTED",
                Map.of("pincode", before), Map.of("pincode", toDto(p), "change", view(ch)));
        return view(ch);
    }

    @Transactional(readOnly = true)
    public List<ChangeView> pendingChanges() {
        return changes.findByStatusOrderByIdAsc(PincodeChange.Status.PENDING).stream().map(GeoMasterService::view).toList();
    }

    @Transactional(readOnly = true)
    public List<ChangeView> history(String pincode) {
        return changes.findByPincodeOrderByIdDesc(checkFormat(pincode)).stream().map(GeoMasterService::view).toList();
    }

    private Pincode load(String pincode) {
        return pincodes.findByPincode(checkFormat(pincode))
                .orElseThrow(() -> new NotFoundException("PIN-404", "Pincode " + pincode + " is not in the master"));
    }

    private static String checkFormat(String pincode) {
        String pin = pincode == null ? "" : pincode.trim();
        if (!PIN.matcher(pin).matches()) {
            throw new BusinessException("PIN-101", "Pincode must be 6 digits and cannot start with 0");
        }
        return pin;
    }

    static PincodeDto toDto(Pincode p) {
        return new PincodeDto(p.getPincode(), p.getCity(), p.getDistrict(), p.getStateCode(), p.getStateName(),
                p.isServiceable(), p.isNegativeArea(), p.getNegativeReason(), p.isActive());
    }

    private static ChangeView view(PincodeChange c) {
        return new ChangeView(c.getId(), c.getPincode(), c.isNegativeArea(), c.getReason(), c.getStatus().name(),
                c.getRequestedBy(), c.getCreatedAt(), c.getDecidedBy(), c.getDecidedAt(), c.getDecisionRemarks());
    }
}
