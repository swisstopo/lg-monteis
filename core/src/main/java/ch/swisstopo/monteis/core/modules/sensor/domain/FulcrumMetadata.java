package ch.swisstopo.monteis.core.modules.sensor.domain;

import java.util.UUID;

public record FulcrumMetadata(UUID fulcrumId, String name, Coordinates coordinates) {}
