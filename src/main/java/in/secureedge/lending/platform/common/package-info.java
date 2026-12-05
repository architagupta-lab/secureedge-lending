/**
 * Shared building blocks used by every module: {@link in.secureedge.lending.platform.common.money.Money},
 * errors and the standard API envelope, auditing base entity, PII crypto, current-user context and
 * pure finance calculators. This is an OPEN module: every package is visible to all modules.
 * Keep it free of business rules that belong to a specific module.
 */
@ApplicationModule(displayName = "Common", type = ApplicationModule.Type.OPEN)
package in.secureedge.lending.platform.common;

import org.springframework.modulith.ApplicationModule;
