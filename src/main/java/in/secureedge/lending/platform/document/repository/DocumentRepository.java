package in.secureedge.lending.platform.document.repository;

import in.secureedge.lending.platform.document.model.Document;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DocumentRepository extends JpaRepository<Document, Long> {

    List<Document> findByOwnerTypeAndOwnerIdOrderByIdDesc(String ownerType, Long ownerId);
}
