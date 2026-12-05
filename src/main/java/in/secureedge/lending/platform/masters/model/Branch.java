package in.secureedge.lending.platform.masters.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/** Branch hierarchy node (mst_branch). parent_id builds BRANCH -> RO -> HO. */
@Getter
@Entity
@Table(name = "mst_branch")
public class Branch extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String code;

    @Column(nullable = false)
    private String name;

    private String ifsc;

    @Column(nullable = false)
    private String type;

    @Column(name = "parent_id")
    private Long parentId;

    @Column(nullable = false)
    private boolean active;

    protected Branch() {
    }

    public Branch(String code, String name, String ifsc, String type, Long parentId) {
        this.code = code;
        this.type = type;
        this.active = true;
        update(name, ifsc, parentId, true);
    }

    public void update(String name, String ifsc, Long parentId, boolean active) {
        this.name = name;
        this.ifsc = ifsc;
        this.parentId = parentId;
        this.active = active;
    }
}
