package examflow.server.service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

final class Secrets {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 600_000;

    private Secrets() {}

    static String newCode() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(12));
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static String hash(String value) {
        byte[] salt = randomBytes(16);
        var encoder = Base64.getEncoder();
        return ITERATIONS + ":" + encoder.encodeToString(salt) + ":"
                + encoder.encodeToString(derive(value, salt, ITERATIONS));
    }

    static boolean matches(String value, String stored) {
        if (stored == null || value == null || value.length() > 128) return false;
        String[] parts = stored.split(":");
        var decoder = Base64.getDecoder();
        byte[] candidate = derive(value, decoder.decode(parts[1]), Integer.parseInt(parts[0]));
        return MessageDigest.isEqual(decoder.decode(parts[2]), candidate);
    }

    private static byte[] derive(String value, byte[] salt, int iterations) {
        var spec = new PBEKeySpec(value.toCharArray(), salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("口令摘要组件不可用", e);
        } finally {
            spec.clearPassword();
        }
    }
}
