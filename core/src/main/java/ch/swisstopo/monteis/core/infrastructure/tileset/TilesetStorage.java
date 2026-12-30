package ch.swisstopo.monteis.core.infrastructure.tileset;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import java.io.InputStream;
import java.util.OptionalInt;

/** Holds the files of several tilesets, and which one of them is the current one. */
public interface TilesetStorage {

  /** Empty as long as no tileset was ever uploaded. */
  OptionalInt loadCurrentId();

  void storeCurrentId(int tilesetId);

  /** The highest id that has files, also those of a failed upload. Empty if there are none. */
  OptionalInt loadHighestId();

  /**
   * Stores {@code content}, which must be exactly {@link DocumentMetadata#sizeBytes()} long. The
   * length goes to the storage up front, the stream is not buffered to count it.
   */
  void store(int tilesetId, DocumentMetadata metadata, InputStream content);

  /**
   * Opens the stored file. The caller closes it, it holds a connection.
   *
   * @throws ObjectNotFoundException if there is no such file
   */
  InputStreamWithByteSize load(int tilesetId, String fileName);

  void deleteOlderThan(int tilesetId);
}
