package in.secureedge.lending.lms.assetclassification.api;

import java.time.LocalDate;

public interface AssetQualityApi {

    /** Re-runs the IRACP classification for all serviced loans of the borrower as of {@code date}. */
    void classifyBorrower(Long customerId, LocalDate date);
}
