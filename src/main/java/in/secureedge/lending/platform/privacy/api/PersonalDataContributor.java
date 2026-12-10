package in.secureedge.lending.platform.privacy.api;

import java.util.List;

/**
 * Adds a module's part to a customer's personal data summary (DPDP right of access): what is held about the customer and
 * which processors it was shared with. Implement as a Spring bean in the module that owns the data.
 */
public interface PersonalDataContributor {

    List<DataSection> describe(Long customerId);

    /**
     * @param title      e.g. "Loan applications"
     * @param columns    column headings
     * @param rows       one list of cell values per row (already masked where the full value is not needed)
     * @param sharedWith processors / recipients this data went to, e.g. "Credit information company (credit report)"
     */
    record DataSection(String title, List<String> columns, List<List<String>> rows, List<String> sharedWith) {
    }
}
