package in.secureedge.lending.platform.workflow.repository;

import in.secureedge.lending.platform.workflow.model.Task;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;

public interface TaskRepository extends JpaRepository<Task, Long> {

    List<Task> findByEntityTypeAndEntityIdAndStatus(String entityType, Long entityId, String status);

    /** Open tasks for these roles at this approver level (or any level) in these branches. */
    @Query("""
            select t from Task t where t.status = 'OPEN' and t.assignedRole in :roles
              and (t.assignedBranchType is null or t.assignedBranchType = :branchType)
              and (:allBranches = true or t.branchId in :branchIds)
            order by t.dueAt, t.id""")
    List<Task> findQueue(Collection<String> roles, String branchType, boolean allBranches, Collection<Long> branchIds);

    /** A supervisor's view of a role's queue: any approver level, inside the data scope. */
    @Query("""
            select t from Task t where t.status = 'OPEN' and t.assignedRole = :role
              and (:allBranches = true or t.branchId in :branchIds)
            order by t.dueAt, t.id""")
    List<Task> findRoleQueue(@Param("role") String role, @Param("allBranches") boolean allBranches,
            @Param("branchIds") Collection<Long> branchIds);

    /** Atomic claim: only an open, unclaimed task is taken (two people clicking at once: one wins). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update versioned Task t set t.assignedUser = :user, t.claimedAt = :now where t.id = :id and t.status = 'OPEN' and t.assignedUser is null")
    int claim(@Param("id") Long id, @Param("user") Long user, @Param("now") Instant now);

    /** Atomic release by the current assignee. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update versioned Task t set t.assignedUser = null, t.claimedAt = null where t.id = :id and t.status = 'OPEN' and t.assignedUser = :user")
    int release(@Param("id") Long id, @Param("user") Long user);

    /** Supervisor move of an open task to another user (or hand it back with null). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update versioned Task t set t.assignedUser = :user, t.claimedAt = :now where t.id = :id and t.status = 'OPEN'")
    int assign(@Param("id") Long id, @Param("user") Long user, @Param("now") Instant now);
}
