package ch.swisstopo.monteis.core.modules.visualization.web;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.modules.visualization.service.TilesetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.io.EOFException;
import java.io.IOException;
import java.util.List;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Receives a 3D Tiles tileset generated client-side (see the frontend's {@code
 * tiling.worker.ts}, which tiles an uploaded IFC file entirely in a Web
 * Worker). This class is the backend part for this logic as well as the serving of those files.
 */
@RestController
@RequestMapping(ApiPaths.TILES)
public class TilesetController {

  private final TilesetService service;

  public TilesetController(TilesetService service) {
    this.service = service;
  }

  @Operation(
      summary = "Upload a browser-tiled 3D Tiles tileset",
      description =
          "Accepts tileset.json plus its tile_N.glb files, produced client-side from an IFC"
              + " upload, and replaces the tileset served at /model/tiles/**.")
  @ApiResponse(responseCode = "201", description = "Tileset stored and now being served")
  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<Void> upload(@RequestParam("files") List<MultipartFile> files)
      throws IOException, EOFException, NumberFormatException {
    service.store(files);
    return ResponseEntity.status(HttpStatus.CREATED).build();
  }

  @Operation(
      summary = "Get the tileset of the latest conversion",
      description = "Retreives the latest tileset.json stored in s3")
  @ApiResponse(
      responseCode = "200",
      description = "Successfully retrieved the json tileset",
      content =
          @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(type = "object")))
  @GetMapping(path = ApiPaths.TILESET_CONTENT)
  public ResponseEntity<StreamingResponseBody> downloadTileset() throws IOException {
    InputStreamWithByteSize object = this.service.getTileset();
    StreamingResponseBody body =
        output -> {
          try (object) {
            object.in().transferTo(output);
          }
        };

    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_JSON)
        .contentLength(object.bytesize())
        .body(body);
  }

  @Operation(
      summary = "Get the tiles of the latest conversion",
      description = "Retreives an arbitrary tile stored in s3")
  @ApiResponse(
      responseCode = "200",
      description = "Successfully retrieved a glb tile",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE,
              schema = @Schema(type = "string", format = "binary")))
  @GetMapping(path = ApiPaths.TILES_CONTENT)
  public ResponseEntity<InputStreamResource> downloadTile(@PathVariable String tileId)
      throws IOException {
    InputStreamWithByteSize streamAndSize = this.service.getTile(tileId);

    return ResponseEntity.ok()
        .contentLength(streamAndSize.bytesize())
        .contentType(MediaType.APPLICATION_OCTET_STREAM)
        .body(new InputStreamResource(streamAndSize.in()));
  }
}
