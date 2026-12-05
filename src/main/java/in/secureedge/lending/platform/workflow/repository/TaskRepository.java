package in.secureedge.lending.platform.workflow.repository;

import in.secureedge.lending.platform.workflow.model.Task;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TaskRepository extends JpaRepository<Task, Long> {

    List<Task> findByEntityTypeAndEntityIdAndStatus(String entityType, Long entityId, String status);

    /** Open tasks for these roles at this approver level (or any level) in these branches. */
    @Query("""
            select t from Task t where t.status = 'OPEN' and t.assignedRole in :roles
              and (t.assignedBranchType is null or t.assignedBranchType = :branchType)
              and (:allBranches = true or t.branchId in :branchIds)
            order by t.dueAt, t.id""")
    List<Task> findQueue(Collection<String> roles, String branchType, boolean allBranches, Collection<Long> branchIds);
}
