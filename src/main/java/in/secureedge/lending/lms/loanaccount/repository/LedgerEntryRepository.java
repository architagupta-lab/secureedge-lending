package in.secureedge.lending.lms.loanaccount.repository;

import in.secureedge.lending.lms.loanaccount.model.LedgerEntry;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    List<LedgerEntry> findByLoanAccountIdOrderByIdAsc(Long loanAccountId);

    /** Net DR - CR for a component (what the borrower owes on it; negative for EXCESS held). */
    @Query("select coalesce(sum(case when e.drCr = 'DR' then e.amount else -e.amount end), 0) from LedgerEntry e "
            + "where e.loanAccountId = :loanId and e.component = :component")
    BigDecimal net(Long loanId, String component);
}
