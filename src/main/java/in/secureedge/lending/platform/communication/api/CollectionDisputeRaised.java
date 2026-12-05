package in.secureedge.lending.platform.communication.api;

/** Dispute or complaint raised by / for the borrower: automated collection is paused until it is resolved. */
public record CollectionDisputeRaised(Long loanId, Long pauseId, String reason, String remarks) {
}
