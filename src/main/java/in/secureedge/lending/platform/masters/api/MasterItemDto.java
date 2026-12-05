package in.secureedge.lending.platform.masters.api;

/** Generic dropdown item. {@code id} is set for branches, null for code-based lookups. */
public record MasterItemDto(Long id, String code, String label) {
}
