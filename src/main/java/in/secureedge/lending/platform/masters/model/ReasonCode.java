package in.secureedge.lending.platform.masters.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Rejection / cancellation / send-back reasons (mst_reason_code). */
@Entity
@Table(name = "mst_reason_code")
public class ReasonCode extends CodeMaster {
}
