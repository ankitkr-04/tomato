package com.indiaai.tomato.orders;

import com.indiaai.tomato.auth.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OrderController implements OrderApi {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    record ChangeStatusRequest(@NotNull OrderStatus status, String reason) {}

    private final OrderService orders;

    OrderController(OrderService orders) {
        this.orders = orders;
    }

    @Override
    @PostMapping("/api/orders")
    public ResponseEntity<Order> create(
            @AuthenticationPrincipal Caller caller,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        OrderService.Placement placement = orders.place(caller, idempotencyKey, request);
        return ResponseEntity.status(placement.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(placement.order());
    }

    @Override
    @GetMapping("/api/orders/{id}")
    public Order get(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return orders.find(caller, id);
    }

    @Override
    @PostMapping("/api/orders/{id}/status")
    public Order changeStatus(
            @AuthenticationPrincipal Caller caller,
            @PathVariable UUID id,
            @Valid @RequestBody ChangeStatusRequest request) {
        return orders.changeStatus(caller, id, request.status(), request.reason());
    }
}
