package com.MyApp.PayFlow.events;

import java.util.UUID;

public record ExecutionClaim(
        UUID executionId,
        UUID claimToken
) {}
