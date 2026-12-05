package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.conduct.CustomerIntents;
import in.secureedge.lending.platform.common.conduct.CustomerIntents.Intent;
import in.secureedge.lending.platform.common.conduct.RecoveryConduct;
import in.secureedge.lending.platform.communication.conversation.ScriptService;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Keyword intents (WhatsApp bot fallback) and recovery-conduct checks (Blueprint 16.5). */
class CustomerIntentsTest {

    @Test
    void readsIntents() {
        assertThat(CustomerIntents.read("I want to talk to an agent").intent()).isEqualTo(Intent.HUMAN);
        assertThat(CustomerIntents.read("मुझे अधिकारी से बात करनी है").intent()).isEqualTo(Intent.HUMAN);
        assertThat(CustomerIntents.read("Please stop calling me").intent()).isEqualTo(Intent.STOP_CALLS);
        assertThat(CustomerIntents.read("STOP").intent()).isEqualTo(Intent.STOP_WHATSAPP);
        assertThat(CustomerIntents.read("this is not my loan").intent()).isEqualTo(Intent.DISPUTE);
        assertThat(CustomerIntents.read("I am being harassed, complaint").intent()).isEqualTo(Intent.COMPLAINT);
        assertThat(CustomerIntents.read("send the upi link").intent()).isEqualTo(Intent.PAY);
        assertThat(CustomerIntents.read("hi").intent()).isEqualTo(Intent.HELP);
        assertThat(CustomerIntents.read("ok").intent()).isEqualTo(Intent.UNKNOWN);
        assertThat(CustomerIntents.read(null).intent()).isEqualTo(Intent.UNKNOWN);
        var p = CustomerIntents.read("PROMISE 15/01/2027 12,500");
        assertThat(p.intent()).isEqualTo(Intent.PROMISE);
        assertThat(p.ptpDate()).isEqualTo(LocalDate.of(2027, 1, 15));
        assertThat(p.ptpAmount()).isEqualByComparingTo(new BigDecimal("12500"));
        assertThat(CustomerIntents.read("will pay on 2027-02-01 amount 3000.50").ptpAmount()).isEqualByComparingTo("3000.50");
        assertThat(CustomerIntents.read("promise 45-13-2027 100").intent()).as("invalid date is not a promise").isNotEqualTo(Intent.PROMISE);
    }

    @Test
    void flagsRecoveryConduct() {
        assertThat(RecoveryConduct.violations("Pay today or we will file a police case")).contains("threat of arrest / police action");
        assertThat(RecoveryConduct.violations("You will be sent to jail")).containsExactly("threat of arrest / police action");
        assertThat(RecoveryConduct.violations("We are informing your employer")).contains("contacting third parties");
        assertThat(RecoveryConduct.violations("Shameless people like you")).contains("abusive language");
        assertThat(RecoveryConduct.violations("Pay or else you will regret")).contains("intimidation");
        assertThat(RecoveryConduct.violations("You will never get a loan again")).contains("misleading statement about credit access");
        assertThat(RecoveryConduct.violations("Your EMI is due on Monday")).isEmpty();
        assertThat(RecoveryConduct.violations(null)).isEmpty();
    }

    @Test
    void scriptChecks() {
        assertThat(ScriptService.check("REMINDER", "{disclosure} EMI {amount} due {dueDate}. {optOut}")).isEmpty();
        assertThat(ScriptService.check("RECOVERY", "{disclosure} Overdue {amount}. {optOut}"))
                .anyMatch(x -> x.contains("grievance"));
        assertThat(ScriptService.check("REMINDER", "Hello {name}, {optOut} {disclosure}")).anyMatch(x -> x.contains("must start"));
        assertThat(ScriptService.check("REMINDER", "{disclosure} {secret} {optOut}")).anyMatch(x -> x.contains("unknown placeholder"));
        assertThat(ScriptService.check("REMINDER", "{disclosure} Pay or you go to jail {optOut}")).anyMatch(x -> x.contains("conduct"));
    }
}
