package com.example.stocktrading.model;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record OrderRequest(
        @NotBlank String symbol,
        @NotNull Side side,
        @Min(1) @Max(100000) int quantity) {
}
