package in.secureedge.lending.los.application.service;

/**
 * Permission strings used by this module. The role -> permission mapping is in the database
 * (sec_role_permission); these are only the names.
 */
public final class LosPermissions {
    public static final String CREATE = "LOS_APPLICATION:CREATE";
    public static final String UPDATE = "LOS_APPLICATION:UPDATE";
    public static final String SUBMIT = "LOS_APPLICATION:SUBMIT";
    public static final String CANCEL = "LOS_APPLICATION:CANCEL";
    /** See own sourced applications only (BC agent, customer). */
    public static final String VIEW = "LOS_APPLICATION:VIEW";
    /** See every application in the user's branch subtree. */
    public static final String VIEW_BRANCH = "LOS_APPLICATION:VIEW_BRANCH";

    private LosPermissions() {
    }
}
