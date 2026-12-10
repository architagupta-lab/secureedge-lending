package in.secureedge.lending.platform.customer.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.customer.api.AddressData;
import in.secureedge.lending.platform.customer.api.AddressDto;
import in.secureedge.lending.platform.customer.service.CustomerAddressService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Task 38: customer addresses (current / permanent / office) and the communication address. */
@Tag(name = "Customer - Addresses")
@RestController
@RequiredArgsConstructor
class CustomerAddressController {

    private static final String BASE = "/api/v1/customers/{id}/addresses";

    private final CustomerAddressService addresses;

    record AddressRequest(@NotBlank @Size(min = 3, max = 200) String line1, @Size(max = 200) String line2,
            @Size(max = 100) String landmark,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "6-digit pincode") String pincode,
            @Size(max = 300) String reason) {
    }

    @Operation(summary = "Customer's addresses")
    @GetMapping(BASE)
    @PreAuthorize("hasAuthority('CUSTOMER:VIEW')")
    ApiResponse<List<AddressDto>> list(@PathVariable Long id) {
        return ApiResponse.ok(addresses.list(id));
    }

    @Operation(summary = "Add or change the CURRENT / PERMANENT / OFFICE address (city and state from the pincode master)")
    @PutMapping(BASE + "/{type}")
    @PreAuthorize("hasAuthority('CUSTOMER:ADDRESS_UPDATE')")
    ApiResponse<AddressDto> save(@PathVariable Long id, @PathVariable String type, @Valid @RequestBody AddressRequest r) {
        return ApiResponse.ok(addresses.save(id, new AddressData(type, r.line1(), r.line2(), r.landmark(), r.pincode()),
                r.reason()));
    }

    @Operation(summary = "Send letters and notices to this address")
    @PostMapping(BASE + "/{type}/communication")
    @PreAuthorize("hasAuthority('CUSTOMER:ADDRESS_UPDATE')")
    ApiResponse<AddressDto> communication(@PathVariable Long id, @PathVariable String type) {
        return ApiResponse.ok(addresses.setCommunication(id, type));
    }
}
