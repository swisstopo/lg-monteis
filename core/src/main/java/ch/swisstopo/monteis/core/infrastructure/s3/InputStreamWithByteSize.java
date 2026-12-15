package ch.swisstopo.monteis.core.infrastructure.s3;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Holds an input stream and the size of its content in bytes.
 *
 * <p>This record takes ownership of the supplied stream. Close this instance when
 * finished reading to close the underlying stream as well.
 *
 * This class is handy to not have to recalculate the size of the input stream,
 * when we had it in the first place (for instance in the s3 response)
 *
 * @param in the content stream; must not be {@code null}
 * @param bytesize the content size in bytes
 */
public record InputStreamWithByteSize(InputStream in, long bytesize) implements AutoCloseable {
  public InputStreamWithByteSize {
    Objects.requireNonNull(in, "inputStream");
  }

  /**
   * Closes the underlying input stream.
   *
   * @throws IOException if an I/O error occurs while closing the stream
   */
  @Override
  public void close() throws IOException {
    in.close();
  }
}
