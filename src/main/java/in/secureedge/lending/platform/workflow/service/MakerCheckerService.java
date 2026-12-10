package in.secureedge.lending.platform.workflow.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.workflow.api.MakerCheckerApi;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class MakerCheckerService implements MakerCheckerApi {

    private final AuditApi audit;

    @Override
    public void requireDifferentUser(Long makerId, Long checkerId, String code, String message) {
        requireDifferentUser(makerId, checkerId, code, message, HttpStatus.FORBIDDEN);
    }

    @Override
    public void requireDifferentUser(Long makerId, Long checkerId, String code, String message, HttpStatus status) {
        if (!Objects.equals(makerId, checkerId)) {
            return;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", code);
        detail.put("userId", checkerId);
        audit.recordSecurityEvent("MAKER_CHECKER", null, "SELF_APPROVAL_REFUSED", detail);
        throw status == HttpStatus.FORBIDDEN ? new AccessDeniedBusinessException(code, message)
                : new BusinessException(code, message, status);
    }
}
