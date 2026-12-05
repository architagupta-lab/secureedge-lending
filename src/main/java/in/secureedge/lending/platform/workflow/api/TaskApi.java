package in.secureedge.lending.platform.workflow.api;

/** Work queue (wf_task). One OPEN task per entity at a time; opening a new one closes the previous. */
public interface TaskApi {

    /**
     * @param branchId   branch of the case (tasks are visible to users whose data scope covers it)
     * @param branchType approver level required (BRANCH, RO, HO) or null for any level
     */
    void open(String entityType, Long entityId, String reference, String stage, String role, String branchType,
            Long branchId, String remarks);

    /** Closes the open task of the entity, recording what was done and by whom. */
    void close(String entityType, Long entityId, String action, Long userId);
}
