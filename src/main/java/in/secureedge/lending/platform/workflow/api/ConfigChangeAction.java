package in.secureedge.lending.platform.workflow.api;

/** What an admin change does to a configuration row. DELETE deactivates: configuration is never physically deleted. */
public enum ConfigChangeAction {
    CREATE, UPDATE, DELETE
}
