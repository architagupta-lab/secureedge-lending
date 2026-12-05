package in.secureedge.lending.platform.masters.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Simple dropdown values: LOAN_PURPOSE, EMPLOYMENT_TYPE, RELATIONSHIP ... (mst_lookup). */
@Entity
@Table(name = "mst_lookup")
public class Lookup extends CodeMaster {
}
