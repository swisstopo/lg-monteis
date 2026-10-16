package ch.swisstopo.monteis.core.modules.visualization.service;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetStorage;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * Stores a browser-generated 3D Tiles tileset (see the frontend's {@code tiling.worker.ts}) in
 * {@link TilingProperties#outputDir()}, replacing whatever tileset was there before, so {@code
 * TileController} can serve it.
 */
@Service
public class TilesetService {
  private static final Logger log = LoggerFactory.getLogger(TilesetService.class);

  private static final String TILESET_FILENAME = "tileset.json";
  private static final Pattern TILE_FILENAME = Pattern.compile("tile_\\d+\\.glb");

  private final TilesetStorage storage;

  public TilesetService(TilesetStorage storage) {
    this.storage = storage;
  }

  /**
   * Stores a full tileset ({@code tileset.json} and GLB files) in the underlying storage.
   *
   * <p>Does not overwrite the current tileset. Instead, reads the {@code current}
   * pointer in S3, increments it, and stores the files under the new prefix. Then
   * deletes the tileset under the {@code current - 2} prefix, keeping at most two
   * tilesets in the underlying storage.
   *
   * @param files the tileset and GLB files to store
   */
  public void store(List<MultipartFile> files)
      throws IOException, EOFException, NumberFormatException {
    if (files.isEmpty()) {
      throw new ObjectBusinessValidationException("tiles.upload.empty", Map.of());
    }

    boolean hasTileset = false;
    for (MultipartFile file : files) {
      String filename = file.getOriginalFilename();
      if (filename == null || !isAllowedFilename(filename)) {
        throw new ObjectBusinessValidationException(
            "tiles.upload.rejectedFileName", Map.of("fileName", String.valueOf(filename)));
      }
      hasTileset |= filename.equals(TILESET_FILENAME);
    }
    if (!hasTileset) {
      throw new ObjectBusinessValidationException("tiles.upload.missingTileset", Map.of());
    }

    // get current prefix
    int current = this.getCurrentId() + 1;
    String prefix = String.valueOf(current);

    // then store all the files there
    for (MultipartFile file : files) {

      InputStream in = file.getInputStream();
      DocumentMetadata metadata =
          DocumentMetadata.of(file.getOriginalFilename(), file.getContentType(), file.getSize());
      storage.store(prefix, metadata, in);
    }
    // when it's done, update the pointer
    storage.storeInt("", "current", current);

    // keep the previous uploaded tileset, but delete the one before
    if (current >= 2) {
      storage.deleteAllWithPrefix(String.valueOf(current - 2));
    }

    log.info("Stored {} uploaded tile files in prefix {}", files.size(), prefix);
  }

  /**
   * Get the current tileset id.
   *
   * @return the next ID, or {@code -1} if no current ID is stored
   * @throws IOException if reading the stored value fails because there is not
   * enough bits, shouldn't happen and indicates a storage corruption
   */
  protected int getCurrentId() throws IOException {
    try {
      int currentId = this.storage.loadInt("", "current");
      return currentId;
    } catch (NoSuchKeyException e) {
      // The first time we store a tileset, we don't have this current file yet
      return -1;
    }
  }

  public InputStreamWithByteSize getTile(String tileName) throws IOException {
    int current = getCurrentId();
    return this.storage.load(String.valueOf(current), tileName);
  }

  public InputStreamWithByteSize getTileset() throws IOException {
    int current = getCurrentId();
    return this.storage.load(String.valueOf(current), "tileset.json");
  }

  private static boolean isAllowedFilename(String filename) {
    return TILESET_FILENAME.equals(filename) || TILE_FILENAME.matcher(filename).matches();
  }
}
