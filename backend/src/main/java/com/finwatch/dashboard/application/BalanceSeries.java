package com.finwatch.dashboard.application;

import com.finwatch.dashboard.application.DashboardRepository.BalanceChange;
import com.finwatch.dashboard.application.FlowSeries.Point;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** How the total balance moved in each step of a period: where it started, ended, and its extremes. */
public final class BalanceSeries {
    private BalanceSeries() {
    }

    public record Candle(Point step, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close) {
    }

    /**
     * Works back from the balance at the end, so the last candle always closes on the balance shown.
     *
     * @param changes in the order they happened, none after the last step
     * @param fromNothing whether the first change is the money the person started with, not a gain
     */
    static List<Candle> of(BigDecimal closing, List<Point> steps, List<BalanceChange> changes, boolean fromNothing) {
        BigDecimal balance = changes.stream().map(BalanceChange::amount).reduce(closing, BigDecimal::subtract);
        List<Candle> candles = new ArrayList<>();
        boolean started = !fromNothing;
        int next = 0;
        for (Point step : steps) {
            BigDecimal open = balance;
            BigDecimal high = balance;
            BigDecimal low = balance;
            while (next < changes.size() && !changes.get(next).day().isAfter(step.to())) {
                balance = balance.add(changes.get(next++).amount());
                if (!started) {
                    open = balance;
                    high = balance;
                    low = balance;
                    started = true;
                }
                high = high.max(balance);
                low = low.min(balance);
            }
            if (started) {
                candles.add(new Candle(step, open, high, low, balance));
            }
        }
        return candles;
    }
}
