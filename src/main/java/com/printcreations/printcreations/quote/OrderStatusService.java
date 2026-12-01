package com.printcreations.printcreations.quote;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class OrderStatusService {

    private final OrderStatusRepository repository;

    public OrderStatusService(OrderStatusRepository repository) {
        this.repository = repository;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderStatusUpdateResult confirm(UUID reference, OrderStatus target, long expectedVersion, String actor) {
        // Rush approval and status changes share the same quote version.
        var before = repository.lock(reference)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Quote not found."));
        if (expectedVersion > before.version()) {
            throw versionConflict();
        }

        var transition = before.status().classifyTransitionTo(target);
        if (transition == OrderStatus.Transition.NO_CHANGE) {
            return new OrderStatusUpdateResult(reference, before.status(),
                    before.status().customerFacingLabel(before.fulfillmentMethod()), before.version());
        }
        if (expectedVersion != before.version()) {
            throw versionConflict();
        }
        if (transition == OrderStatus.Transition.REJECT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The order cannot move directly from " + before.status() + " to " + target + ".");
        }

        String label = target.customerFacingLabel(before.fulfillmentMethod());
        long version = repository.advance(before, target);
        repository.addHistory(before, target, version, actor);
        repository.enqueueNotification(before, version, label);
        return new OrderStatusUpdateResult(reference, target, label, version);
    }

    private static ResponseStatusException versionConflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "The quote changed. Reload it before confirming a status update.");
    }
}
