package in.secureedge.lending.lms.assetclassification.controller;

import in.secureedge.lending.lms.assetclassification.service.AssetQualityService;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "LMS - Portfolio")
@RestController
@RequiredArgsConstructor
class PortfolioController {

    private final AssetQualityService service;
    private final BusinessDateService businessDate;

    @Operation(summary = "Asset quality: loans, principal and provision by IRACP class; gross NPA %")
    @GetMapping("/api/v1/lms/portfolio/asset-quality")
    @PreAuthorize("hasAuthority('LMS_PORTFOLIO:VIEW')")
    ApiResponse<Map<String, Object>> assetQuality() {
        return ApiResponse.ok(service.portfolio(businessDate.today()));
    }
}
