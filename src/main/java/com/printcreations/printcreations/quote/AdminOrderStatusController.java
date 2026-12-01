package com.printcreations.printcreations.quote;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.UUID;

@RestController
public class AdminOrderStatusController {

    private final OrderStatusService service;

    public AdminOrderStatusController(OrderStatusService service) {
        this.service = service;
    }

    @PatchMapping(path = "/api/admin/quotes/{referenceNumber}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<OrderStatusUpdateResult> confirm(
            @PathVariable("referenceNumber") UUID referenceNumber,
            @Valid @RequestBody OrderStatusUpdateInput input,
            Principal principal
    ) {
        OrderStatus target;
        try {
            target = OrderStatus.valueOf(input.targetStatus());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported targetStatus.");
        }

        var result = service.confirm(referenceNumber, target, input.expectedVersion(), principal.getName());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail handleStatusError(ResponseStatusException exception) {
        return exception.getBody();
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ProblemDetail handleInvalidBody() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Provide a supported targetStatus and a nonnegative expectedVersion.");
    }
}
