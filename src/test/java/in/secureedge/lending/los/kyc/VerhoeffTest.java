package in.secureedge.lending.los.kyc;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.los.kyc.model.Verhoeff;
import org.junit.jupiter.api.Test;

class VerhoeffTest {

    @Test
    void knownVerhoeffNumbersAndTypos() {
        assertThat(Verhoeff.isValid("2363")).isTrue();       // the textbook example: 236 + check digit 3
        assertThat(Verhoeff.isValid("2364")).isFalse();      // wrong check digit
        assertThat(Verhoeff.isValid("2633")).isFalse();      // transposed digits
        assertThat(Verhoeff.isValid("")).isFalse();
        assertThat(Verhoeff.isValid("23a3")).isFalse();
    }

    @Test
    void aadhaarShapeAndChecksum() {
        String valid = withCheckDigit("23456789012");
        assertThat(Verhoeff.isValidAadhaar(valid)).isTrue();
        assertThat(Verhoeff.isValidAadhaar(valid.substring(0, 11) + (valid.charAt(11) == '0' ? '1' : '0'))).isFalse();
        assertThat(Verhoeff.isValidAadhaar(withCheckDigit("12345678901"))).as("first digit must be 2-9").isFalse();
        assertThat(Verhoeff.isValidAadhaar("2345678901")).as("12 digits").isFalse();
        assertThat(Verhoeff.isValidAadhaar(null)).isFalse();
    }

    static String withCheckDigit(String base) {
        for (int d = 0; d <= 9; d++) {
            if (Verhoeff.isValid(base + d)) {
                return base + d;
            }
        }
        throw new IllegalStateException();
    }
}
