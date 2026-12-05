package in.secureedge.lending.platform.communication.api;

/**
 * A person must call the borrower: the customer asked for a human, a journey step hands over to tele-calling (broken
 * promise, voice bot in ASSIST mode) or the bot found a wrong number. Collections turns it into a call-back task.
 */
public record HumanContactRequested(Long loanId, Long customerId, String channel, String reason) {
}
