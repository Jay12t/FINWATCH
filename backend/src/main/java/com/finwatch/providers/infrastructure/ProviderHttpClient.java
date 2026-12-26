package com.finwatch.providers.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.providers.application.ProviderException;
import com.finwatch.providers.application.ProviderException.Problem;
import com.finwatch.providers.application.ProviderHealth;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * The one way out to a provider. It keeps to the provider's rate limit, repeats a read that failed for a
 * passing reason, and stops asking for a while when the provider keeps failing. Requests, answers and
 * tokens are never logged.
 */
@Component
@EnableConfigurationProperties(ProviderSettings.class)
public class ProviderHttpClient implements ProviderHealth {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_BYTES = 2_000_000;
    private static final int ATTEMPTS = 3;
    private static final int FAILURES_BEFORE_PAUSE = 5;
    private static final Duration PAUSE = Duration.ofSeconds(60);
    private static final Duration LONGEST_WAIT = Duration.ofSeconds(3);
    private static final int DEFAULT_REQUESTS_PER_MINUTE = 60;

    private static final Executor LATER = CompletableFuture.delayedExecutor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);

    private final HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final Map<String, Condition> conditions = new ConcurrentHashMap<>();
    private final ProviderSettings settings;
    private final ObjectMapper json;

    public ProviderHttpClient(ProviderSettings settings, ObjectMapper json) {
        this.settings = settings;
        this.json = json;
    }

    @Override
    public boolean isAnswering(String providerCode) {
        return condition(providerCode).waitFor(System.nanoTime()).isZero();
    }

    public JsonNode get(String providerCode, URI address, String accessToken) {
        return send(providerCode, HttpRequest.newBuilder(address)
                .header("Authorization", "Bearer " + accessToken).GET(), true);
    }

    /** Only {@code repeatable} requests are tried again, because the others might take effect twice. */
    public JsonNode send(String providerCode, HttpRequest.Builder builder, boolean repeatable) {
        HttpRequest request = builder.timeout(TIMEOUT).header("Accept", "application/json").build();
        ProviderSettings.Provider provider = settings.find(providerCode).orElseThrow(() ->
                new ProviderException(Problem.UNAVAILABLE, providerCode + " is not configured"));
        if (!provider.allows(request.uri())) {
            throw new ProviderException(Problem.UNUSABLE_ANSWER, providerCode + " gave an address that is not its own");
        }
        Condition condition = condition(providerCode);
        if (!condition.waitFor(System.nanoTime()).isZero()) {
            throw new ProviderException(Problem.UNAVAILABLE, providerCode + " is not being asked for now");
        }
        for (int attempt = 1; ; attempt++) {
            pause(condition.nextTurn(System.nanoTime()), providerCode);
            Duration retryAfter = null;
            Problem problem;
            try {
                HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = response.body()) {
                    // The request timeout ends with the headers, so a slow body needs its own.
                    LATER.execute(() -> closeQuietly(body));
                    byte[] bytes = body.readNBytes(MAX_BYTES + 1);
                    int status = response.statusCode();
                    if (status / 100 == 2) {
                        condition.succeeded();
                        return read(providerCode, bytes);
                    }
                    problem = switch (status) {
                        case 401 -> Problem.AUTHORIZATION_ENDED;
                        case 429 -> Problem.RATE_LIMITED;
                        case 500, 502, 503, 504 -> Problem.UNAVAILABLE;
                        default -> Problem.REFUSED;
                    };
                    retryAfter = retryAfter(response);
                }
            } catch (IOException exception) {
                problem = Problem.UNAVAILABLE;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new ProviderException(Problem.UNAVAILABLE, "Interrupted while asking " + providerCode);
            }
            boolean passing = problem == Problem.UNAVAILABLE || problem == Problem.RATE_LIMITED;
            Duration wait = retryAfter != null ? retryAfter
                    : Duration.ofMillis((200L << attempt) + ThreadLocalRandom.current().nextLong(200));
            if (!repeatable || !passing || attempt == ATTEMPTS || wait.compareTo(LONGEST_WAIT) > 0) {
                condition.failed(problem, retryAfter, System.nanoTime());
                throw new ProviderException(problem, providerCode + " answered with a problem: " + problem);
            }
            pause(wait, providerCode);
        }
    }

    private static void closeQuietly(InputStream body) {
        try {
            body.close();
        } catch (IOException ignored) {
            // Already closed.
        }
    }

    private JsonNode read(String providerCode, byte[] body) {
        try {
            if (body.length > MAX_BYTES) {
                throw new IOException("too large");
            }
            return json.readTree(body);
        } catch (IOException exception) {
            throw new ProviderException(Problem.UNUSABLE_ANSWER, providerCode + " sent an answer that cannot be read");
        }
    }

    private static Duration retryAfter(HttpResponse<?> response) {
        return response.headers().firstValue("Retry-After")
                .filter(value -> value.matches("[0-9]{1,5}"))
                .map(value -> Duration.ofSeconds(Long.parseLong(value)))
                .orElse(null);
    }

    private static void pause(Duration wait, String providerCode) {
        if (wait.compareTo(LONGEST_WAIT) > 0) {
            throw new ProviderException(Problem.RATE_LIMITED, "Too many requests are waiting for " + providerCode);
        }
        try {
            Thread.sleep(wait);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ProviderException(Problem.UNAVAILABLE, "Interrupted while waiting for " + providerCode);
        }
    }

    private Condition condition(String providerCode) {
        return conditions.computeIfAbsent(providerCode, code -> new Condition(settings.find(code)
                .map(ProviderSettings.Provider::requestsPerMinute).orElse(DEFAULT_REQUESTS_PER_MINUTE)));
    }

    /** One provider's recent behaviour, on this server. */
    private static final class Condition {
        private static final long MINUTE = Duration.ofMinutes(1).toNanos();
        private final int perMinute;
        private double tokens;
        private long filledAt = System.nanoTime();
        private int failures;
        private Long pausedUntil;

        private Condition(int perMinute) {
            this.perMinute = perMinute;
            this.tokens = perMinute;
        }

        /** Takes one turn, and says how long to wait for it. */
        private synchronized Duration nextTurn(long now) {
            tokens = Math.min(perMinute, tokens + (double) (now - filledAt) * perMinute / MINUTE);
            filledAt = now;
            Duration wait = tokens >= 1 ? Duration.ZERO : Duration.ofNanos((long) ((1 - tokens) * MINUTE / perMinute));
            if (wait.compareTo(LONGEST_WAIT) <= 0) {
                tokens--;
            }
            return wait;
        }

        private synchronized Duration waitFor(long now) {
            return pausedUntil == null || pausedUntil - now <= 0 ? Duration.ZERO : Duration.ofNanos(pausedUntil - now);
        }

        private synchronized void succeeded() {
            failures = 0;
            pausedUntil = null;
        }

        private synchronized void failed(Problem problem, Duration retryAfter, long now) {
            if (problem == Problem.RATE_LIMITED) {
                pausedUntil = now + (retryAfter == null ? PAUSE : retryAfter).toNanos();
            } else if (problem == Problem.UNAVAILABLE && ++failures >= FAILURES_BEFORE_PAUSE) {
                pausedUntil = now + PAUSE.toNanos();
            }
        }
    }
}
