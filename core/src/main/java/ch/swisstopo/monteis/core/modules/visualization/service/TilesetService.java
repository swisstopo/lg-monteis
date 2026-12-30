package ch.swisstopo.monteis.core.modules.visualization.service;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetStorage;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetUploadAlreadyRunningException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Gatherers;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Stores the 3D Tiles tilesets that the webapp generates from an IFC file (see its {@code
 * tiling.worker.ts}). The files of a tileset never change, a new upload gets a new id.
 */
@Service
public class TilesetService {
  private static final Logger log = LoggerFactory.getLogger(TilesetService.class);

  private static final String TILESET_FILENAME = "tileset.json";
  private static final Pattern TILE_FILENAME = Pattern.compile("tile_\\d+\\.glb");

  private static final String LOCK_NAME = "tileset-upload";
  // kept alive while the upload runs, so this only limits how long a dead pod blocks the next one
  private static final Duration LOCK_AT_MOST_FOR = Duration.ofMinutes(2);

  private static final int PARALLEL_UPLOADS = 8;

  private final TilesetStorage storage;
  private final LockProvider lockProvider;
  private final Clock clock;

  public TilesetService(TilesetStorage storage, LockProvider lockProvider, Clock clock) {
    this.storage = storage;
    this.lockProvider = lockProvider;
    this.clock = clock;
  }

  /**
   * Stores {@code tileset.json} and its GLB files as the new current tileset. The previous one is
   * kept for the viewers that still show it, the ones before are deleted.
   */
  public void store(List<MultipartFile> files) {
    validate(files);
    SimpleLock lock =
        lockProvider
            .lock(
                new LockConfiguration(clock.instant(), LOCK_NAME, LOCK_AT_MOST_FOR, Duration.ZERO))
            .orElseThrow(TilesetUploadAlreadyRunningException::new);
    try {
      OptionalInt previousId = storage.loadCurrentId();
      int id = nextId(previousId);
      files.stream()
          .gather(Gatherers.mapConcurrent(PARALLEL_UPLOADS, file -> storeFile(id, file)))
          .forEach(name -> log.debug("Stored {} of tileset {}", name, id));
      storage.storeCurrentId(id);
      log.info("Stored tileset {} with {} files", id, files.size());

      previousId.ifPresent(this::deleteOlderThan);
    } finally {
      lock.unlock();
    }
  }

  public int getCurrentId() {
    return storage
        .loadCurrentId()
        .orElseThrow(() -> new ObjectNotFoundException(TilesetStorage.class));
  }

  public InputStreamWithByteSize getFile(int tilesetId, String fileName) {
    if (!isAllowedFilename(fileName)) {
      throw new ObjectNotFoundException(TilesetStorage.class);
    }
    return storage.load(tilesetId, fileName);
  }

  public static MediaType contentTypeOf(String fileName) {
    return TILESET_FILENAME.equals(fileName)
        ? MediaType.APPLICATION_JSON
        : MediaType.valueOf("model/gltf-binary");
  }

  private static void validate(List<MultipartFile> files) {
    if (files.isEmpty()) {
      throw new ObjectBusinessValidationException("tiles.upload.empty", Map.of());
    }
    for (MultipartFile file : files) {
      String filename = file.getOriginalFilename();
      if (filename == null || !isAllowedFilename(filename)) {
        throw new ObjectBusinessValidationException(
            "tiles.upload.rejectedFileName", Map.of("fileName", String.valueOf(filename)));
      }
    }
    if (files.stream().noneMatch(file -> TILESET_FILENAME.equals(file.getOriginalFilename()))) {
      throw new ObjectBusinessValidationException("tiles.upload.missingTileset", Map.of());
    }
  }

  /**
   * Browsers cache the files of a tileset by its id, so no id may ever come back. A plain counter
   * would start again after the storage was emptied, hence the minutes since 1970. A failed upload
   * leaves files behind without becoming the current tileset, so its id counts as used as well.
   */
  private int nextId(OptionalInt previousId) {
    int minutes = (int) TimeUnit.MILLISECONDS.toMinutes(clock.millis());
    int highestUsedId = Math.max(previousId.orElse(0), storage.loadHighestId().orElse(0));
    return Math.max(minutes, highestUsedId + 1);
  }

  private String storeFile(int tilesetId, MultipartFile file) {
    String name = file.getOriginalFilename();
    try (InputStream in = file.getInputStream()) {
      storage.store(
          tilesetId, DocumentMetadata.of(name, contentTypeOf(name).toString(), file.getSize()), in);
      return name;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // the new tileset is already in use, and the next upload deletes what is left over
  private void deleteOlderThan(int tilesetId) {
    try {
      storage.deleteOlderThan(tilesetId);
    } catch (RuntimeException e) {
      log.warn("Could not delete the tilesets older than {}", tilesetId, e);
    }
  }

  private static boolean isAllowedFilename(String filename) {
    return TILESET_FILENAME.equals(filename) || TILE_FILENAME.matcher(filename).matches();
  }
}
