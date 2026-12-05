package in.secureedge.lending.los.documents.repository;

import in.secureedge.lending.los.documents.model.ChecklistItem;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChecklistItemRepository extends JpaRepository<ChecklistItem, Long> {

    @Query("select c from ChecklistItem c where c.active = true and (c.productCode is null or c.productCode = :product) "
            + "order by c.sortOrder")
    List<ChecklistItem> findApplicable(String product);
}
