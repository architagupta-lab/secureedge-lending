package in.secureedge.lending.platform.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/** Permission string MODULE:ACTION, e.g. LOS_APPLICATION:CREATE (Blueprint 3). */
@Getter
@Entity
@Table(name = "sec_permission")
public class Permission {

    @Id
    private Long id;

    @Column(nullable = false, unique = true)
    private String code;

    private String description;

    protected Permission() {
    }
}
