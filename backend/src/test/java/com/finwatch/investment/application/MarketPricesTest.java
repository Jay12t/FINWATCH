package com.finwatch.investment.application;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MarketPricesTest {
    private final Map<String, String> feeds = new HashMap<>();
    private final Clock clock = mock(Clock.class);
    private Instant now = Instant.parse("2026-12-26T10:00:00Z");
    private int fetches;
    private final MarketPrices prices = new MarketPrices(address -> {
        fetches++;
        if (!feeds.containsKey(address)) {
            throw new IOException("offline");
        }
        return feeds.get(address).getBytes(StandardCharsets.UTF_8);
    }, "coins", "rates", "shares", clock);

    MarketPricesTest() {
        when(clock.instant()).thenAnswer(call -> now);
    }

    @Test
    void sharesOneCopyForAMinuteAndKeepsItWhenTheSourceFails() {
        feeds.put("shares", "[{\"name\":\"GCB\",\"price\":6.06,\"change\":0.06}]");
        List<Quote> first = prices.quotes(InvestmentKind.GHANA_SHARE);
        assertThat(first.getFirst().changePercent()).isEqualByComparingTo("1");
        assertThat(first.getFirst().asOf()).isEqualTo(now);
        prices.quotes(InvestmentKind.GHANA_SHARE);
        assertThat(fetches).isEqualTo(1);

        for (String broken : List.of("[]", "not json", "{\"error\":1}")) {
            feeds.put("shares", broken);
            now = now.plus(Duration.ofMinutes(1));
            assertThat(prices.quotes(InvestmentKind.GHANA_SHARE)).isEqualTo(first);
        }
        assertThat(fetches).isEqualTo(4);
    }

    @Test
    void skipsUnusablePricesAndConvertsCurrencies() {
        feeds.put("rates", "{\"bitcoin\":{\"usd\":50000,\"ghs\":600000}}");
        feeds.put("coins", "[" + coin("a", "2") + "," + coin("b", "null") + "," + coin("c", "0") + "]");

        List<Quote> quotes = prices.quotes(InvestmentKind.CRYPTO);

        assertThat(quotes).extracting(Quote::symbol).containsExactly("a");
        assertThat(quotes.getFirst().priceIn("GHS")).isEqualByComparingTo("24");
        assertThat(quotes.getFirst().priceIn("EUR")).isNull();
        assertThat(quotes.getFirst().changePercent()).isNull();
    }

    @Test
    void hasNoPricesUntilTheSourceAnswers() {
        assertThat(prices.quotes(InvestmentKind.CRYPTO)).isEmpty();
    }

    private static String coin(String id, String price) {
        return "{\"id\":\"" + id + "\",\"symbol\":\"" + id + "\",\"name\":\"" + id + "\",\"current_price\":" + price
                + ",\"price_change_percentage_24h\":null,\"last_updated\":\"2026-12-26T09:59:00Z\"}";
    }
}
