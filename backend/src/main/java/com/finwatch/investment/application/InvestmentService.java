package com.finwatch.investment.application;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class InvestmentService {
    private static final BigDecimal HUNDRED = new BigDecimal(100);

    private final HoldingRepository holdings;
    private final MarketPrices prices;

    InvestmentService(HoldingRepository holdings, MarketPrices prices) {
        this.holdings = holdings;
        this.prices = prices;
    }

    public Portfolio portfolio(UUID tenantId) {
        Map<InvestmentKind, Map<String, Quote>> quotes = new EnumMap<>(InvestmentKind.class);
        List<Position> positions = new ArrayList<>();
        Map<String, Total> totals = new TreeMap<>();
        for (Holding holding : holdings.findAll(tenantId)) {
            Quote quote = quotes.computeIfAbsent(holding.kind(), kind -> prices.quotes(kind).stream()
                    .collect(Collectors.toMap(Quote::symbol, Function.identity(), (first, second) -> first)))
                    .get(holding.symbol());
            Position position = value(holding, quote);
            positions.add(position);
            totals.merge(holding.currency(), Total.of(position), Total::plus);
        }
        return new Portfolio(positions, List.copyOf(totals.values()));
    }

    public List<Quote> instruments(InvestmentKind kind) {
        return prices.quotes(kind);
    }

    public void add(UUID tenantId, InvestmentKind kind, String symbol, BigDecimal quantity, BigDecimal amountPaid,
                    String currency) {
        List<Quote> quotes = prices.quotes(kind);
        if (quotes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Live prices cannot be reached right now. Try again in a minute.");
        }
        Quote quote = quotes.stream().filter(item -> item.symbol().equals(symbol)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an investment from the list."));
        if (quote.priceIn(currency) == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There is no price in that currency.");
        }
        if (!holdings.create(new Holding(UUID.randomUUID(), tenantId, kind, symbol, quote.code(), quote.name(),
                quantity, amountPaid, currency))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "You already track " + quote.name() + ". Edit it to change how much you own.");
        }
    }

    public void update(UUID tenantId, UUID id, BigDecimal quantity, BigDecimal amountPaid) {
        requireFound(holdings.update(tenantId, id, quantity, amountPaid));
    }

    public void delete(UUID tenantId, UUID id) {
        requireFound(holdings.delete(tenantId, id));
    }

    private static void requireFound(boolean found) {
        if (!found) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Investment not found.");
        }
    }

    private static Position value(Holding holding, Quote quote) {
        BigDecimal price = quote == null ? null : quote.priceIn(holding.currency());
        if (price == null) {
            return new Position(holding, null, null, null, null, null, null, null);
        }
        BigDecimal value = money(holding.quantity().multiply(price));
        BigDecimal change = quote.changePercent();
        BigDecimal dayChange = null;
        if (change != null && change.compareTo(HUNDRED.negate()) > 0) {
            BigDecimal before = value.multiply(HUNDRED).divide(HUNDRED.add(change), MathContext.DECIMAL64);
            dayChange = money(value.subtract(before));
        }
        BigDecimal paid = holding.amountPaid();
        BigDecimal gain = paid == null ? null : value.subtract(paid);
        BigDecimal gainPercent = gain == null || paid.signum() == 0 ? null
                : gain.multiply(HUNDRED).divide(paid, 2, RoundingMode.HALF_EVEN);
        return new Position(holding, price, change == null ? null : change.setScale(2, RoundingMode.HALF_EVEN),
                value, dayChange, gain, gainPercent, quote.asOf());
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_EVEN);
    }

    /** Everything after the holding is null when it has no price right now. */
    public record Position(
            Holding holding, BigDecimal price, BigDecimal changePercent, BigDecimal value, BigDecimal dayChange,
            BigDecimal gain, BigDecimal gainPercent, java.time.Instant asOf) {
    }

    /** Covers priced holdings only. {@code gain} is null unless some of them say what was paid. */
    public record Total(String currency, BigDecimal value, BigDecimal dayChange, BigDecimal gain, int withoutPrice) {
        private static Total of(Position position) {
            return new Total(position.holding().currency(),
                    position.value() == null ? BigDecimal.ZERO : position.value(),
                    position.dayChange() == null ? BigDecimal.ZERO : position.dayChange(),
                    position.gain(), position.value() == null ? 1 : 0);
        }

        private Total plus(Total other) {
            return new Total(currency, value.add(other.value), dayChange.add(other.dayChange),
                    gain == null ? other.gain : other.gain == null ? gain : gain.add(other.gain),
                    withoutPrice + other.withoutPrice);
        }
    }

    public record Portfolio(List<Position> positions, List<Total> totals) {
    }
}
