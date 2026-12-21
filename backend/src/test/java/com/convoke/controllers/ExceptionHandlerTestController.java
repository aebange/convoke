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

    @GetMapping("/test/exception-handler/runtime/{tag}")
    public void throwRuntimeException(@PathVariable("tag") String tag) {
        throw new RuntimeException(RAW_MESSAGE_SENTINEL + " unexpected failure");
    }

    @GetMapping("/test/exception-handler/save-failure/{padding}")
    public void throwForPersistenceFailure(@PathVariable("padding") String padding) {
        throw new RuntimeException(RAW_MESSAGE_SENTINEL + " persistence failure");
    }
}
