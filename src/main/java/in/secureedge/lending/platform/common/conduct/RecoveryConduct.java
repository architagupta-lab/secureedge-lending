package in.secureedge.lending.platform.common.conduct;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Fair Practices Code / RBI recovery-conduct phrases (Blueprint 16.5: no threats, no false statements, no contacting
 * relatives or employers). Used to reject call scripts and templates before approval and to flag call transcripts.
 * The list is deliberately conservative; compliance extends it through configuration of scripts, not by editing code.
 */
public final class RecoveryConduct {

    private static final List<Rule> BANNED = List.of(
            p("\\b(arrest|jail|prison|police case|fir)\\b", "threat of arrest / police action"),
            p("\\b(we will|will) (come|visit) (to )?your (home|house|office) (and|to) (shame|embarrass)", "threat of public shaming"),
            p("\\b(inform|tell|call|contact)(ing)? (your )?(family|relatives|neighbou?rs|employer|colleagues|friends)\\b",
                    "contacting third parties"),
            p("\\b(seize|confiscate|take away) (your )?(house|home|property|vehicle) (today|tomorrow|immediately)\\b",
                    "false statement of immediate seizure"),
            p("\\b(blacklist(ed)?|never get (a )?loan again)\\b", "misleading statement about credit access"),
            p("\\b(idiot|cheat|fraud(ster)?|shameless|liar)\\b", "abusive language"),
            p("\\b(or else|you will regret|consequences will be)\\b", "intimidation"));

    private record Rule(Pattern pattern, String reason) {
    }

    private RecoveryConduct() {
    }

    private static Rule p(String regex, String reason) {
        return new Rule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE), reason);
    }

    /** @return the human-readable reasons the text breaches recovery conduct (empty when clean) */
    public static List<String> violations(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String t = text.toLowerCase(Locale.ROOT);
        for (Rule r : BANNED) {
            if (r.pattern().matcher(t).find()) {
                out.add(r.reason());
            }
        }
        return out;
    }
}
