package ch.swisstopo.monteis.core.infrastructure.s3;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetStorage;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.OptionalInt;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Keeps each file under {@code <keyPrefix><tilesetId>/<fileName>}, and the id of the current
 * tileset as a 4 byte integer under {@code <keyPrefix>current}.
 */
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

  @Override
  public OptionalInt loadCurrentId() {
    try {
      byte[] id = s3.getObjectAsBytes(getRequest(currentIdKey())).asByteArrayUnsafe();
      return OptionalInt.of(ByteBuffer.wrap(id).getInt());
    } catch (NoSuchKeyException _) {
      return OptionalInt.empty();
    }
  }

  @Override
  public void storeCurrentId(int tilesetId) {
    byte[] id = ByteBuffer.allocate(Integer.BYTES).putInt(tilesetId).array();
    s3.putObject(request -> request.bucket(bucket).key(currentIdKey()), RequestBody.fromBytes(id));
  }

  @Override
  public OptionalInt loadHighestId() {
    // with the delimiter S3 lists each tileset once instead of all its files
    ListObjectsV2Request request =
        ListObjectsV2Request.builder().bucket(bucket).prefix(keyPrefix).delimiter("/").build();
    return s3.listObjectsV2Paginator(request).commonPrefixes().stream()
        .map(tileset -> tilesetIdOf(tileset.prefix()))
        .flatMapToInt(OptionalInt::stream)
        .max();
  }

  @Override
  public void store(int tilesetId, DocumentMetadata metadata, InputStream content) {
    PutObjectRequest request =
        PutObjectRequest.builder()
            .bucket(bucket)
            .key(objectKeyOf(tilesetId, metadata.fileName()))
            .contentType(metadata.contentType())
            .contentLength(metadata.sizeBytes())
            .build();
    s3.putObject(request, RequestBody.fromInputStream(content, metadata.sizeBytes()));
  }

  @Override
  public InputStreamWithByteSize load(int tilesetId, String fileName) {
    try {
      ResponseInputStream<GetObjectResponse> object =
          s3.getObject(getRequest(objectKeyOf(tilesetId, fileName)));
      return new InputStreamWithByteSize(object, object.response().contentLength());
    } catch (NoSuchKeyException _) {
      throw new ObjectNotFoundException(TilesetStorage.class);
    }
  }

  @Override
  public void deleteOlderThan(int tilesetId) {
    ListObjectsV2Request listRequest =
        ListObjectsV2Request.builder().bucket(bucket).prefix(keyPrefix).build();
    // a page holds up to 1000 objects, as many as S3 deletes in one request
    for (ListObjectsV2Response page : s3.listObjectsV2Paginator(listRequest)) {
      List<ObjectIdentifier> outdated =
          page.contents().stream()
              .filter(object -> isOlderThan(tilesetId, object.key()))
              .map(object -> ObjectIdentifier.builder().key(object.key()).build())
              .toList();
      if (outdated.isEmpty()) {
        continue;
      }

      DeleteObjectsResponse response =
          s3.deleteObjects(request ->
              request.bucket(bucket).delete(delete -> delete.objects(outdated).quiet(true)));
      if (!response.errors().isEmpty()) {
        throw new IllegalStateException("S3 reported deletion errors: " + response.errors());
      }
    }
  }

  private boolean isOlderThan(int tilesetId, String key) {
    OptionalInt id = tilesetIdOf(key);
    return id.isPresent() && id.getAsInt() < tilesetId;
  }

  /** Empty if the key does not belong to a tileset, above all for the current id. */
  private OptionalInt tilesetIdOf(String key) {
    String path = key.substring(keyPrefix.length());
    return path.matches("\\d{1,9}/.*")
        ? OptionalInt.of(Integer.parseInt(path.substring(0, path.indexOf('/'))))
        : OptionalInt.empty();
  }

  private GetObjectRequest getRequest(String key) {
    return GetObjectRequest.builder().bucket(bucket).key(key).build();
  }

  private String currentIdKey() {
    return keyPrefix + "current";
  }

  private String objectKeyOf(int tilesetId, String fileName) {
    return keyPrefix + tilesetId + "/" + fileName;
  }
}
