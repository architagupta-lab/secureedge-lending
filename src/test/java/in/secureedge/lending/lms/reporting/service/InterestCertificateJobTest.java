package in.secureedge.lending.lms.reporting.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import in.secureedge.lending.platform.batch.api.MonthEndApi;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** N6: the certificate job only has work for the March year-end (or its April catch-up) and uses that financial year. */
class InterestCertificateJobTest {

    private final CustomerDocumentService documents = mock(CustomerDocumentService.class);
    private final MonthEndApi monthEnd = mock(MonthEndApi.class);
    private final InterestCertificateJob job = new InterestCertificateJob(documents, monthEnd);

    @Test
    void runsAfterTheOtherEndOfDayJobs() {
        assertThat(job.order()).isGreaterThan(118);
        assertThat(job.name()).isEqualTo("InterestCertificateJob");
    }

    @Test
    void hasNothingToDoOutsideMarch() {
        LocalDate d = LocalDate.of(2027, 7, 31);
        when(monthEnd.asOf("InterestCertificateJob", d)).thenReturn(d);
        assertThat(job.items(d)).isEmpty();
        verifyNoInteractions(documents);
    }

    @Test
    void hasNothingToDoWhenNoMonthEndIsDue() {
        LocalDate d = LocalDate.of(2027, 4, 10);
        when(monthEnd.asOf("InterestCertificateJob", d)).thenReturn(null);
        assertThat(job.items(d)).isEmpty();
        verifyNoInteractions(documents);
    }

    @Test
    void listsLoansOnThirtyFirstMarchAndOnTheAprilCatchUp() {
        when(documents.loansWithInterestPaid(2027)).thenReturn(List.of(5L, 9L));
        LocalDate yearEnd = LocalDate.of(2027, 3, 31);
        when(monthEnd.asOf("InterestCertificateJob", yearEnd)).thenReturn(yearEnd);
        assertThat(job.items(yearEnd)).containsExactly(5L, 9L);
        LocalDate catchUp = LocalDate.of(2027, 4, 1);
        when(monthEnd.asOf("InterestCertificateJob", catchUp)).thenReturn(yearEnd);
        assertThat(job.items(catchUp)).containsExactly(5L, 9L);
    }

    @Test
    void issuesTheCertificateOfTheFinancialYearEndingInTheBusinessDatesYear() {
        job.process(5L, LocalDate.of(2027, 3, 31));
        verify(documents).issueInterestCertificate(5L, 2027);
        job.process(9L, LocalDate.of(2027, 4, 1));
        verify(documents).issueInterestCertificate(9L, 2027);
        verify(documents, org.mockito.Mockito.times(2)).issueInterestCertificate(org.mockito.ArgumentMatchers.anyLong(), anyInt());
    }
}
