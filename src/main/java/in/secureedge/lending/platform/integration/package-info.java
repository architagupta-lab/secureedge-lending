/**
 * Integration layer (Blueprint 11): port interfaces in {@code api}, vendor adapters in
 * {@code infrastructure}. Vendor DTOs never leave the adapter. Every external call is written to
 * int_api_log with masked payloads. Each adapter has a mock (selected by configuration) so
 * development continues without the vendor.
 */
@ApplicationModule(displayName = "Integration")
package in.secureedge.lending.platform.integration;

import org.springframework.modulith.ApplicationModule;
