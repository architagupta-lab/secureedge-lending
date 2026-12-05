/**
 * Credit policy rule engine (Blueprint 7.1 platform/rules, 10.8). Rules live in cfg_policy_rule as
 * versioned, effective-dated expressions with a severity (HARD_REJECT / DEVIATION + level L1-L3).
 * Expressions are evaluated with a locked-down SpEL context (no types, constructors, beans or method
 * calls) against a flat context map supplied by the caller.
 */
@ApplicationModule(displayName = "Rules")
package in.secureedge.lending.platform.rules;

import org.springframework.modulith.ApplicationModule;
