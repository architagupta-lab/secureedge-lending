package in.secureedge.lending.platform.product.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.product.api.ProductDto;
import in.secureedge.lending.platform.product.service.ProductService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Product configuration (Blueprint 9.1, /api/v1/admin/products). */
@RestController
@RequestMapping("/api/v1/admin/products")
@RequiredArgsConstructor
class ProductAdminController {

    private final ProductService products;

    /** Any LOS user may read products (needed for the application form). */
    @GetMapping
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:VIEW') or hasAuthority('LOS_APPLICATION:CREATE')")
    ApiResponse<List<ProductDto>> list() {
        return ApiResponse.ok(products.listAll());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:CREATE')")
    ApiResponse<ProductDto> create(@Valid @RequestBody ProductRequest request) {
        return ApiResponse.ok(products.create(request.toCommand()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ADMIN_PRODUCT:UPDATE')")
    ApiResponse<ProductDto> update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return ApiResponse.ok(products.update(id, request.toCommand()));
    }
}
