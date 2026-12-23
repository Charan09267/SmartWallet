package com.MyApp.PayFlow.events;

import java.util.UUID;

public record OutboxClaim(
        UUID eventId,
        UUID claimToken
) {}
