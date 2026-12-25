package com.example.wallet.user;

import java.util.UUID;

/**
 * The user ended logins that may have been stolen. It is published inside the transaction that
 * ends them, while the user is locked, so a listener can undo what such a login prepared.
 */
public record LoginsRevoked(UUID userId) {
}
