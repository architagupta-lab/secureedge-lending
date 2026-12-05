/**
 * LOS stage 3: document collection (Blueprint 4.1 stage 3). Owns the product/role document
 * checklist (cfg_document_checklist) and the rule "all mandatory documents verified" that moves an
 * application DOCS_PENDING -> CREDIT_ASSESSMENT. File handling (scan, storage, review) is delegated
 * to platform.document.
 */
@ApplicationModule(displayName = "LOS Documents")
package in.secureedge.lending.los.documents;

import org.springframework.modulith.ApplicationModule;
