package in.secureedge.lending.los.kyc;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.los.kyc.model.NameMatcher;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Golden name-matching cases. Compliance/ops can add rows; ranges keep tests stable but meaningful. */
class NameMatcherTest {

    @ParameterizedTest(name = "{0} vs {1} -> [{2},{3}] ({4})")
    @CsvFileSource(resources = "/golden/name_match.csv")
    void scoresWithinExpectedRange(String expected, String actual, int min, int max, String why) {
        int score = NameMatcher.score(expected, actual);
        assertThat(score).as(why + " (score " + score + ")").isBetween(min, max);
    }
}
