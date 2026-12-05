/**
 * AI layer foundation (Blueprint 16, Phase A). Every AI call goes through {@link in.secureedge.lending.platform.ai.api.AiGateway}:
 * switch resolution (global -> product -> branch/region -> channel, most specific wins), kill switch, allowed hours,
 * DPDP consent for customer-facing features, prompt-injection check, PII masking before external providers
 * (Aadhaar never sent), provider call, confidence threshold, inference log with model / prompt version, automatic
 * OFF on error-rate or cost breach. Every feature defaults to OFF and every caller has a non-AI fallback.
 */
@ApplicationModule(displayName = "Platform AI")
package in.secureedge.lending.platform.ai;

import org.springframework.modulith.ApplicationModule;
