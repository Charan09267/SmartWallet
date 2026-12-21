package com.MyApp.PayFlow.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record TransactionStatusDto(
        UUID transactionId,
        String status,
        BigDecimal amount
) {}
