package ch.swisstopo.monteis.core.infrastructure.tileset;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * Interface to interact with the tileset storage
 */
public interface TilesetStorage {
  /**
   * Stores {@code content}, which must be exactly {@link DocumentMetadata#sizeBytes()} long. The
   * length goes to the storage up front, the stream is not buffered to count it.
   */
  void store(String prefix, DocumentMetadata metadata, InputStream content);

  void storeInt(String prefix, String filename, int value);

  /** Opens the stored content under {@code key}. The caller closes it, it holds a connection. */
  InputStreamWithByteSize load(String prefix, String filename);

  int loadInt(String prefix, String filename) throws IOException, EOFException;

  void delete(String prefix, String filename);

  void deleteAllWithPrefix(String prefix);
}
