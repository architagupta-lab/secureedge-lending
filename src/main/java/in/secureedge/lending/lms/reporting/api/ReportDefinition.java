package in.secureedge.lending.lms.reporting.api;

import in.secureedge.lending.platform.common.security.UserContext;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One report (Blueprint 13.2 row). Implementations only read; the framework handles files, async and audit. */
public interface ReportDefinition {

    String code();

    String title();

    /** Blueprint frequency label (Real-time, Daily, Monthly ...). */
    String frequency();

    /** Permission required to run it (e.g. REPORT:MIS, REPORT:REGULATORY, AUDIT:VIEW). */
    String permission();

    /** Parameter names accepted (from, to, asOf, ...). */
    Set<String> parameters();

    /** branchIds null = all branches; otherwise restrict rows to these branches (requester's data scope). */
    Table run(Map<String, String> params, Set<Long> branchIds, UserContext user);

    record Table(List<String> headers, List<List<Object>> rows, Map<String, Object> summary) {
    }
}
