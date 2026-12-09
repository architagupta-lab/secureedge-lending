package in.secureedge.lending.platform.masters.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * Pincode master (mst_pincode, task 38): fills city / district / state on addresses and tells LOS whether the bank
 * lends there. {@code serviceable} is the bank's footprint (direct admin edit); {@code negativeArea} blocks new
 * applications and changes only through an approved {@link PincodeChange}.
 */
@Getter
@Entity
@Table(name = "mst_pincode")
public class Pincode extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, updatable = false)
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
    private boolean serviceable;

    @Column(name = "negative_area", nullable = false)
    private boolean negativeArea;

    @Column(name = "negative_reason")
    private String negativeReason;

    @Column(nullable = false)
    private boolean active;

    protected Pincode() {
    }

    public Pincode(String pincode, String city, String district, String stateCode, String stateName, boolean serviceable) {
        this.pincode = pincode;
        this.active = true;
        update(city, district, stateCode, stateName, serviceable, true);
    }

    public final void update(String newCity, String newDistrict, String newStateCode, String newStateName,
            boolean newServiceable, boolean newActive) {
        this.city = newCity;
        this.district = newDistrict;
        this.stateCode = newStateCode;
        this.stateName = newStateName;
        this.serviceable = newServiceable;
        this.active = newActive;
    }

    /** Only called when a {@link PincodeChange} is approved. */
    public void markNegative(boolean negative, String reason) {
        this.negativeArea = negative;
        this.negativeReason = negative ? reason : null;
    }

    public void deactivate() {
        this.active = false;
    }
}
