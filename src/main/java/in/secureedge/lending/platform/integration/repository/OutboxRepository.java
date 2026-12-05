package in.secureedge.lending.platform.integration.repository;

import in.secureedge.lending.platform.integration.model.OutboxMessage;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboxRepository extends JpaRepository<OutboxMessage, Long> {

    /** Ids of due messages, locked so parallel dispatchers (2+ app nodes) never send the same message twice. */
    @Query(value = """
            select id from int_outbox where status = 'PENDING' and next_attempt_at <= :now
            order by id limit 20 for update skip locked""", nativeQuery = true)
    List<Long> lockDue(Instant now);

    long countByStatus(String status);
}
