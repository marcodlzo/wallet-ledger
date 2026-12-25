package com.example.wallet.ledger;

import java.time.Instant;
import java.util.UUID;

/** What a customer agreed to before an agent pays out their money. */
public record Consent(UUID id, Instant givenAt) {

}
