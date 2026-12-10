package in.secureedge.lending.platform.masters.api;

/** type: BRANCH, RO (regional office) or HO. */
public record BranchDto(Long id, String code, String name, String ifsc, String type, Long parentId, boolean active) {
}
