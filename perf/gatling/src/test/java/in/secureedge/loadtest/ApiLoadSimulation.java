package in.secureedge.loadtest;

import static io.gatling.javaapi.core.CoreDsl.StringBody;
import static io.gatling.javaapi.core.CoreDsl.constantUsersPerSec;
import static io.gatling.javaapi.core.CoreDsl.details;
import static io.gatling.javaapi.core.CoreDsl.exec;
import static io.gatling.javaapi.core.CoreDsl.forAll;
import static io.gatling.javaapi.core.CoreDsl.global;
import static io.gatling.javaapi.core.CoreDsl.jsonPath;
import static io.gatling.javaapi.core.CoreDsl.pause;
import static io.gatling.javaapi.core.CoreDsl.rampUsers;
import static io.gatling.javaapi.core.CoreDsl.randomSwitch;
import static io.gatling.javaapi.core.CoreDsl.scenario;
import static io.gatling.javaapi.http.HttpDsl.http;
import static io.gatling.javaapi.http.HttpDsl.status;

import io.gatling.javaapi.core.ChainBuilder;
import io.gatling.javaapi.core.ScenarioBuilder;
import io.gatling.javaapi.core.Simulation;
import io.gatling.javaapi.http.HttpProtocolBuilder;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Staff API load (Blueprint 14.1: p95 under 500 ms). Each virtual user signs in once, then for {@code durationSec} does a
 * realistic mix: 60% reads (current user, a master list, the application list), 25% opens one application, 15% creates a draft
 * application. The run fails when the 95th percentile of any request type (except the one-off sign-in) is 500 ms or more,
 * or when more than 1% of requests fail.
 *
 * <p>The target server must allow many sessions for the test user: start it with {@code MAX_CONCURRENT_SESSIONS=1000}
 * (the default of 1 would end each user's session when the next one signs in). Properties (-D...): baseUrl, users (50),
 * rampSec (30), durationSec (120), loginUser (maker), loginPassword, branchCode (PAT001), productCode (PL_SALARIED).
 */
public class ApiLoadSimulation extends Simulation {

    private static final String BASE = System.getProperty("baseUrl", "http://localhost:8080");
    private static final int USERS = Integer.getInteger("users", 50);
    private static final int RAMP_SEC = Integer.getInteger("rampSec", 30);
    private static final int DURATION_SEC = Integer.getInteger("durationSec", 120);
    private static final String USER = System.getProperty("loginUser", "maker");
    private static final String PASSWORD = System.getProperty("loginPassword", "Secure@123");
    private static final String BRANCH = System.getProperty("branchCode", "PAT001");
    private static final String PRODUCT = System.getProperty("productCode", "PL_SALARIED");
    private static final String API = "/api/v1";

    private final HttpProtocolBuilder protocol = http.baseUrl(BASE)
            .acceptHeader("application/json")
            .contentTypeHeader("application/json")
            .disableCaching();

    private final ChainBuilder signIn = exec(http("sign in").post(API + "/auth/login")
            .body(StringBody("{\"username\":\"" + USER + "\",\"password\":\"" + PASSWORD + "\"}"))
            .check(status().is(200), jsonPath("$.data.accessToken").saveAs("token")));

    private final ChainBuilder me = exec(http("current user").get(API + "/auth/me")
            .header("Authorization", "Bearer #{token}").check(status().is(200)));

    private final ChainBuilder master = exec(http("master list").get(API + "/masters/LOAN_PURPOSE")
            .header("Authorization", "Bearer #{token}").check(status().is(200)));

    private final ChainBuilder list = exec(http("application list").get(API + "/los/applications")
            .header("Authorization", "Bearer #{token}").check(status().is(200)));

    private final ChainBuilder open = exec(http("application list for open").get(API + "/los/applications")
            .header("Authorization", "Bearer #{token}").check(status().is(200), jsonPath("$.data.content[0].id").optional().saveAs("appId")))
            .doIf(session -> session.contains("appId")).then(
                    exec(http("open application").get(API + "/los/applications/#{appId}")
                            .header("Authorization", "Bearer #{token}").check(status().is(200))));

    private final ChainBuilder createDraft = exec(session -> session.set("pan", randomPan()).set("mobile", randomMobile()))
            .exec(http("create draft application").post(API + "/los/applications")
                    .header("Authorization", "Bearer #{token}")
                    .body(StringBody("{\"channel\":\"BRANCH\",\"productCode\":\"" + PRODUCT + "\",\"branchCode\":\"" + BRANCH
                            + "\",\"requestedAmount\":300000.00,\"tenureMonths\":36,\"purpose\":\"MEDICAL\","
                            + "\"primaryApplicant\":{\"name\":\"Load Test\",\"dob\":\"1990-04-12\",\"pan\":\"#{pan}\","
                            + "\"mobile\":\"#{mobile}\",\"email\":\"load@example.com\",\"employmentType\":\"SALARIED\","
                            + "\"monthlyIncome\":55000.00}}"))
                    .check(status().in(200, 201)));

    private final ScenarioBuilder staff = scenario("staff day")
            .exec(signIn)
            .during(Duration.ofSeconds(DURATION_SEC)).on(
                    randomSwitch().on(
                            io.gatling.javaapi.core.CoreDsl.percent(20.0).then(me),
                            io.gatling.javaapi.core.CoreDsl.percent(20.0).then(master),
                            io.gatling.javaapi.core.CoreDsl.percent(20.0).then(list),
                            io.gatling.javaapi.core.CoreDsl.percent(25.0).then(open),
                            io.gatling.javaapi.core.CoreDsl.percent(15.0).then(createDraft))
                            .exec(pause(Duration.ofMillis(300), Duration.ofMillis(1200))));

    {
        setUp(staff.injectOpen(rampUsers(USERS).during(Duration.ofSeconds(RAMP_SEC))))
                .protocols(protocol)
                .assertions(
                        global().responseTime().percentile(95).lt(500),
                        global().failedRequests().percent().lt(1.0),
                        details("current user").responseTime().percentile(95).lt(500),
                        details("master list").responseTime().percentile(95).lt(500),
                        details("application list").responseTime().percentile(95).lt(500),
                        details("open application").responseTime().percentile(95).lt(500),
                        details("create draft application").responseTime().percentile(95).lt(500));
    }

    private static String randomPan() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        StringBuilder sb = new StringBuilder("L");
        for (int i = 0; i < 4; i++) {
            sb.append((char) ('A' + r.nextInt(26)));
        }
        sb.append(String.format("%04d", r.nextInt(10_000)));
        return sb.append((char) ('A' + r.nextInt(26))).toString();
    }

    private static String randomMobile() {
        return "9" + String.format("%09d", ThreadLocalRandom.current().nextLong(1_000_000_000L));
    }
}
