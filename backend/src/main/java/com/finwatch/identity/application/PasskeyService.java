package com.finwatch.identity.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.finwatch.identity.infrastructure.JdbcIdentityRepository;
import com.finwatch.identity.infrastructure.JdbcPasskeyRepository;
import com.finwatch.identity.infrastructure.JdbcPasskeyRepository.Passkey;
import com.webauthn4j.util.exception.WebAuthnException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.webauthn.api.AuthenticatorAssertionResponse;
import org.springframework.security.web.webauthn.api.AuthenticatorAttestationResponse;
import org.springframework.security.web.webauthn.api.AuthenticatorSelectionCriteria;
import org.springframework.security.web.webauthn.api.Bytes;
import org.springframework.security.web.webauthn.api.ImmutablePublicKeyCredentialUserEntity;
import org.springframework.security.web.webauthn.api.PublicKeyCredential;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialCreationOptions;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRequestOptions;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialRpEntity;
import org.springframework.security.web.webauthn.api.PublicKeyCredentialUserEntity;
import org.springframework.security.web.webauthn.api.ResidentKeyRequirement;
import org.springframework.security.web.webauthn.api.UserVerificationRequirement;
import org.springframework.security.web.webauthn.jackson.WebauthnJackson2Module;
import org.springframework.security.web.webauthn.management.ImmutablePublicKeyCredentialCreationOptionsRequest;
import org.springframework.security.web.webauthn.management.ImmutablePublicKeyCredentialRequestOptionsRequest;
import org.springframework.security.web.webauthn.management.ImmutableRelyingPartyRegistrationRequest;
import org.springframework.security.web.webauthn.management.PublicKeyCredentialUserEntityRepository;
import org.springframework.security.web.webauthn.management.RelyingPartyAuthenticationRequest;
import org.springframework.security.web.webauthn.management.RelyingPartyPublicKey;
import org.springframework.security.web.webauthn.management.Webauthn4JRelyingPartyOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.finwatch.identity.infrastructure.JdbcIdentityRepository.bytes;

/**
 * Passkeys, next to the password and never instead of it. Spring Security creates the challenges and
 * checks the answers; this class decides who may do what.
 */
@Service
public class PasskeyService {
    static final int MAX_PASSKEYS = 10;
    private static final int MAX_CREDENTIAL_ID = 1023;
    private static final int MAX_ATTESTATION = 16_384;

    private final JdbcPasskeyRepository passkeys;
    private final JdbcIdentityRepository identities;
    private final UserDetailsService users;
    private final PasswordEncoder passwordEncoder;
    private final SignInHistory history;
    private final Webauthn4JRelyingPartyOperations webAuthn;
    private final ObjectMapper json = JsonMapper.builder()
            .addModule(new WebauthnJackson2Module())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    PasskeyService(
            JdbcPasskeyRepository passkeys,
            JdbcIdentityRepository identities,
            UserDetailsService users,
            PasswordEncoder passwordEncoder,
            SignInHistory history,
            @Value("${finwatch.passkeys.domain}") String configuredDomain,
            @Value("${finwatch.frontend-url}") String frontendUrl,
            @Value("${finwatch.frontend-origins}") String frontendOrigins) {
        this.passkeys = passkeys;
        this.identities = identities;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.history = history;
        String domain = domain(configuredDomain, frontendUrl);
        webAuthn = new Webauthn4JRelyingPartyOperations(
                new Users(),
                passkeys,
                PublicKeyCredentialRpEntity.builder().id(domain).name("FINWATCH").build(),
                origins(domain, frontendUrl, frontendOrigins));
        // The device must check the person, by face, fingerprint or PIN, every time.
        webAuthn.setCustomizeCreationOptions(options -> options.authenticatorSelection(
                AuthenticatorSelectionCriteria.builder()
                        .residentKey(ResidentKeyRequirement.REQUIRED)
                        .userVerification(UserVerificationRequirement.REQUIRED)
                        .build()));
        webAuthn.setCustomizeRequestOptions(
                options -> options.userVerification(UserVerificationRequirement.REQUIRED));
    }

    public List<Passkey> list(UUID userId) {
        return passkeys.findAll(userId);
    }

    /** Asks for the password, so that an unattended session cannot be given a lasting way in. */
    @Transactional
    public PublicKeyCredentialCreationOptions beginRegistration(FinwatchUserPrincipal principal, String password) {
        String passwordHash = lockUser(principal.userId());
        if (!passwordEncoder.matches(password, passwordHash)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That password is not correct.");
        }
        requireRoom(principal.userId());
        return webAuthn.createPublicKeyCredentialCreationOptions(new ImmutablePublicKeyCredentialCreationOptionsRequest(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities())));
    }

    @Transactional
    public void register(
            FinwatchUserPrincipal principal,
            PublicKeyCredentialCreationOptions options,
            String name,
            JsonNode credential) {
        if (!options.getUser().getId().equals(new Bytes(bytes(principal.userId())))) {
            throw refused();
        }
        lockUser(principal.userId());
        requireRoom(principal.userId());
        try {
            PublicKeyCredential<AuthenticatorAttestationResponse> created =
                    json.convertValue(credential, new TypeReference<>() { });
            if (created == null || created.getRawId() == null || created.getResponse() == null
                    || created.getRawId().getBytes().length > MAX_CREDENTIAL_ID
                    || created.getResponse().getAttestationObject().getBytes().length > MAX_ATTESTATION) {
                throw refused();
            }
            webAuthn.registerCredential(new ImmutableRelyingPartyRegistrationRequest(
                    options, new RelyingPartyPublicKey(created, name.trim())));
        } catch (WebAuthnException | IllegalArgumentException | NullPointerException | DuplicateKeyException exception) {
            throw refused();
        }
        history.record(principal.userId(), SignInHistory.Action.PASSKEY_ADDED);
    }

    /** Ends every other session too, because one of them may have been opened with the passkey. */
    @Transactional
    public void remove(FinwatchUserPrincipal principal, UUID passkeyId) {
        lockUser(principal.userId());
        if (!passkeys.remove(principal.userId(), passkeyId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Passkey not found.");
        }
        identities.raiseCredentialVersion(principal.userId());
        history.record(principal.userId(), SignInHistory.Action.PASSKEY_REMOVED);
    }

    /** Names no account, so it cannot be used to find out who is registered. */
    public PublicKeyCredentialRequestOptions beginSignIn() {
        return webAuthn.createCredentialRequestOptions(new ImmutablePublicKeyCredentialRequestOptionsRequest(null));
    }

    /** The answer to one challenge. The person and their workspace are then read as for a password. */
    @Transactional
    public FinwatchUserPrincipal signIn(PublicKeyCredentialRequestOptions options, JsonNode credential) {
        try {
            PublicKeyCredential<AuthenticatorAssertionResponse> answer =
                    json.convertValue(credential, new TypeReference<>() { });
            if (answer == null || answer.getRawId() == null || answer.getResponse() == null) {
                throw signInRefused();
            }
            FinwatchUserPrincipal principal = passkeys.findOwnerEmail(answer.getRawId())
                    .map(email -> (FinwatchUserPrincipal) users.loadUserByUsername(email))
                    .filter(FinwatchUserPrincipal::isEnabled)
                    .orElseThrow(PasskeyService::signInRefused);
            Bytes userHandle = answer.getResponse().getUserHandle();
            if (userHandle == null || !userHandle.equals(new Bytes(bytes(principal.userId())))) {
                throw signInRefused();
            }
            webAuthn.authenticate(new RelyingPartyAuthenticationRequest(options, answer));
            return principal;
        } catch (WebAuthnException | IllegalArgumentException | NullPointerException
                | UsernameNotFoundException exception) {
            throw signInRefused();
        }
    }

    public FinwatchUserPrincipal reload(FinwatchUserPrincipal principal) {
        return (FinwatchUserPrincipal) users.loadUserByUsername(principal.email());
    }

    public JsonNode toJson(Object options) {
        try {
            return json.readTree(json.writeValueAsString(options));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Passkey options could not be written", exception);
        }
    }

    public static ResponseStatusException refused() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "The passkey could not be saved. Try again.");
    }

    public static ResponseStatusException signInRefused() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "That passkey did not work. Try again, or sign in with your password.");
    }

    private String lockUser(UUID userId) {
        return identities.lockPasswordHash(userId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An active user is required."));
    }

    private void requireRoom(UUID userId) {
        if (passkeys.findAll(userId).size() >= MAX_PASSKEYS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "You already have " + MAX_PASSKEYS + " passkeys. Remove one you no longer use first.");
        }
    }

    /**
     * Browsers tie a passkey to a domain name reached over HTTPS, or to localhost. An address on the home
     * network is neither, so there passkeys work only on the computer itself.
     */
    static String domain(String configured, String frontendUrl) {
        if (!configured.isBlank()) {
            return configured.trim();
        }
        URI address = URI.create(frontendUrl.trim());
        boolean secureName = "https".equals(address.getScheme()) && address.getHost() != null
                && !address.getHost().matches("[0-9.]+|\\[.*");
        return secureName ? address.getHost() : "localhost";
    }

    static Set<String> origins(String domain, String frontendUrl, String frontendOrigins) {
        return Stream.concat(Stream.of(frontendUrl), Arrays.stream(frontendOrigins.split(",")))
                .map(value -> value.trim().replaceAll("/+$", ""))
                .filter(value -> !value.isEmpty())
                .filter(value -> {
                    URI origin = URI.create(value);
                    String host = origin.getHost();
                    return host != null && (host.equals(domain) || host.endsWith("." + domain))
                            && ("https".equals(origin.getScheme()) || host.equals("localhost"));
                })
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Shows Spring Security the existing FINWATCH users, so that no second list of people is kept. */
    private final class Users implements PublicKeyCredentialUserEntityRepository {
        @Override
        public PublicKeyCredentialUserEntity findByUsername(String email) {
            return identities.findUserByEmail(email)
                    .map(user -> ImmutablePublicKeyCredentialUserEntity.builder()
                            .id(new Bytes(bytes(user.id())))
                            .name(user.email())
                            .displayName(user.displayName())
                            .build())
                    .orElse(null);
        }

        @Override
        public PublicKeyCredentialUserEntity findById(Bytes id) {
            // Asked for after a sign-in, when the person is already known.
            return null;
        }

        @Override
        public void save(PublicKeyCredentialUserEntity user) {
            throw new UnsupportedOperationException("Passkeys are only for people who are already registered.");
        }

        @Override
        public void delete(Bytes id) {
            throw new UnsupportedOperationException("People are removed through account deletion.");
        }
    }
}
