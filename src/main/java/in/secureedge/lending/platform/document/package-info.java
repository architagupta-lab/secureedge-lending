/**
 * Documents (Blueprint 7.1 platform/document): upload validation (type by magic bytes, size), antivirus
 * scan, encrypted storage, SHA-256 for tamper checks, review (verify / reject) with uploader != reviewer,
 * audited downloads. Generic: owned by an (ownerType, ownerId) such as LOS_APPLICATION / 1021.
 * Business rules about WHICH documents are needed live in the owning module (e.g. los.documents).
 */
@ApplicationModule(displayName = "Document")
package in.secureedge.lending.platform.document;

import org.springframework.modulith.ApplicationModule;
