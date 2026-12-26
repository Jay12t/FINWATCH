package com.finwatch.investment.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.investment.application.InvestmentKind;
import com.finwatch.investment.application.InvestmentService;
import com.finwatch.investment.application.InvestmentService.Portfolio;
import com.finwatch.investment.application.InvestmentService.Position;
import com.finwatch.investment.application.InvestmentService.Total;
import com.finwatch.investment.application.Quote;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Amounts are returned as decimal strings so JavaScript clients do not lose precision. */
@RestController
@RequestMapping("/api/v1/investments")
class InvestmentController {
    private final InvestmentService investments;

    InvestmentController(InvestmentService investments) {
        this.investments = investments;
    }

    @GetMapping
    PortfolioResponse portfolio(@AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return PortfolioResponse.from(investments.portfolio(principal.tenantId()));
    }

    @GetMapping("/instruments")
    List<InstrumentResponse> instruments(@RequestParam InvestmentKind kind) {
        return investments.instruments(kind).stream().map(InstrumentResponse::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PortfolioResponse add(
            @AuthenticationPrincipal FinwatchUserPrincipal principal, @Valid @RequestBody AddRequest request) {
        investments.add(principal.tenantId(), request.kind(), request.symbol(), request.quantity(),
                request.amountPaid(), request.currency());
        return portfolio(principal);
    }

    @PutMapping("/{id}")
    PortfolioResponse update(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateRequest request) {
        investments.update(principal.tenantId(), id, request.quantity(), request.amountPaid());
        return portfolio(principal);
    }

    @DeleteMapping("/{id}")
    PortfolioResponse delete(@AuthenticationPrincipal FinwatchUserPrincipal principal, @PathVariable UUID id) {
        investments.delete(principal.tenantId(), id);
        return portfolio(principal);
    }

    private static String plain(BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros().toPlainString();
    }

    record AddRequest(
            @NotNull InvestmentKind kind,
            @NotBlank @Size(max = 100) String symbol,
            @NotNull @Positive @Digits(integer = 16, fraction = 12) BigDecimal quantity,
            @PositiveOrZero @Digits(integer = 16, fraction = 8) BigDecimal amountPaid,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency) {
    }

    record UpdateRequest(
            @NotNull @Positive @Digits(integer = 16, fraction = 12) BigDecimal quantity,
            @PositiveOrZero @Digits(integer = 16, fraction = 8) BigDecimal amountPaid) {
    }

    record InstrumentResponse(
            InvestmentKind kind, String symbol, String code, String name, String price, String currency,
            Set<String> currencies, String changePercent, Instant asOf) {
        private static InstrumentResponse from(Quote quote) {
            return new InstrumentResponse(quote.kind(), quote.symbol(), quote.code(), quote.name(),
                    plain(quote.price()), quote.currency(), quote.rates().keySet(),
                    plain(quote.changePercent()), quote.asOf());
        }
    }

    record HoldingResponse(
            UUID id, InvestmentKind kind, String symbol, String code, String name, String quantity, String amountPaid,
            String currency, String price, String changePercent, String value, String dayChange, String gain,
            String gainPercent, Instant asOf) {
        private static HoldingResponse from(Position position) {
            var holding = position.holding();
            return new HoldingResponse(holding.id(), holding.kind(), holding.symbol(), holding.code(), holding.name(),
                    plain(holding.quantity()), plain(holding.amountPaid()), holding.currency(),
                    plain(position.price()), plain(position.changePercent()), plain(position.value()),
                    plain(position.dayChange()), plain(position.gain()), plain(position.gainPercent()),
                    position.asOf());
        }
    }

    record TotalResponse(String currency, String value, String dayChange, String gain, int withoutPrice) {
        private static TotalResponse from(Total total) {
            return new TotalResponse(total.currency(), plain(total.value()), plain(total.dayChange()),
                    plain(total.gain()), total.withoutPrice());
        }
    }

    record PortfolioResponse(List<HoldingResponse> holdings, List<TotalResponse> totals) {
        private static PortfolioResponse from(Portfolio portfolio) {
            return new PortfolioResponse(
                    portfolio.positions().stream().map(HoldingResponse::from).toList(),
                    portfolio.totals().stream().map(TotalResponse::from).toList());
        }
    }
}
