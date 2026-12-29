package com.finwatch.connection.application;

import com.finwatch.connection.domain.ExternalLine;
import com.finwatch.connection.domain.ExternalLine.ReviewReason;
import com.finwatch.connection.domain.ExternalLine.Status;
import com.finwatch.connection.domain.ProviderConnection;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Stores what an institution reported, and notices lines that it changed or withdrew. Nothing is recorded in
 * the ledger here, and a line that is already recorded is only marked for the person to look at.
 */
@Component
class ExternalLines {
    private final JdbcExternalLineRepository repository;

    ExternalLines(JdbcExternalLineRepository repository) {
        this.repository = repository;
    }

    /**
     * @param reported every line of one read
     * @param withdrawn the sources of lines the provider said it withdrew
     * @param completeFrom the provider returned every line since this day, so a missing one was withdrawn. Null
     *        when it returned only what is new
     */
    void receive(ProviderConnection connection, UUID accountId, List<ExternalLine> reported, Set<String> withdrawn,
            LocalDate completeFrom) {
        UUID tenantId = connection.tenantId();
        LocalDate from = completeFrom != null ? completeFrom
                : reported.stream().map(ExternalLine::occurredOn).min(LocalDate::compareTo).orElse(LocalDate.now());
        Map<String, ExternalLine> stored = new HashMap<>();
        repository.findSince(tenantId, accountId, from).forEach(line -> stored.put(line.source(), line));

        Set<UUID> seen = new HashSet<>();
        List<ExternalLine> added = new ArrayList<>();
        for (ExternalLine line : reported) {
            Optional<ExternalLine> known = Optional.ofNullable(stored.get(line.source()))
                    .or(() -> repository.findBySource(tenantId, accountId, line.source()));
            if (known.isPresent()) {
                seen.add(known.get().id());
                repository.save(tenantId, updated(known.get(), line));
            } else {
                added.add(line);
            }
        }

        List<ExternalLine> missing = new ArrayList<>();
        for (String source : withdrawn) {
            Optional.ofNullable(stored.get(source)).or(() -> repository.findBySource(tenantId, accountId, source))
                    .filter(line -> !seen.contains(line.id())).ifPresent(missing::add);
        }
        if (completeFrom != null) {
            // Lines of an earlier connection are left alone: another provider names the same line differently.
            stored.values().stream().filter(line -> line.connectionId().equals(connection.id())
                    && !seen.contains(line.id())).forEach(missing::add);
        }
        for (ExternalLine line : missing) {
            Optional<ExternalLine> renamed = added.stream()
                    .filter(candidate -> candidate.sameMoney(line.amount(), line.occurredOn())).findFirst();
            if (renamed.isPresent()) {
                // The same money on the same day under another ID, as when a pending line becomes final.
                added.remove(renamed.get());
                repository.save(tenantId, updated(line, renamed.get()));
            } else {
                withdraw(tenantId, line);
            }
        }
        added.forEach(line -> repository.insert(tenantId, line));
    }

    private static ExternalLine updated(ExternalLine known, ExternalLine latest) {
        boolean sameMoney = known.sameMoney(latest.amount(), latest.occurredOn());
        if (known.status() == Status.IGNORED) {
            return known.reported(latest).settledAs(known);
        }
        ExternalLine line = known.reported(latest);
        if (!known.settled()) {
            boolean stillWaiting = known.status() == Status.NEW && latest.status() == Status.NEW && sameMoney;
            return stillWaiting
                    ? line.review(known.reviewReason(), known.suggestedTransactionId(), known.suggestedLineId()) : line;
        }
        if (latest.status() == Status.PENDING) {
            return known;
        }
        if (line.sameMoney(known.settledAmount(), known.settledOn())) {
            return line;
        }
        boolean waiting = known.reviewReason() == ReviewReason.CHANGED;
        // A change the person already looked at and kept is not asked about again.
        return sameMoney && !waiting ? line : line.review(ReviewReason.CHANGED, null, null);
    }

    private void withdraw(UUID tenantId, ExternalLine line) {
        if (line.settled()) {
            if (!line.kept() && line.reviewReason() != ReviewReason.WITHDRAWN) {
                repository.save(tenantId, line.review(ReviewReason.WITHDRAWN, null, null));
            }
        } else if (line.status() == Status.PENDING) {
            repository.delete(tenantId, line.id());
        } else if (line.status() == Status.NEW) {
            repository.clearSuggestionsOf(tenantId, line.id());
            repository.save(tenantId, line.unsettle(Status.REMOVED));
        }
    }
}
