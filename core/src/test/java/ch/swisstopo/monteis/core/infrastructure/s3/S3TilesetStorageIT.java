package ch.swisstopo.monteis.core.infrastructure.s3;

import static org.junit.jupiter.api.Assertions.*;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.itconfig.S3TestcontainersConfiguration;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Object;

@Testcontainers
class S3TilesetStorageIT {

  private static final String EXPERIMENT_KEY_PREFIX = "experiment-documents/";
  private static final String SENSOR_KEY_PREFIX = "sensor-documents/";

  @Container
  private static final GenericContainer<?> S3_MOCK = S3TestcontainersConfiguration.s3Mock();

  private static S3Client s3;
  private static S3TilesetStorage storage;

  @BeforeAll
  static void createStorage() {
    DocumentStorageProperties properties =
        new DocumentStorageProperties(
            S3TestcontainersConfiguration.BUCKET,
            "eu-central-1",
            EXPERIMENT_KEY_PREFIX,
            SENSOR_KEY_PREFIX,
            "fulcrum-documents/",
            "tilesets/",
            Duration.ofSeconds(60),
            Duration.ofSeconds(30),
            URI.create(S3TestcontainersConfiguration.endpointOf(S3_MOCK)));
    s3 = new S3Config().s3Client(properties);
    storage = new S3TilesetStorage(s3, properties);
  }

  @AfterAll
  static void closeClient() {
    if (s3 != null) {
      s3.close();
    }
  }

  @Test
  void storeAndLoadReturnsContentAndByteSize() throws Exception {
    String prefix = uniquePrefix();
    String filename = "tileset.json";
    byte[] expected = "{\"root\":{}}".getBytes(StandardCharsets.UTF_8);
    DocumentMetadata metadata = DocumentMetadata.of(filename, "application/json", expected.length);

    storage.store(prefix, metadata, new ByteArrayInputStream(expected));

    try (InputStreamWithByteSize loaded = storage.load(prefix, filename)) {

      assertEquals(expected.length, loaded.bytesize());
      byte[] content = loaded.in().readAllBytes();
      assertArrayEquals(expected, content);
    }
  }

  @Test
  void storeIntAndLoadIntRoundTripsValue() throws IOException {
    String prefix = uniquePrefix();
    int expected = 0;

    storage.storeInt(prefix, "current", expected);

    assertEquals(expected, storage.loadInt(prefix, "current"));
  }

  @Test
  void loadIntThrowsEofExceptionWhenStoredValueIsShorterThanFourBytes() {
    String prefix = uniquePrefix();
    byte[] tooShort = {0x01, 0x02};

    storage.store(
        prefix,
        DocumentMetadata.of("current", "application/octet-stream", tooShort.length),
        new ByteArrayInputStream(tooShort));

    assertThrows(EOFException.class, () -> storage.loadInt(prefix, "current"));
  }

  @Test
  void deleteAllWithPrefixDeletesMatchingObjectsButKeepsNeighboringPrefix() {
    String prefix = uniquePrefix();
    String neighboringPrefix = prefix + "-neighbor";

    storeText(prefix, "one.txt", "one");
    storeText(prefix, "nested/two.txt", "two");
    storeText(neighboringPrefix, "keep.txt", "keep");

    storage.deleteAllWithPrefix(prefix);

    assertTrue(listKeys(prefix).isEmpty());
    assertEquals(1, listKeys(neighboringPrefix).size());
  }

  @Test
  void deleteAllWithPrefixRejectsEmptyPrefix() {
    assertThrows(IllegalArgumentException.class, () -> storage.deleteAllWithPrefix(""));
  }

  private static String uniquePrefix() {
    return "it-" + UUID.randomUUID();
  }

  private static void storeText(String prefix, String filename, String text) {
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    storage.store(
        prefix,
        DocumentMetadata.of(filename, "text/plain", bytes.length),
        new ByteArrayInputStream(bytes));
  }

  private static List<String> listKeys(String prefix) {
    return s3
        .listObjectsV2Paginator(
            ListObjectsV2Request.builder()
                .bucket(S3TestcontainersConfiguration.BUCKET)
                .prefix("tilesets/" + prefix + "/")
                .build())
        .contents()
        .stream()
        .map(S3Object::key)
        .toList();
  }
}
