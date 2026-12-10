package in.secureedge.lending.platform.customer.api;

/** Address input (task 38): type CURRENT / PERMANENT / OFFICE; city and state come from the pincode master. */
public record AddressData(String type, String line1, String line2, String landmark, String pincode) {

    @Override
    public String toString() {
        return "AddressData[type=" + type + ", pincode=" + pincode + "]";
    }
}
