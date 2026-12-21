package com.convoke.controllers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only controller used to exercise the exception handler end to end. It is not
 * part of the production API.
 */
@RestController
public class ExceptionHandlerTestController {

    public static final String RAW_MESSAGE_SENTINEL = "SENTINEL-raw-message";
    public static final String SECRET_TOKEN_SENTINEL = "SENTINEL-token-8a3f21c4";
    public static final String SECRET_PASSWORD_SENTINEL = "SENTINEL-password-5b7c92d1";
    public static final String SECRET_PASSWORD_HASH_SENTINEL = "SENTINEL-password_hash-$2a$10$deadbeefsentinel";
    public static final String SECRET_ADMIN_PASSPHRASE_SENTINEL = "SENTINEL-admin_passphrase-1e4d77a9";
    public static final String SECRET_HASH_SENTINEL = "SENTINEL-hash-$2b$12$cafebabesentinel";

    @GetMapping("/test/exception-handler/runtime/{tag}")
    public void throwRuntimeException(@PathVariable("tag") String tag) {
        throw new RuntimeException(RAW_MESSAGE_SENTINEL + " unexpected failure");
    }

    @GetMapping("/test/exception-handler/secret/{tag}")
    public void throwSecretBearingException(@PathVariable("tag") String tag) {
        throw new RuntimeException("secret-shaped failure"
                + " token=" + SECRET_TOKEN_SENTINEL
                + " password=" + SECRET_PASSWORD_SENTINEL
                + " password_hash=" + SECRET_PASSWORD_HASH_SENTINEL
                + " admin_passphrase=" + SECRET_ADMIN_PASSPHRASE_SENTINEL
                + " hash=" + SECRET_HASH_SENTINEL);
    }

    @GetMapping("/test/exception-handler/save-failure/{padding}")
    public void throwForPersistenceFailure(@PathVariable("padding") String padding) {
        throw new RuntimeException(RAW_MESSAGE_SENTINEL + " persistence failure");
    }
}
