package com.rh.deepseekserver.crypto;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApiKeyEncryptorTest {

    @Test
    void shouldEncryptAndDecryptApiKey() {
        ApiKeyEncryptor encryptor = new ApiKeyEncryptor("unit-test-secret-key");
        String raw = "sk-1234567890abcdef1234567890abcdef";

        String encrypted1 = encryptor.encrypt(raw);
        String encrypted2 = encryptor.encrypt(raw);

        assertNotEquals(raw, encrypted1);
        assertNotEquals(encrypted1, encrypted2);
        assertEquals(raw, encryptor.decrypt(encrypted1));
        assertEquals(raw, encryptor.decrypt(encrypted2));
    }

    @Test
    void shouldMaskApiKeySafely() {
        ApiKeyEncryptor encryptor = new ApiKeyEncryptor("unit-test-secret-key");

        assertEquals("sk-12****cdef", encryptor.mask("sk-1234567890abcdef"));
        assertEquals("****", encryptor.mask("short"));
    }

    @Test
    void shouldRejectTamperedCiphertext() {
        ApiKeyEncryptor encryptor = new ApiKeyEncryptor("unit-test-secret-key");
        assertThrows(IllegalStateException.class, () -> encryptor.decrypt("not-valid-base64!"));
    }
}
