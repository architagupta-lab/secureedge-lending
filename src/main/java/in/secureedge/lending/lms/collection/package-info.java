/**
 * LMS collections (Blueprint 2.9, 3.10, 5.1.4, 16.5): one case per overdue loan (EOD #8), strategy by DPD
 * bucket (cfg_collection_strategy), least-loaded allocation to collection agents covering the loan's branch,
 * channel escalation tele -> field -> legal, activities with promise-to-pay tracking, field receipts on own
 * cases, and RBI recovery-conduct guardrails: calls / visits / reminders only 08:00-19:00 IST and a daily
 * contact cap. Agents see allocated cases only.
 */
@ApplicationModule(displayName = "LMS Collection")
package in.secureedge.lending.lms.collection;

import org.springframework.modulith.ApplicationModule;
