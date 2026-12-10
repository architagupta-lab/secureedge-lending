package in.secureedge.lending.platform.masters.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/** RBI IFSC directory entry (mst_ifsc, task 38): a bank branch that can receive NEFT / RTGS / IMPS. */
@Getter
@Entity
@Table(name = "mst_ifsc")
public class BankIfsc extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, updatable = false)
    private String ifsc;

    @Column(name = "bank_code", nullable = false, updatable = false)
    private String bankCode;

    @Column(name = "bank_name", nullable = false)
    private String bankName;

    @Column(name = "branch_name", nullable = false)
    private String branchName;

    private String address;

    @Column(nullable = false)
    private String city;

    private String district;

    @Column(name = "state_name", nullable = false)
    private String stateName;

    private String micr;

    @Column(nullable = false)
    private boolean active;

    protected BankIfsc() {
    }

    public BankIfsc(String ifsc) {
        this.ifsc = ifsc;
        this.bankCode = ifsc.substring(0, 4);
        this.active = true;
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public void update(String newBankName, String newBranchName, String newAddress, String newCity, String newDistrict,
            String newStateName, String newMicr, boolean newActive) {
        this.bankName = newBankName;
        this.branchName = newBranchName;
        this.address = newAddress;
        this.city = newCity;
        this.district = newDistrict;
        this.stateName = newStateName;
        this.micr = newMicr;
        this.active = newActive;
    }

    public void deactivate() {
        this.active = false;
    }
}
