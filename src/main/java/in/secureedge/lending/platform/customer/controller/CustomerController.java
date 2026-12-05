package in.secureedge.lending.platform.customer.controller;

import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.customer.api.CustomerSummaryDto;
import in.secureedge.lending.platform.customer.service.CustomerService;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Customer dedupe / CIF lookup (Blueprint 9.1). Search uses POST so PII stays out of URLs and logs. */
@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
class CustomerController {

    private final CustomerService customers;

    record SearchRequest(
            @Pattern(regexp = "^[A-Z]{5}[0-9]{4}[A-Z]$", message = "Invalid PAN") String pan,
            @Pattern(regexp = "^[6-9][0-9]{9}$", message = "Invalid mobile") String mobile) {
    }

    @PostMapping("/search")
    @PreAuthorize("hasAuthority('CUSTOMER:VIEW')")
    ApiResponse<List<CustomerSummaryDto>> search(@jakarta.validation.Valid @RequestBody SearchRequest req) {
        return ApiResponse.ok(customers.search(req.pan(), req.mobile()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMER:VIEW')")
    ApiResponse<CustomerSummaryDto> get(@PathVariable Long id) {
        return ApiResponse.ok(customers.findById(id)
                .orElseThrow(() -> new NotFoundException("CUS-404", "Customer not found")));
    }
}
