package com.printcreations.printcreations.quote;

import java.util.UUID;

public record OrderStatusUpdateResult(
        UUID referenceNumber,
        OrderStatus status,
        String customerFacingStatus,
        long version
) {
}
