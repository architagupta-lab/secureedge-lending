/**
 * Workflow (Blueprint 7.1 platform/workflow, 3, 10.9): delegation of powers (cfg_delegation_matrix:
 * product x role x approver branch level -> max amount + max deviation level), and the work queue
 * (wf_task) that routes cases to the right role / level. Maker-checker checks live with each use-case.
 */
@ApplicationModule(displayName = "Workflow")
package in.secureedge.lending.platform.workflow;

import org.springframework.modulith.ApplicationModule;
