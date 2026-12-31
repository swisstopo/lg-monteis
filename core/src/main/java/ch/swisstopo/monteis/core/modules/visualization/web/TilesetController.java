package ch.swisstopo.monteis.core.modules.visualization.web;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.modules.visualization.service.TilesetService;
import ch.swisstopo.monteis.core.modules.visualization.web.dto.outbound.CurrentTilesetResponseDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Duration;
import java.util.List;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Receives the 3D Tiles tilesets that the webapp generates from an IFC file, and serves them. */
@RestController
public class TilesetController {

  private final TilesetService service;

  public TilesetController(TilesetService service) {
    this.service = service;
  }

  @Operation(
      summary = "Upload a 3D Tiles tileset",
      description =
          "Accepts tileset.json plus its tile_N.glb files, and makes them the current tileset.")
  @ApiResponse(responseCode = "201", description = "Tileset stored and now the current one")
  @PostMapping(path = ApiPaths.TILESETS, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<Void> uploadTileset(@RequestParam("files") List<MultipartFile> files) {
    service.store(files);
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  @Operation(summary = "Get the id of the current tileset")
  @ApiResponse(responseCode = "200", description = "The id for the address of the files")
  @GetMapping(path = ApiPaths.CURRENT_TILESET, produces = MediaType.APPLICATION_JSON_VALUE)
  public CurrentTilesetResponseDto getCurrentTileset() {
    return new CurrentTilesetResponseDto(service.getCurrentId());
  }

  @Operation(
      summary = "Get a file of a tileset",
      description = "Either its tileset.json or one of the tile_N.glb files next to it.")
  @ApiResponse(
      responseCode = "200",
      description = "The content of the file, which never changes",
      content = {
        @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(type = "string", format = "binary")),
        @Content(
            mediaType = "model/gltf-binary",
            schema = @Schema(type = "string", format = "binary"))
      })
  @GetMapping(ApiPaths.TILESET_FILE)
  public ResponseEntity<InputStreamResource> downloadTilesetFile(
      @PathVariable int tilesetId, @PathVariable String fileName) {
    InputStreamWithByteSize file = service.getFile(tilesetId, fileName);

    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
        .contentType(TilesetService.contentTypeOf(fileName))
        .contentLength(file.bytesize())
        .body(new InputStreamResource(file.in()));
  }
}
