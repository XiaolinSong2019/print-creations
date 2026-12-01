package com.printcreations.printcreations.quote;

public enum OrderStatus {
    NEW,
    IN_PROGRESS,
    READY,
    COMPLETED;

    public enum Transition {
        ADVANCE,
        NO_CHANGE,
        REJECT
    }

    public Transition classifyTransitionTo(OrderStatus requested) {
        if (requested == this) {
            return Transition.NO_CHANGE;
        }

        boolean isNextStage = switch (this) {
            case NEW -> requested == IN_PROGRESS;
            case IN_PROGRESS -> requested == READY;
            case READY -> requested == COMPLETED;
            case COMPLETED -> false;
        };
        return isNextStage ? Transition.ADVANCE : Transition.REJECT;
    }

    public String customerFacingLabel(String fulfillmentMethod) {
        return switch (this) {
            case NEW -> "New";
            case IN_PROGRESS -> "In Progress";
            case COMPLETED -> "Completed";
            case READY -> switch (fulfillmentMethod) {
                case "PICKUP" -> "Ready for Pickup";
                case "MAILING" -> "Ready for Mailing";
                case "DELIVERY" -> "Ready for Delivery";
                default -> throw new IllegalStateException("Unsupported fulfillment method.");
            };
        };
    }
}
