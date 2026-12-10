package in.secureedge.lending.platform.customer.model;

import in.secureedge.lending.platform.common.util.EncryptedStringConverter;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import lombok.Getter;

/**
 * Customer master (cus_customer). PAN / mobile are AES-encrypted; *_hash columns allow exact
 * search. Aadhaar is never stored (Blueprint 7.4 rule 10).
 */
@Getter
@Entity
@Table(name = "cus_customer")
public class Customer extends AuditableEntity {

    public enum Type { INDIVIDUAL, NON_INDIVIDUAL }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "cif_no", nullable = false, unique = true)
    private String cifNo;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(nullable = false)
    private String name;

    private LocalDate dob;

    @Convert(converter = EncryptedStringConverter.class)
    private String pan;

    @Column(name = "pan_hash")
    private String panHash;

    @Convert(converter = EncryptedStringConverter.class)
    private String mobile;

    @Column(name = "mobile_hash")
    private String mobileHash;

    private String email;

    @Column(name = "ckyc_no")
    private String ckycNo;

    @Column(name = "cbs_cif")
    private String cbsCif;

    protected Customer() {
    }

    public static Customer individual(String cifNo, String name, LocalDate dob, String pan, String panHash,
            String mobile, String mobileHash, String email) {
        Customer c = new Customer();
        c.cifNo = cifNo;
        c.type = Type.INDIVIDUAL;
        c.name = name;
        c.dob = dob;
        c.pan = pan;
        c.panHash = panHash;
        c.mobile = mobile;
        c.mobileHash = mobileHash;
        c.email = email;
        return c;
    }

    /** Fills contact details only where missing; verified KYC fields are not touched. */
    /** Task 40: the CKYC number confirmed by a CKYC download. */
    public void linkCkyc(String ckycNumber) {
        this.ckycNo = ckycNumber;
    }

    /** Marker name of a customer whose personal data was erased (DPDP, after retention). */
    public static final String ERASED = "ERASED";

    /** DPDP erasure after retention: identifiers and contact removed; the CIF number stays as the record key. */
    public void erase() {
        this.name = ERASED;
        this.dob = null;
        this.pan = null;
        this.panHash = null;
        this.mobile = null;
        this.mobileHash = null;
        this.email = null;
        this.ckycNo = null;
    }

    public void fillMissingContact(String mobile, String mobileHash, String email) {
        if (this.mobile == null && mobile != null) {
            this.mobile = mobile;
            this.mobileHash = mobileHash;
        }
        if (this.email == null && email != null) {
            this.email = email;
        }
    }
}
