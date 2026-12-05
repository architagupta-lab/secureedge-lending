package in.secureedge.lending.platform.common.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Indian digit grouping for documents (12,34,567.89) with the rupee sign. Templates call {@code fmt.inr(x)}. */
public final class IndianFormat {

    public String inr(Object value) {
        if (value == null) {
            return "-";
        }
        BigDecimal v = value instanceof BigDecimal b ? b : new BigDecimal(value.toString());
        String plain = v.setScale(2, RoundingMode.HALF_UP).toPlainString();
        boolean neg = plain.startsWith("-");
        String[] parts = (neg ? plain.substring(1) : plain).split("\\.");
        String i = parts[0];
        StringBuilder sb = new StringBuilder();
        if (i.length() <= 3) {
            sb.append(i);
        } else {
            String head = i.substring(0, i.length() - 3);
            for (int k = 0; k < head.length(); k++) {
                if (k > 0 && (head.length() - k) % 2 == 0) {
                    sb.append(',');
                }
                sb.append(head.charAt(k));
            }
            sb.append(',').append(i.substring(i.length() - 3));
        }
        return "₹" + (neg ? "-" : "") + sb + "." + parts[1];
    }
}
