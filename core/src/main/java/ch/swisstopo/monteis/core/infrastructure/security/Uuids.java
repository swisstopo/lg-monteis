package ch.swisstopo.monteis.core.infrastructure.security;

import java.util.Optional;
import java.util.UUID;

final class Uuids {

  private Uuids() {}

  static Optional<UUID> tryParse(String value) {
    try {
      return Optional.of(UUID.fromString(value));
    } catch (IllegalArgumentException _) {
      return Optional.empty();
    }
  }
}
