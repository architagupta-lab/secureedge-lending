package in.secureedge.lending.platform.communication.controller;

import in.secureedge.lending.platform.common.dto.ApiResponse;
import in.secureedge.lending.platform.communication.conversation.ConversationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Provider webhooks (public, HMAC-signed, idempotent - Blueprint 11.1) and the signed e-mail unsubscribe link. */
@Tag(name = "Communication webhooks")
@RestController
@RequiredArgsConstructor
class CommunicationWebhookController {

    private final ConversationService conversations;

    @Operation(summary = "WhatsApp BSP webhook: inbound messages and delivery / read receipts")
    @PostMapping("/api/v1/integrations/whatsapp/webhook")
    ApiResponse<Map<String, Object>> whatsApp(@RequestBody String rawBody,
            @RequestHeader(value = "X-Signature", required = false) String signature) {
        return ApiResponse.ok(conversations.whatsAppWebhook(rawBody, signature));
    }

    @Operation(summary = "Voice-bot provider callback when a call ends (outcome, PTP, recording / transcript keys)")
    @PostMapping("/api/v1/integrations/voice/callback")
    ApiResponse<Map<String, Object>> voice(@RequestBody String rawBody,
            @RequestHeader(value = "X-Signature", required = false) String signature) {
        return ApiResponse.ok(conversations.voiceCallback(rawBody, signature));
    }

    @Operation(summary = "Unsubscribe from non-mandatory e-mails (link in every such e-mail)")
    @GetMapping(value = "/api/v1/public/communication/unsubscribe", produces = MediaType.TEXT_PLAIN_VALUE)
    ResponseEntity<String> unsubscribe(@RequestParam("c") Long customerId, @RequestParam("t") String token) {
        return conversations.unsubscribe(customerId, token)
                ? ResponseEntity.ok("You have been unsubscribed from non-essential e-mails. Loan statements and alerts will continue.")
                : ResponseEntity.badRequest().body("This unsubscribe link is not valid.");
    }
}
