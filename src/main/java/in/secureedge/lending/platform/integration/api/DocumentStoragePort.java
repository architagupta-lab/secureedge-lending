package in.secureedge.lending.platform.integration.api;

/**
 * Binary storage for documents (local encrypted filesystem now; S3/MinIO or the bank's DMS later
 * behind the same port). Keys are random and never derived from customer data.
 */
public interface DocumentStoragePort {

    /** Stores the content and returns the storage key to keep in doc_document. */
    String put(byte[] content);

    byte[] get(String storageKey);

    /**
     * Removes the blob for good. Used only for DPDP erasure once the retention period is over; nothing else deletes.
     * A key that is already gone is not an error.
     */
    void delete(String storageKey);
}
