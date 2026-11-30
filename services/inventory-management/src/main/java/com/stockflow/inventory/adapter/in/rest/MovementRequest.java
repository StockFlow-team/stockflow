package com.stockflow.inventory.adapter.in.rest;

import com.stockflow.inventory.domain.model.MovementCommand;
import com.stockflow.inventory.domain.model.MovementType;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

public record MovementRequest(

        @NotNull
        UUID movementId,

        @NotNull
        UUID productId,

        @NotNull
        MovementType type,

        @NotNull
        @Positive
        @Max(MovementCommand.MAX_MOVEMENT_QUANTITY)
        Long quantity

) {

    public MovementCommand toCommand() {
        return new MovementCommand(
                movementId,
                productId,
                type,
                quantity
        );
    }
}
