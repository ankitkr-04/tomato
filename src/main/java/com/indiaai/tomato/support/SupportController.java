package com.indiaai.tomato.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.indiaai.tomato.auth.Caller;
import com.indiaai.tomato.support.DelayService.Delays;
import com.indiaai.tomato.support.SupportService.SupportAnswer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SupportController implements SupportApi {

    private static final int MAX_QUESTION = 500;

    /** The brief names no field for the question, so the likely second name works too. */
    record AskRequest(
            @NotBlank @Size(max = MAX_QUESTION) @JsonAlias("message") String question,
            UUID orderId) {}

    private final SupportService support;
    private final DelayService delays;

    SupportController(SupportService support, DelayService delays) {
        this.support = support;
        this.delays = delays;
    }

    @Override
    @PostMapping("/api/support/ask")
    public SupportAnswer ask(
            @AuthenticationPrincipal Caller caller, @Valid @RequestBody AskRequest request) {
        return support.ask(caller, request.question(), request.orderId());
    }

    @Override
    @GetMapping("/api/support/delays")
    public Delays delays() {
        return delays.findAll();
    }
}
