package com.finwatch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.cbor.CBORFactory;
import com.fasterxml.jackson.dataformat.cbor.CBORGenerator;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

/** Plays the part of a phone or laptop: makes a key pair, and signs challenges as the browser would. */
class SoftwarePasskey {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int PRESENT = 1;
    private static final int VERIFIED = 4;
    private static final int HAS_CREDENTIAL = 64;

    final byte[] id = UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8);
    String origin = "http://localhost:5173";
    String domain = "localhost";
    boolean personVerified = true;
    int counter;
    byte[] userHandle;
    private final KeyPair keys;

    SoftwarePasskey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        keys = generator.generateKeyPair();
    }

    ObjectNode create(JsonNode options) throws Exception {
        userHandle = Base64.getUrlDecoder().decode(options.path("user").path("id").asText());
        byte[] publicKey = coseKey();
        byte[] authenticatorData = join(authenticatorData(HAS_CREDENTIAL), new byte[16],
                ByteBuffer.allocate(2).putShort((short) id.length).array(), id, publicKey);
        ByteArrayOutputStream attestation = new ByteArrayOutputStream();
        try (CBORGenerator cbor = new CBORFactory().createGenerator(attestation)) {
            cbor.writeStartObject(3);
            cbor.writeStringField("fmt", "none");
            cbor.writeFieldName("attStmt");
            cbor.writeStartObject(0);
            cbor.writeEndObject();
            cbor.writeBinaryField("authData", authenticatorData);
            cbor.writeEndObject();
        }
        ObjectNode response = JSON.createObjectNode();
        response.put("clientDataJSON", base64(clientData("webauthn.create", options)));
        response.put("attestationObject", base64(attestation.toByteArray()));
        response.putArray("transports").add("internal").add("hybrid");
        return credential(response);
    }

    ObjectNode sign(JsonNode options) throws Exception {
        counter++;
        byte[] clientData = clientData("webauthn.get", options);
        byte[] authenticatorData = authenticatorData(0);
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(keys.getPrivate());
        signature.update(join(authenticatorData, sha256(clientData)));
        ObjectNode response = JSON.createObjectNode();
        response.put("clientDataJSON", base64(clientData));
        response.put("authenticatorData", base64(authenticatorData));
        response.put("signature", base64(signature.sign()));
        response.put("userHandle", base64(userHandle));
        return credential(response);
    }

    private ObjectNode credential(ObjectNode response) {
        ObjectNode credential = JSON.createObjectNode();
        credential.put("id", base64(id));
        credential.put("rawId", base64(id));
        credential.put("type", "public-key");
        credential.put("authenticatorAttachment", "platform");
        credential.set("response", response);
        credential.putObject("clientExtensionResults");
        return credential;
    }

    private byte[] clientData(String type, JsonNode options) throws Exception {
        return JSON.writeValueAsBytes(JSON.createObjectNode()
                .put("type", type)
                .put("challenge", options.path("challenge").asText())
                .put("origin", origin)
                .put("crossOrigin", false));
    }

    private byte[] authenticatorData(int extraFlags) throws Exception {
        int flags = PRESENT | (personVerified ? VERIFIED : 0) | extraFlags;
        return join(sha256(domain.getBytes(StandardCharsets.UTF_8)), new byte[] {(byte) flags},
                ByteBuffer.allocate(4).putInt(counter).array());
    }

    /** The public key in the form WebAuthn uses: an ES256 key on the P-256 curve. */
    private byte[] coseKey() throws Exception {
        ECPublicKey key = (ECPublicKey) keys.getPublic();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (CBORGenerator cbor = new CBORFactory().createGenerator(out)) {
            cbor.writeStartObject(5);
            cbor.writeFieldId(1);
            cbor.writeNumber(2);
            cbor.writeFieldId(3);
            cbor.writeNumber(-7);
            cbor.writeFieldId(-1);
            cbor.writeNumber(1);
            cbor.writeFieldId(-2);
            cbor.writeBinary(coordinate(key.getW().getAffineX()));
            cbor.writeFieldId(-3);
            cbor.writeBinary(coordinate(key.getW().getAffineY()));
            cbor.writeEndObject();
        }
        return out.toByteArray();
    }

    private static byte[] coordinate(BigInteger value) {
        byte[] bytes = value.toByteArray();
        byte[] result = new byte[32];
        int length = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - length, result, 32 - length, length);
        return result;
    }

    private static byte[] join(byte[]... parts) {
        ByteBuffer joined = ByteBuffer.allocate(Arrays.stream(parts).mapToInt(part -> part.length).sum());
        Arrays.stream(parts).forEach(joined::put);
        return joined.array();
    }

    private static byte[] sha256(byte[] value) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(value);
    }

    private static String base64(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
}
