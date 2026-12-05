package in.secureedge.lending.platform.customer.api;

import java.time.LocalDate;

/** Customer view with masked PAN / mobile / email (safe for APIs, logs and audit). */
public record CustomerSummaryDto(Long id, String cifNo, String type, String name, LocalDate dob,
        String panMasked, String mobileMasked, String emailMasked) {
}
