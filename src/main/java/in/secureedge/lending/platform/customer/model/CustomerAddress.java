package in.secureedge.lending.platform.customer.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import in.secureedge.lending.platform.common.util.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * A customer's address (cus_address, task 38): one per type. Street lines are encrypted (PII); pincode, city, district
 * and state are copied from the pincode master when saved. {@code communication}: where letters and notices go.
 */
@Getter
@Entity
@Table(name = "cus_address")
public class CustomerAddress extends AuditableEntity {

    public enum Type { CURRENT, PERMANENT, OFFICE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Type type;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false)
    private String line1;

    @Convert(converter = EncryptedStringConverter.class)
    private String line2;

    @Convert(converter = EncryptedStringConverter.class)
    private String landmark;

    @Column(nullable = false)
    private String pincode;

    @Column(nullable = false)
    private String city;

    @Column(nullable = false)
    private String district;

    @Column(name = "state_code", nullable = false)
    private String stateCode;

    @Column(name = "state_name", nullable = false)
    private String stateName;

    @Column(nullable = false)
    private boolean communication;

    protected CustomerAddress() {
    }

    public CustomerAddress(Long customerId, Type type) {
        this.customerId = customerId;
        this.type = type;
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    /** DPDP erasure: street lines removed; pincode / city / state stay (area level only, for portfolio statistics). */
    public void erase() {
        this.line1 = "ERASED";
        this.line2 = null;
        this.landmark = null;
    }

    public void change(String newLine1, String newLine2, String newLandmark, String newPincode, String newCity,
            String newDistrict, String newStateCode, String newStateName) {
        this.line1 = newLine1;
        this.line2 = newLine2;
        this.landmark = newLandmark;
        this.pincode = newPincode;
        this.city = newCity;
        this.district = newDistrict;
        this.stateCode = newStateCode;
        this.stateName = newStateName;
    }

    public void markCommunication(boolean value) {
        this.communication = value;
    }

    /** True when the street, landmark or pincode differ from the given values. */
    public boolean differsFrom(String otherLine1, String otherLine2, String otherLandmark, String otherPincode) {
        return !java.util.Objects.equals(line1, otherLine1) || !java.util.Objects.equals(line2, otherLine2)
                || !java.util.Objects.equals(landmark, otherLandmark) || !java.util.Objects.equals(pincode, otherPincode);
    }
}
