package in.secureedge.lending.platform.masters.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.masters.api.IfscDto;
import in.secureedge.lending.platform.masters.model.BankIfsc;
import in.secureedge.lending.platform.masters.repository.BankIfscRepository;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * IFSC master (task 38): staff look up the bank branch behind an IFSC before a penny drop, mandate or disbursal; a
 * masters admin maintains entries (normally refreshed from the RBI file).
 */
@Service
@RequiredArgsConstructor
public class IfscAdminService {

    private static final String AUDIT = "MST_IFSC";
    private static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");
    private static final int MAX_RESULTS = 50;

    private final BankIfscRepository ifscs;
    private final AuditApi audit;

    public record IfscCommand(String bankName, String branchName, String address, String city, String district,
            String stateName, String micr, Boolean active) {
    }

    @Transactional(readOnly = true)
    public IfscDto get(String ifsc) {
        return toDto(load(ifsc));
    }

    @Transactional(readOnly = true)
    public List<IfscDto> search(String bank, String place) {
        if (blank(bank) && blank(place)) {
            throw new BusinessException("IFSC-104", "Give a bank (code or name) and/or a city / branch to search");
        }
        return ifscs.search(blank(bank) ? null : bank.trim(), blank(place) ? null : place.trim(),
                PageRequest.of(0, MAX_RESULTS)).stream().map(IfscAdminService::toDto).toList();
    }

    @Transactional
    public IfscDto upsert(String ifsc, IfscCommand c) {
        String code = checkFormat(ifsc);
        var existing = ifscs.findByIfsc(code);
        IfscDto before = existing.map(IfscAdminService::toDto).orElse(null);
        BankIfsc i = existing.orElseGet(() -> new BankIfsc(code));
        i.update(c.bankName().trim(), c.branchName().trim(), trim(c.address()), c.city().trim(), trim(c.district()),
                c.stateName().trim(), trim(c.micr()), c.active() != null ? c.active() : i.isActive());
        ifscs.saveAndFlush(i);
        IfscDto after = toDto(i);
        audit.record(AUDIT, i.getId(), before == null ? "CREATE" : "UPDATE", before, after);
        return after;
    }

    @Transactional
    public IfscDto deactivate(String ifsc) {
        BankIfsc i = load(ifsc);
        IfscDto before = toDto(i);
        i.deactivate();
        IfscDto after = toDto(i);
        audit.record(AUDIT, i.getId(), "DEACTIVATE", before, after);
        return after;
    }

    private BankIfsc load(String ifsc) {
        return ifscs.findByIfsc(checkFormat(ifsc))
                .orElseThrow(() -> new NotFoundException("IFSC-404", "IFSC " + ifsc + " is not in the master"));
    }

    private static String checkFormat(String ifsc) {
        String code = ifsc == null ? "" : ifsc.trim().toUpperCase(Locale.ROOT);
        if (!IFSC.matcher(code).matches()) {
            throw new BusinessException("IFSC-101", "Invalid IFSC format (4 letters, 0, 6 letters/digits)");
        }
        return code;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String trim(String s) {
        return blank(s) ? null : s.trim();
    }

    static IfscDto toDto(BankIfsc i) {
        return new IfscDto(i.getIfsc(), i.getBankCode(), i.getBankName(), i.getBranchName(), i.getAddress(), i.getCity(),
                i.getDistrict(), i.getStateName(), i.getMicr(), i.isActive());
    }
}
