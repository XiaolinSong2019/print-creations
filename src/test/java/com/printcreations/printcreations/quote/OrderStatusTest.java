package com.printcreations.printcreations.quote;

import org.junit.jupiter.api.Test;

import static com.printcreations.printcreations.quote.OrderStatus.COMPLETED;
import static com.printcreations.printcreations.quote.OrderStatus.IN_PROGRESS;
import static com.printcreations.printcreations.quote.OrderStatus.NEW;
import static com.printcreations.printcreations.quote.OrderStatus.READY;
import static com.printcreations.printcreations.quote.OrderStatus.Transition.ADVANCE;
import static com.printcreations.printcreations.quote.OrderStatus.Transition.NO_CHANGE;
import static com.printcreations.printcreations.quote.OrderStatus.Transition.REJECT;
import static org.junit.jupiter.api.Assertions.assertEquals;

class OrderStatusTest {

    @Test
    void allowsTheThreeForwardSteps() {
        assertEquals(ADVANCE, NEW.classifyTransitionTo(IN_PROGRESS));
        assertEquals(ADVANCE, IN_PROGRESS.classifyTransitionTo(READY));
        assertEquals(ADVANCE, READY.classifyTransitionTo(COMPLETED));
    }

    @Test
    void submittingTheCurrentStatusIsANoOp() {
        for (OrderStatus saved : OrderStatus.values()) {
            assertEquals(NO_CHANGE, saved.classifyTransitionTo(saved), saved.name());
        }
    }

    @Test
    void rejectsSkippingAStageGoingBackAndReopening() {
        assertRejected(NEW, READY, COMPLETED);
        assertRejected(IN_PROGRESS, NEW, COMPLETED);
        assertRejected(READY, NEW, IN_PROGRESS);
        assertRejected(COMPLETED, NEW, IN_PROGRESS, READY);
    }

    @Test
    void rejectsAMissingTarget() {
        for (OrderStatus saved : OrderStatus.values()) {
            assertEquals(REJECT, saved.classifyTransitionTo(null), saved.name());
        }
    }

    @Test
    void usesFulfillmentToLabelReadyOrders() {
        assertEquals("Ready for Pickup", READY.customerFacingLabel("PICKUP"));
        assertEquals("Ready for Mailing", READY.customerFacingLabel("MAILING"));
        assertEquals("Ready for Delivery", READY.customerFacingLabel("DELIVERY"));
    }

    private static void assertRejected(OrderStatus saved, OrderStatus... targets) {
        for (OrderStatus target : targets) {
            assertEquals(REJECT, saved.classifyTransitionTo(target), saved + " -> " + target);
        }
    }
}
