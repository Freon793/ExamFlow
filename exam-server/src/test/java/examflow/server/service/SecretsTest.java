package examflow.server.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SecretsTest {
    @Test void samePasswordHasDifferentSaltAndOnlyMatchesOriginal() {
        String password = Secrets.newCode();
        String stored = Secrets.hash(password);
        assertNotEquals(stored, Secrets.hash(password));
        assertFalse(stored.contains(password));
        assertTrue(Secrets.matches(password, stored));
        assertFalse(Secrets.matches(password + "x", stored));
        assertFalse(Secrets.matches(null, stored));
    }
}
