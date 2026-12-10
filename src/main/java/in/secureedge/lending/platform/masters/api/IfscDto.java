package in.secureedge.lending.platform.masters.api;

/** IFSC directory entry: the bank branch behind an IFSC. */
public record IfscDto(String ifsc, String bankCode, String bankName, String branchName, String address, String city,
        String district, String stateName, String micr, boolean active) {
}
