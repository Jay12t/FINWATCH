# Financial intelligence: audit and plan

Status: **stages 1 (report figures on the server) and 2 (report pages) are built**. Stages 3 to 5 are not. Updated 28 December 2026.

## 1. What the audit found

### Already built, and to be reused

| Area | What exists |
|---|---|
| Ledger | Double entry. Database triggers stop posted records from being changed. Only `DRAFT` and `POSTED` exist, and only `POSTED` is counted |
| Transfers | Type `TRANSFER`, never income or expenses. Savings moves are also transfers, into a ledger account that belongs to the goal |
| Opening balances | Types `OPENING_BALANCE` and `BALANCE_ADJUSTMENT`, never income |
| Reversals | A reversed transaction and its reversal are both left out of income and expenses |
| Totals | `DashboardService` and `JdbcDashboardRepository`: income, expenses, spending by category, balances and savings, for any dates up to 5 years, one currency at a time |
| Trends | `FlowSeries`, in days, weeks or months |
| Savings | `SavingsProgress`: progress, remaining amount, suggested monthly amount |
| Reports page | One month at a time: totals, comparison with the month before, 12-month chart, spending by category, balances, download, print |
| Insights page | Pace against last month, biggest category, categories above usual, share of income kept, highest month, accounts below zero, spending without a category |

### What is missing

- Income by category, and income and expenses by account.
- Savings contributions and withdrawals over time.
- Weekly, quarterly, yearly and custom periods, and comparison with the same period last year.
- Unusual and repeated expenses, income consistency, savings consistency, emergency coverage.
- All forecasting.

### Problems to fix on the way

1. **Removed accounts lose their history.** Removing an account also removes its past income and expenses from every
   figure. The new rules say archived accounts keep their history.
2. **Insights are calculated in the browser,** and some comparisons turn money into ordinary numbers. They belong on
   the server, in exact decimals.
3. **An unfinished month is compared with a whole one** in Reports, so it nearly always looks better than it is.
4. **Reports makes 3 full dashboard requests and Insights makes 4.** That is heavy for the 1 GB server.
5. **A late reversal leaves a small mismatch in past figures.** The original leaves income or expenses, but the balance
   on days before the reversal still includes it. The new report will say so when it happens.

## 2. Design

One new module, `com.finwatch.analytics`, inside the existing application. It only reads.

| Layer | Contents |
|---|---|
| `api` | `ReportController`, `InsightController`, `ForecastController` |
| `application` | `ReportService`, `InsightService`, `ForecastService`, `AnalyticsRepository` |
| `domain` | Pure calculations without a database: periods, comparisons, ratios, unusual, repeated, forecasts |
| `infrastructure` | `JdbcAnalyticsRepository` |

Balances keep coming from the ledger query the dashboard already uses. The rule for "counts as income or expense" moves
to one shared place, so the Overview and Reports cannot disagree.

### Endpoints

All need a signed-in person, take the workspace from the session only, and change nothing.

| Endpoint | Gives |
|---|---|
| `GET /api/v1/reports?period=&date=&step=&compare=`, or `from=&to=` for chosen dates | Income, expenses, cash flow, accounts and savings, with a comparison |
| `GET /api/v1/insights` | Findings, each with its figures, formula and the dates used |
| `GET /api/v1/forecasts?months=` | Estimates for 1 to 6 months, with range, assumptions and what is missing |

### Database

**No migration is expected.** The existing indexes already serve these queries. If measurements show an index is needed,
it will be a new `V16` that only adds it, after a backup.

## 3. Rules

- Income and expenses: posted, not reversed, on tracked accounts. Removed accounts count for the past, marked "Removed".
- Accounts removed before stage 1 had their tracking switched off by the old code, so they stay out until restored.
- Balances: tracked accounts that are not removed, as today.
- Transfers, savings moves, opening balances and corrections are shown only as account activity, never as income or
  expenses.
- Currencies are never added together, because FINWATCH has no exchange rates.
- `REFUND`, `DEPOSIT` and `WITHDRAWAL` exist in the database, but nothing creates them, so they are left out.

## 4. Formulas

"Full month" means a finished calendar month. The median is the middle value, so one unusual month does not move it much.

| Figure | Formula | Shown only when |
|---|---|---|
| Net cash flow | income − expenses | Always |
| Share of income kept | (income − expenses) ÷ income | Income is above 0 |
| Savings rate | (added to goals − withdrawn) ÷ income | Income is above 0 |
| Expense-to-income | expenses ÷ income | Income is above 0 |
| Income consistency | months with income ÷ full months looked at | At least 3 full months |
| Income fluctuation | lowest, median and highest month, and (highest − lowest) ÷ median | At least 3 full months with income |
| Savings consistency | months with more added than withdrawn ÷ full months looked at | At least 3 full months |
| Unusual expense | above median + 3 × 1.4826 × median distance from the median, **and** at least twice the median, in its own category | At least 8 earlier expenses in that category in 12 months |
| Repeated expense | same description and account, amounts within 10%, evenly spaced by a week or a month | At least 3 times |
| Emergency coverage | (money in goals + savings accounts) ÷ median monthly expenses | At least 3 full months of expenses |

There will be no overall "financial health score".

## 5. Forecasts

Always labelled "Estimate", drawn differently from recorded figures, and shown with a low-to-high range.

| Estimate | Method |
|---|---|
| Monthly income and expenses | Median of the last 6 full months, or as few as 3. Range: lowest to highest of those months |
| Account balance | Balance now + months × median monthly change of that account |
| Goal completion | Remaining amount ÷ median monthly saving. No date when nothing is being saved |
| Months that may run short | The low end of the range goes below zero |

- With fewer than 3 full months it says how many are missing, and gives no figure.
- Every estimate lists its assumptions: the recent past continues, nothing seasonal, no planned changes.
- The method will be checked by "forecasting" past months and comparing the result with what happened.
- No machine learning.

## 6. Stages

Each stage is tested and shown before the next one starts.

1. **Reports, server:** shared rule, periods, comparisons, all report figures.
2. **Reports, pages:** Income, Expenses, Cash flow, Accounts and Savings, on phone and computer, with the new filters.
3. **Insights:** moved to the server, with the new findings and a "How this is worked out" note on each.
4. **Forecasts.**
5. **Whole check:** every test, 20,000 transactions, 1 GB of memory, light and dark, final report.

### Tests

Every item in Phase 9 of the request gets its own test. The formulas are tested alone with worked examples, and the
endpoints against a real MySQL.

### Safety

- Work happens on a separate branch. Nothing is committed, pushed or put online without a clear yes.
- The live database is not touched. All test records are made up and stay on this computer.
- The brand green stays `#C5FF45`, as decided earlier. The request says `#C6F000`.

## 7. Known limits

- Dates are stored without a time of day, in UTC.
- "Repeated expense" depends on descriptions being typed the same way.
- Estimates from 3 to 6 months cannot see yearly events, such as school fees.
