package com.finwatch.connection.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finwatch.connection.domain.ConnectionStatus;
import com.finwatch.connection.domain.ProviderConnection;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository;
import com.finwatch.consent.application.ConsentService.ConsentRevoked;
import com.finwatch.identity.application.AccountDeletionService.AccountErasing;
import com.finwatch.providers.application.ProviderGateway;
import com.finwatch.providers.application.ProviderGrant;
import com.finwatch.providers.application.TokenVault;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Keeps the tokens of each connection, and makes sure none outlives the person's permission. */
@Component
public class ConnectionGrants {
    private static final Logger LOG = LoggerFactory.getLogger(ConnectionGrants.class);

    private final JdbcConnectionRepository connections;
    private final JdbcExternalLineRepository externalLines;
    private final ProviderGateway gateway;
    private final TokenVault vault;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    ConnectionGrants(
            JdbcConnectionRepository connections,
            JdbcExternalLineRepository externalLines,
            ProviderGateway gateway,
            TokenVault vault,
            ObjectMapper json,
            Optional<PlatformTransactionManager> transactions) {
        this.connections = connections;
        this.externalLines = externalLines;
        this.gateway = gateway;
        this.vault = vault;
        this.json = json;
        // A new one each time, because this also runs just after another has finished.
        this.transaction = transactions.map(TransactionTemplate::new).orElse(null);
        if (transaction != null) {
            transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        }
    }

    String seal(ProviderConnection connection, ProviderGrant grant) {
        try {
            return vault.seal(json.writeValueAsString(grant), connection.id());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("The provider's answer could not be stored.");
        }
    }

    Optional<ProviderGrant> open(ProviderConnection connection) {
        return connections.findGrant(connection).map(sealed -> {
            try {
                return json.readValue(vault.open(sealed, connection.id()), ProviderGrant.class);
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("A stored provider value could not be read.");
            }
        });
    }

    /** Stops FINWATCH first, so that nothing depends on the provider answering. Then tells the provider. */
    void disconnect(ProviderConnection connection) {
        Optional<ProviderGrant> grant = openIfPossible(connection);
        boolean ended = Boolean.TRUE.equals(transaction.execute(status -> {
            if (!connections.lockIn(connection, EnumSet.complementOf(EnumSet.of(ConnectionStatus.DISCONNECTED)))) {
                return false;
            }
            connections.disconnect(connection);
            externalLines.forget(connection);
            connections.recordEvent(connection, "DISCONNECTED", Map.of());
            return true;
        }));
        if (ended) {
            grant.ifPresent(tokens -> revoke(connection, tokens));
        }
    }

    /** Deletes the tokens and keeps the connection for when the person approves again. */
    void endPermission(ProviderConnection connection) {
        Optional<ProviderGrant> grant = openIfPossible(connection);
        transaction.executeWithoutResult(status -> {
            connections.endPermission(connection);
            connections.recordEvent(connection, "PERMISSION_ENDED", Map.of());
        });
        grant.ifPresent(tokens -> revoke(connection, tokens));
    }

    void revoke(ProviderConnection connection, ProviderGrant grant) {
        boolean accepted = revokeAtProvider(connection.providerCode(), grant);
        transaction.executeWithoutResult(status ->
                connections.recordEvent(connection, "REVOKED_AT_PROVIDER", Map.of("accepted", accepted)));
    }

    @TransactionalEventListener
    void consentRevoked(ConsentRevoked event) {
        // New rows are needed after the revocation is final, so this opens its own database transactions.
        transaction.execute(status -> connections.findOpen(event.tenantId(), event.userId())).stream()
                .filter(connection -> connection.consentId().equals(event.consentId()))
                .forEach(this::disconnect);
    }

    /** The rows are about to go, so the tokens are read now and given back once they are gone. */
    @EventListener
    void accountErasing(AccountErasing event) {
        List<Runnable> revocations = connections.findOpen(event.tenantId(), event.userId()).stream()
                .flatMap(connection -> openIfPossible(connection).stream()
                        .map(grant -> (Runnable) () -> revokeAtProvider(connection.providerCode(), grant)))
                .toList();
        if (!revocations.isEmpty()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    revocations.forEach(Runnable::run);
                }
            });
        }
    }

    /** Consents end by themselves after a while. This finds the ones nobody has looked at since. */
    @Scheduled(initialDelayString = "PT30M", fixedDelayString = "PT1H")
    void cleanUp() {
        connections.deleteOldRecords();
        externalLines.deleteOldRecords();
        for (ProviderConnection connection : connections.findWithEndedConsent()) {
            try {
                endPermission(connection);
            } catch (RuntimeException exception) {
                LOG.warn("Could not end the permission of connection {}: {}",
                        connection.id(), exception.getClass().getSimpleName());
            }
        }
    }

    private boolean revokeAtProvider(String providerCode, ProviderGrant grant) {
        try {
            gateway.financialProvider(providerCode).orElseThrow().revoke(grant);
            return true;
        } catch (RuntimeException exception) {
            LOG.warn("{} did not confirm that a permission has ended: {}",
                    providerCode, exception.getClass().getSimpleName());
            return false;
        }
    }

    /** A token that cannot be read, for example because its key is gone, must still be deletable. */
    private Optional<ProviderGrant> openIfPossible(ProviderConnection connection) {
        try {
            return open(connection);
        } catch (IllegalStateException exception) {
            LOG.warn("The stored permission of connection {} could not be read.", connection.id());
            return Optional.empty();
        }
    }
}
