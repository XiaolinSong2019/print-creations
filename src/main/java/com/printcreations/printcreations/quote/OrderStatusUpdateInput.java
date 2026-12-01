package com.printcreations.printcreations.quote;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record OrderStatusUpdateInput(
        @NotBlank String targetStatus,
        @NotNull @PositiveOrZero Long expectedVersion
) {
    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unexpected status update field: " + name);
    }
}
