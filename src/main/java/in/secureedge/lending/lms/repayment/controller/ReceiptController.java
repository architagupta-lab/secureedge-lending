package in.secureedge.lending.lms.repayment.controller;

import in.secureedge.lending.lms.repayment.service.ReceiptService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** POST /loan-accounts/{id}/receipts (Blueprint 9.3) with Idempotency-Key. */
@Tag(name = "LMS - Receipts")
@RestController
@RequestMapping("/api/v1/lms/loan-accounts/{id}/receipts")
@RequiredArgsConstructor
class ReceiptController {

    private final ReceiptService receipts;

    record ReceiptRequest(@NotNull @DecimalMin("1.00") @Digits(integer = 16, fraction = 2) BigDecimal amount,
            @NotBlank @Pattern(regexp = "CASH|CHEQUE|NEFT|UPI|NACH|ONLINE") String mode, LocalDate valueDate,
            @Size(max = 60) String externalRef) {
    }

    @Operation(summary = "Post a receipt (appropriated per Blueprint 5.3)")
    @PostMapping
    @PreAuthorize("hasAuthority('LMS_RECEIPT:CREATE')")
    ResponseEntity<ApiResponse<Map<String, Object>>> post(@PathVariable Long id, @Valid @RequestBody ReceiptRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (key == null || key.isBlank() || key.length() > 80) {
            throw new BusinessException("RCP-100", "Idempotency-Key header (1-80 characters) is required");
        }
        var p = receipts.post(id, r.amount(), r.mode(), r.valueDate(), r.externalRef(), key, CurrentUser.required());
        return ResponseEntity.status(p.replay() ? HttpStatus.OK : HttpStatus.CREATED).body(ApiResponse.ok(Map.of(
                "receiptNo", p.receipt().getReceiptNo(), "amount", p.receipt().getAmount(), "valueDate",
                p.receipt().getValueDate(), "allocations", p.allocations(), "replay", p.replay())));
    }

    record ReversalRequest(@NotBlank @Size(min = 5, max = 300) String reason) {
    }

    @Operation(summary = "Request reversal of a receipt (maker)")
    @PostMapping("/{rid}/reversal-request")
    @PreAuthorize("hasAuthority('LMS_RECEIPT:REVERSE_REQUEST')")
    ApiResponse<List<Map<String, Object>>> requestReversal(@PathVariable Long id, @PathVariable Long rid,
            @Valid @RequestBody ReversalRequest r) {
        receipts.requestReversal(id, rid, r.reason(), CurrentUser.required());
        return ApiResponse.ok(receipts.list(id));
    }

    @Operation(summary = "Approve a receipt reversal (checker, not the requester)")
    @PostMapping("/{rid}/reversal-approve")
    @PreAuthorize("hasAuthority('LMS_RECEIPT:REVERSE_APPROVE')")
    ApiResponse<List<Map<String, Object>>> approveReversal(@PathVariable Long id, @PathVariable Long rid) {
        receipts.approveReversal(id, rid, CurrentUser.required());
        return ApiResponse.ok(receipts.list(id));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('LMS_LOAN:VIEW')")
    ApiResponse<List<Map<String, Object>>> list(@PathVariable Long id) {
        return ApiResponse.ok(receipts.list(id));
    }
}
