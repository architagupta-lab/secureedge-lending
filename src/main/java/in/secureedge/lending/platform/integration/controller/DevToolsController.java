package in.secureedge.lending.platform.integration.controller;

import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.integration.client.esign.MockEsignAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * DEV / LOCAL ONLY (not loaded in uat or prod): stands in for the customer's phone and the eSign ASP so
 * the full journey can be tested. Requires an authenticated staff user.
 */
@Profile({"local", "dev"})
@RestController
@RequestMapping("/api/v1/dev")
@RequiredArgsConstructor
class DevToolsController {

    /** Absent when SMS_MODE=http (real gateway): then /sms/last answers 404. */
    private final ObjectProvider<MockSmsAdapter> sms;
    private final MockEsignAdapter esign;

    @GetMapping("/sms/last")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<Map<String, String>> lastSms(@RequestParam String mobile) {
        MockSmsAdapter mock = sms.getIfAvailable();
        String text = mock == null ? null : mock.lastMessage(mobile);
        if (text == null) {
            throw new NotFoundException("DEV-404", "No SMS sent to this number since start-up");
        }
        return ApiResponse.ok(Map.of("text", text));
    }

    /** Returns the X-Signature the ASP would send for this callback body. */
    @PostMapping("/esign/sign-callback")
    @PreAuthorize("isAuthenticated()")
    ApiResponse<Map<String, String>> signCallback(@RequestBody String body) {
        return ApiResponse.ok(Map.of("signature", esign.sign(body)));
    }
}
