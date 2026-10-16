package ch.swisstopo.monteis.core.infrastructure.s3;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetStorage;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Component
public class S3TilesetStorage implements TilesetStorage {

  private final S3Client s3;
  private final String bucket;
  private final String keyPrefix;

  public S3TilesetStorage(S3Client s3, DocumentStorageProperties properties) {
    this.s3 = s3;
    this.bucket = properties.bucket();
    this.keyPrefix = properties.tilesetKeyPrefix();
  }

  /**
   * Get the path-like prefix for storing tileset in s3.
   * @param
   *
   */
  private String getPrefix(String prefix) {
    return this.keyPrefix + prefix + (prefix == "" ? "" : "/");
  }

  private String objectKeyOf(String prefix, String filename) {
    return this.getPrefix(prefix) + filename;
  }

  public void store(String prefix, DocumentMetadata metadata, InputStream content) {
    PutObjectRequest request =
        PutObjectRequest.builder()
            .bucket(bucket)
            .key(objectKeyOf(prefix, metadata.fileName()))
            .contentType(metadata.contentType())
            .contentLength(metadata.sizeBytes())
            .build();
    s3.putObject(request, RequestBody.fromInputStream(content, metadata.sizeBytes()));
  }

  /**
   * Store an int from the specified prefix and filename.
   *
   * @throws IOException if an I/O error occurs while loading data from s3.
   * @throws NoSuchKeyException if the requested S3 object does not exist
   */
  public void storeInt(String prefix, String filename, int value) {
    byte[] bytes = ByteBuffer.allocate(Integer.BYTES).putInt(value).array();

    InputStream stream = new ByteArrayInputStream(bytes);
    DocumentMetadata metadata =
        DocumentMetadata.of(filename, "application/octet-stream", bytes.length);
    this.store(prefix, metadata, stream);
  }

  public InputStreamWithByteSize load(String prefix, String filename) {
    GetObjectRequest request =
        GetObjectRequest.builder().bucket(bucket).key(objectKeyOf(prefix, filename)).build();
    ResponseInputStream<GetObjectResponse> object = s3.getObject(request);
    long bytesize = object.response().contentLength();

    return new InputStreamWithByteSize(object, bytesize);
  }

  /**
   * Load an int from the specified prefix and filename.
   *
   * @param prefix
   * @param filename
   * @throws IOException if an I/O error occurs while loading data from s3.
   * @throws NoSuchKeyException if the requested S3 object does not exist
   */
  public int loadInt(String prefix, String filename) throws IOException {
    try (InputStreamWithByteSize in = load(prefix, filename)) {
      byte[] bytes = in.in().readNBytes(Integer.BYTES);

      if (bytes.length != Integer.BYTES) {
        throw new EOFException("Expected 4 bytes");
      }

      int result = ByteBuffer.wrap(bytes).getInt();
      return result;
    }
  }

  public void delete(String prefix, String filename) {
    s3.deleteObject(
        DeleteObjectRequest.builder().bucket(bucket).key(objectKeyOf(prefix, filename)).build());
  }

  /**
   * Delete all the files living under the specified prefix. For safety reason,
   * this does not allow empty prefix, to avoid deleting the entire tileset s3
   * storage.
   *
   * @param prefix
   */
  public void deleteAllWithPrefix(String prefix) {
    Objects.requireNonNull(prefix, "prefix");

    // An empty prefix matches every object in the bucket "tileset/" subspace, let's
    // guard this
    // if we ever need to do that, we can remove this or add a "force" boolean
    // parameter
    if (prefix.isEmpty()) {
      throw new IllegalArgumentException("Prefix must not be empty");
    }

    ListObjectsV2Request listRequest =
        ListObjectsV2Request.builder().bucket(bucket).prefix(getPrefix(prefix)).build();
    for (ListObjectsV2Response page : s3.listObjectsV2Paginator(listRequest)) {
      if (page.contents().isEmpty()) {
        continue;
      }

      // Note: s3 supports up to 1000 object deletions in the same query
      // the pagination API happens to have the same max number of elements in each
      // page
      List<ObjectIdentifier> keys =
          page.contents().stream()
              .map(object -> ObjectIdentifier.builder().key(object.key()).build())
              .toList();

      DeleteObjectsResponse response =
          s3.deleteObjects(
              DeleteObjectsRequest.builder()
                  .bucket(bucket)
                  .delete(Delete.builder().objects(keys).quiet(true).build())
                  .build());

      if (!response.errors().isEmpty()) {
        throw new IllegalStateException("S3 reported deletion errors: " + response.errors());
      }
    }
  }
}
