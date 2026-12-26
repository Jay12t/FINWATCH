package com.finwatch.investment.application;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.feeds.PublicFeed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Latest prices from CoinGecko and from GSE-API for the Ghana Stock Exchange. Everyone shares one copy,
 * so many readers cost the sources no more than one. A price that cannot be fetched is never made up.
 */
@Component
public class MarketPrices {
    private static final Logger LOGGER = LoggerFactory.getLogger(MarketPrices.class);
    private static final BigDecimal HUNDRED = new BigDecimal(100);

    private final Source coins;
    private final Source shares;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    @Autowired
    MarketPrices(
            PublicFeed feed,
            @Value("${finwatch.market.coins-feed}") String coinsFeed,
            @Value("${finwatch.market.coin-rates-feed}") String coinRatesFeed,
            @Value("${finwatch.market.ghana-shares-feed}") String sharesFeed) {
        this(feed, coinsFeed, coinRatesFeed, sharesFeed, Clock.systemUTC());
    }

    MarketPrices(PublicFeed feed, String coinsFeed, String coinRatesFeed, String sharesFeed, Clock clock) {
        this.clock = clock;
        // CoinGecko allows about five free requests a minute, and each refresh is two.
        coins = new Source("CoinGecko", Duration.ofMinutes(1),
                () -> readCoins(read(feed, coinsFeed), read(feed, coinRatesFeed)));
        shares = new Source("GSE-API", Duration.ofMinutes(1), () -> readShares(read(feed, sharesFeed)));
    }

    /** Empty until the source has answered once. Coins come largest first. */
    public List<Quote> quotes(InvestmentKind kind) {
        return switch (kind) {
            case CRYPTO -> coins.latest();
            case GHANA_SHARE -> shares.latest();
        };
    }

    private JsonNode read(PublicFeed feed, String address) throws IOException, InterruptedException {
        return json.readTree(feed.fetch(address));
    }

    private static List<Quote> readCoins(JsonNode coins, JsonNode ratesFeed) throws IOException {
        JsonNode bitcoin = ratesFeed.path("bitcoin");
        BigDecimal dollars = positive(bitcoin.path("usd"));
        if (!coins.isArray() || coins.isEmpty() || dollars == null) {
            throw new IOException("Unexpected coin prices");
        }
        // The price list is in dollars. One coin's price in each currency gives the rates between them.
        Map<String, BigDecimal> rates = new HashMap<>();
        bitcoin.fields().forEachRemaining(entry -> {
            BigDecimal price = positive(entry.getValue());
            if (price != null) {
                rates.put(entry.getKey().toUpperCase(Locale.ROOT), price.divide(dollars, MathContext.DECIMAL64));
            }
        });
        List<Quote> quotes = new ArrayList<>();
        for (JsonNode coin : coins) {
            BigDecimal price = positive(coin.path("current_price"));
            JsonNode change = coin.path("price_change_percentage_24h");
            if (price != null && fits(coin.path("id"), 100) && fits(coin.path("symbol"), 40)
                    && fits(coin.path("name"), 120)) {
                quotes.add(new Quote(InvestmentKind.CRYPTO, coin.path("id").asText(),
                        coin.path("symbol").asText().toUpperCase(Locale.ROOT), coin.path("name").asText(), price, "USD",
                        Map.copyOf(rates), change.isNumber() ? change.decimalValue() : null,
                        Instant.parse(coin.path("last_updated").asText())));
            }
        }
        return quotes;
    }

    private List<Quote> readShares(JsonNode shares) throws IOException {
        if (!shares.isArray() || shares.isEmpty()) {
            throw new IOException("Unexpected share prices");
        }
        List<Quote> quotes = new ArrayList<>();
        for (JsonNode share : shares) {
            BigDecimal price = positive(share.path("price"));
            if (price != null && fits(share.path("name"), 40)) {
                String code = share.path("name").asText();
                // The feed gives the change in cedis from the price before it.
                BigDecimal before = share.path("change").isNumber()
                        ? price.subtract(share.path("change").decimalValue()) : BigDecimal.ZERO;
                quotes.add(new Quote(InvestmentKind.GHANA_SHARE, code, code, code, price, "GHS",
                        Map.of("GHS", BigDecimal.ONE),
                        before.signum() <= 0 ? null : price.subtract(before).multiply(HUNDRED)
                                .divide(before, 4, RoundingMode.HALF_EVEN),
                        clock.instant()));
            }
        }
        return quotes;
    }

    private static BigDecimal positive(JsonNode number) {
        return number.isNumber() && number.decimalValue().signum() > 0 ? number.decimalValue() : null;
    }

    private static boolean fits(JsonNode text, int length) {
        return text.isTextual() && !text.asText().isBlank() && text.asText().length() <= length;
    }

    private interface Loader {
        List<Quote> load() throws IOException, InterruptedException;
    }

    /** Keeps the last good prices when the source fails. Their own time shows how old they are. */
    private final class Source {
        private final String name;
        private final Duration freshFor;
        private final Loader loader;
        private List<Quote> quotes = List.of();
        private Instant refreshAt = Instant.MIN;

        private Source(String name, Duration freshFor, Loader loader) {
            this.name = name;
            this.freshFor = freshFor;
            this.loader = loader;
        }

        private synchronized List<Quote> latest() {
            if (!clock.instant().isBefore(refreshAt)) {
                try {
                    quotes = List.copyOf(loader.load());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (IOException | RuntimeException exception) {
                    LOGGER.warn("Price source failed; source={}, exceptionType={}",
                            name, exception.getClass().getSimpleName());
                }
                refreshAt = clock.instant().plus(freshFor);
            }
            return quotes;
        }
    }
}
