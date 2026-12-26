package com.finwatch.providers;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationAnswer;
import com.finwatch.providers.application.FinancialDataProvider.AuthorizationRequest;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderGrant;
import com.finwatch.providers.infrastructure.OAuth2Client;
import com.finwatch.providers.infrastructure.ProviderHttpClient;
import com.finwatch.providers.infrastructure.ProviderSettings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** The server here answers on this computer only, and stands in for no real institution. */
class ProviderHttpClientTest {
    private record Answer(int status, String body, String retryAfter) {
    }

    private final Deque<Answer> answers = new ArrayDeque<>();
    private final List<String> requests = new ArrayList<>();
    private HttpServer server;
    private URI address;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("Authorization") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Answer answer = answers.size() > 1 ? answers.poll() : answers.peek();
            if (answer.retryAfter() != null) {
                exchange.getResponseHeaders().add("Retry-After", answer.retryAfter());
            }
            byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        address = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void repeatsAReadThatFailedForAPassingReason() {
        answers.add(new Answer(503, "", null));
        answers.add(new Answer(429, "", "0"));
        answers.add(new Answer(200, "{\"ok\":true}", null));

        assertThat(client(null, 60).get("test", address, "token").path("ok").asBoolean()).isTrue();
        assertThat(requests).hasSize(3).allMatch(request -> request.startsWith("GET Bearer token"));
    }

    @Test
    void neverRepeatsWhatMightTakeEffectTwice() {
        answers.add(new Answer(503, "", null));
        assertThat(problem(() -> client(null, 60).send("test",
                HttpRequest.newBuilder(address).POST(HttpRequest.BodyPublishers.noBody()), false)))
                .isEqualTo(Problem.UNAVAILABLE);
        assertThat(requests).hasSize(1);
    }

    @Test
    void doesNotRepeatARefusal() {
        ProviderHttpClient client = client(null, 60);
        answers.add(new Answer(401, "", null));
        assertThat(problem(() -> client.get("test", address, "t"))).isEqualTo(Problem.AUTHORIZATION_ENDED);
        answers.clear();
        answers.add(new Answer(403, "", null));
        assertThat(problem(() -> client.get("test", address, "t"))).isEqualTo(Problem.REFUSED);
        assertThat(requests).hasSize(2);
        assertThat(client.isAnswering("test")).isTrue();
    }

    @Test
    void waitsAsLongAsTheProviderAsksAndAsksNothingUntilThen() {
        ProviderHttpClient client = client(null, 60);
        answers.add(new Answer(429, "", "120"));
        assertThat(problem(() -> client.get("test", address, "t"))).isEqualTo(Problem.RATE_LIMITED);
        assertThat(client.isAnswering("test")).isFalse();
        assertThat(client.isAnswering("another")).isTrue();
        assertThat(problem(() -> client.get("test", address, "t"))).isEqualTo(Problem.UNAVAILABLE);
        assertThat(requests).hasSize(1);
    }

    @Test
    void stopsAskingAProviderThatKeepsFailing() {
        ProviderHttpClient client = client(null, 600);
        answers.add(new Answer(500, "", null));
        for (int failure = 0; failure < 5; failure++) {
            assertThat(client.isAnswering("test")).isTrue();
            problem(() -> client.send("test", HttpRequest.newBuilder(address).GET(), false));
        }
        assertThat(client.isAnswering("test")).isFalse();
        problem(() -> client.send("test", HttpRequest.newBuilder(address).GET(), false));
        assertThat(requests).hasSize(5);
    }

    @Test
    void keepsToTheRateLimit() {
        ProviderHttpClient client = client(null, 2);
        answers.add(new Answer(200, "{}", null));
        client.get("test", address, "t");
        client.get("test", address, "t");
        assertThat(problem(() -> client.get("test", address, "t"))).isEqualTo(Problem.RATE_LIMITED);
        assertThat(requests).hasSize(2);
    }

    @Test
    void sendsNothingToAnAddressThatIsNotTheProviders() {
        answers.add(new Answer(200, "{}", null));
        ProviderHttpClient client = client(null, 60);
        assertThat(problem(() -> client.get("test", URI.create("https://127.0.0.1:1/"), "t")))
                .isEqualTo(Problem.UNUSABLE_ANSWER);
        assertThat(problem(() -> client.get("unknown", address, "t"))).isEqualTo(Problem.UNAVAILABLE);
        assertThat(requests).isEmpty();
    }

    @Test
    void refusesAnswersItCannotReadOrThatAreTooLarge() {
        ProviderHttpClient client = client(null, 60);
        answers.add(new Answer(200, "<html>", null));
        assertThat(problem(() -> client.get("test", address, "t"))).isEqualTo(Problem.UNUSABLE_ANSWER);
        answers.clear();
        answers.add(new Answer(200, "\"" + "x".repeat(2_000_001) + "\"", null));
        assertThat(problem(() -> client.get("test", address, "t"))).isEqualTo(Problem.UNUSABLE_ANSWER);
    }

    @Test
    void followsTheAuthorizationCodeFlow() {
        OAuth2Client oauth = oauth("https://bank.test");
        URI page = oauth.authorizationPage("test", new AuthorizationRequest(
                null, Set.of(), URI.create("https://finwatch.test/accounts/connected"), "st&te", "challenge"), "a b");
        assertThat(page.toString()).startsWith(address + "authorize?response_type=code&client_id=client")
                .contains("state=st%26te", "scope=a%20b", "code_challenge=challenge", "code_challenge_method=S256",
                        "redirect_uri=https%3A%2F%2Ffinwatch.test%2Faccounts%2Fconnected");

        answers.add(new Answer(200, "{\"access_token\":\"one\",\"token_type\":\"Bearer\",\"expires_in\":300,"
                + "\"refresh_token\":\"again\"}", null));
        ProviderGrant grant = oauth.exchange("test", answer("https://bank.test"));
        assertThat(grant.accessToken()).isEqualTo("one");
        assertThat(grant.refreshToken()).isEqualTo("again");
        assertThat(grant.expiresAt()).isNotNull();
        assertThat(grant.toString()).doesNotContain("one", "again");
        assertThat(requests.getFirst()).startsWith("POST Basic ")
                .contains("grant_type=authorization_code", "code=the-code", "code_verifier=verifier");

        answers.clear();
        answers.add(new Answer(200, "{\"access_token\":\"two\",\"token_type\":\"bearer\"}", null));
        ProviderGrant renewed = oauth.refresh("test", grant);
        assertThat(renewed.accessToken()).isEqualTo("two");
        assertThat(renewed.refreshToken()).isEqualTo("again");

        oauth.revoke("test", renewed);
        assertThat(requests.getLast()).contains("token=again");
    }

    @Test
    void refusesAnAnswerFromSomeoneElseAndUnusableTokens() {
        assertThat(problem(() -> oauth("https://bank.test").exchange("test", answer("https://other.test"))))
                .isEqualTo(Problem.REFUSED);
        assertThat(problem(() -> oauth("https://bank.test").exchange("test", answer(null)))).isEqualTo(Problem.REFUSED);
        assertThat(requests).isEmpty();

        answers.add(new Answer(200, "{\"access_token\":\"one\",\"token_type\":\"mac\"}", null));
        assertThat(problem(() -> oauth(null).exchange("test", answer(null)))).isEqualTo(Problem.UNUSABLE_ANSWER);

        answers.clear();
        answers.add(new Answer(400, "{\"error\":\"invalid_grant\"}", null));
        assertThat(problem(() -> oauth(null).refresh("test", new ProviderGrant("a", "b", null, null))))
                .isEqualTo(Problem.AUTHORIZATION_ENDED);
        assertThat(problem(() -> oauth(null).refresh("test", new ProviderGrant("a", null, null, null))))
                .isEqualTo(Problem.AUTHORIZATION_ENDED);
    }

    private static AuthorizationAnswer answer(String issuer) {
        return new AuthorizationAnswer(
                "the-code", issuer, URI.create("https://finwatch.test/accounts/connected"), "verifier");
    }

    private ProviderHttpClient client(String issuer, int perMinute) {
        return new ProviderHttpClient(settings(issuer, perMinute), new ObjectMapper());
    }

    private OAuth2Client oauth(String issuer) {
        return new OAuth2Client(settings(issuer, 60), client(issuer, 60));
    }

    private ProviderSettings settings(String issuer, int perMinute) {
        return new ProviderSettings(Map.of("test", new ProviderSettings.Provider(
                address, address.resolve("authorize"), address.resolve("token"), address.resolve("revoke"),
                issuer, "client", "secret", null, perMinute)));
    }

    private static Problem problem(Supplier<?> call) {
        return catchThrowableOfType(ProviderException.class, call::get).problem();
    }
}
