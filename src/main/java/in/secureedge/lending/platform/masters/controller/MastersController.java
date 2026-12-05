package in.secureedge.lending.platform.masters.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.masters.api.MasterItemDto;
import in.secureedge.lending.platform.masters.service.MastersService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/v1/masters/{type} - dropdown data for any authenticated user (Blueprint 9.1). */
@RestController
@RequestMapping("/api/v1/masters")
@RequiredArgsConstructor
class MastersController {

    private final MastersService masters;

    @GetMapping("/{type}")
    ApiResponse<List<MasterItemDto>> list(@PathVariable String type) {
        return ApiResponse.ok(masters.list(type));
    }
}
