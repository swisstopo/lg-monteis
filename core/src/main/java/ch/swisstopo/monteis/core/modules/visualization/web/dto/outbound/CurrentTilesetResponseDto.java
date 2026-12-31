package ch.swisstopo.monteis.core.modules.visualization.web.dto.outbound;

import io.swagger.v3.oas.annotations.media.Schema;

public record CurrentTilesetResponseDto(
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int id) {}
