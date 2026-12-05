package in.secureedge.lending.platform.masters.repository;

import in.secureedge.lending.platform.masters.model.Branch;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BranchRepository extends JpaRepository<Branch, Long> {

    Optional<Branch> findByCodeAndActiveTrue(String code);

    List<Branch> findByActiveTrueOrderByCode();

    List<Branch> findAllByOrderByTypeAscCodeAsc();

    boolean existsByCode(String code);

    Optional<Branch> findByCode(String code);

    /** Recursive walk down the hierarchy from the given branch. */
    @Query(value = """
            with recursive tree as (
              select id from mst_branch where id = :rootId
              union all
              select b.id from mst_branch b join tree t on b.parent_id = t.id
            )
            select id from tree""", nativeQuery = true)
    List<Long> findSubtreeIds(Long rootId);
}
