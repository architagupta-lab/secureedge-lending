/**
 * Communication layer (Blueprint 16.4 - 16.7): reminder and collection journeys, channels (SMS, WhatsApp, e-mail, push,
 * voice bot, tele-caller hand-off), conversations (bot sessions, PTP capture) and call records.
 * <ul>
 * <li>{@code journey} - configured steps per trigger (disbursal, due - N, bounce, DPD, broken PTP, closure) turned
 * into queued messages;</li>
 * <li>{@code channel} - dispatch with every 16.5 guardrail: 08:00-19:00 for calls and reminders, frequency caps,
 * WhatsApp opt-in and approved templates, e-mail unsubscribe, grievance officer on recovery messages, pause on dispute,
 * no bot calls beyond 90 DPD, AI switch / consent for the voice bot;</li>
 * <li>{@code conversation} - inbound WhatsApp and voice-provider webhooks, "talk to a human" / "stop calls", PTP
 * capture, versioned and approved call scripts, call-conduct monitoring.</li>
 * </ul>
 * Loan facts come from LMS through {@link in.secureedge.lending.platform.communication.api.CommunicationApi.LoanFacts};
 * outcomes go back as events (promise to pay, human contact requested, dispute raised), so this module never depends on
 * LMS.
 */
@ApplicationModule(displayName = "Platform Communication")
package in.secureedge.lending.platform.communication;

import org.springframework.modulith.ApplicationModule;
