/**
 * Reports and MIS (Blueprint 13.2, 7.1 lms/reporting). Every Blueprint report is a {@code ReportDefinition}; heavy
 * reports run asynchronously (request -> job -> CSV file -> audited download). Portfolio, DPD / SMA and NPA
 * figures come from the daily snapshot (rpt_loan_snapshot, EOD #12 ReportSnapshotJob), not the OLTP tables.
 * Customer documents (statement of account, interest certificate) are on-demand PDFs. The CIC bureau file is
 * produced month-end (BureauReportingFileJob) and on request.
 */
@ApplicationModule(displayName = "LMS Reporting")
package in.secureedge.lending.lms.reporting;

import org.springframework.modulith.ApplicationModule;
