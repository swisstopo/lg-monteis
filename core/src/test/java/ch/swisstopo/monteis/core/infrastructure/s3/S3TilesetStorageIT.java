package ch.swisstopo.monteis.core.infrastructure.s3;

import static org.junit.jupiter.api.Assertions.*;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.itconfig.S3TestcontainersConfiguration;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.sync.RequestBody;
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
  void should_return_content_and_size_of_a_stored_file() throws Exception {
    // given
    byte[] expected = "{\"root\":{}}".getBytes(StandardCharsets.UTF_8);
    store(1, "tileset.json", expected);

    // when
    try (InputStreamWithByteSize loaded = storage.load(1, "tileset.json")) {
      // then
      assertEquals(expected.length, loaded.bytesize());
      assertArrayEquals(expected, loaded.in().readAllBytes());
    }
  }

  @Test
  void should_not_find_a_missing_file() {
    assertThrows(ObjectNotFoundException.class, () -> storage.load(1, "tile_99.glb"));
  }

  @Test
  void should_keep_the_current_id() {
    assertEquals(OptionalInt.empty(), storage.loadCurrentId());

    storage.storeCurrentId(29_800_000);

    assertEquals(OptionalInt.of(29_800_000), storage.loadCurrentId());
    s3.deleteObject(
        request -> request.bucket(S3TestcontainersConfiguration.BUCKET).key("tilesets/current"));
  }

  @Test
  void should_find_the_highest_id_that_has_files() {
    // given: 200 sorts before 99 in S3
    store(99, "tileset.json", new byte[] {1});
    store(200, "tile_0.glb", new byte[] {1});

    // when / then
    assertEquals(OptionalInt.of(200), storage.loadHighestId());
  }

  @Test
  void should_delete_only_older_tilesets() {
    // given: 10 sorts before 9 in S3
    for (int id : new int[] {8, 9, 10, 100}) {
      store(id, "tileset.json", new byte[] {1});
      store(id, "tile_0.glb", new byte[] {1});
    }
    s3.putObject(
        request -> request.bucket(S3TestcontainersConfiguration.BUCKET).key("sensor-documents/1/2"),
        RequestBody.fromString("keep"));

    // when
    storage.deleteOlderThan(10);

    // then
    assertEquals(
        List.of(
            "tilesets/10/tile_0.glb",
            "tilesets/10/tileset.json",
            "tilesets/100/tile_0.glb",
            "tilesets/100/tileset.json"),
        listKeys("tilesets/1").stream().filter(key -> key.startsWith("tilesets/10")).toList());
    assertEquals(List.of(), listKeys("tilesets/8/"));
    assertEquals(List.of(), listKeys("tilesets/9/"));
    assertEquals(1, listKeys("sensor-documents/").size());
  }

  private static void store(int tilesetId, String fileName, byte[] content) {
    storage.store(
        tilesetId,
        DocumentMetadata.of(fileName, "application/octet-stream", content.length),
        new ByteArrayInputStream(content));
  }

  private static List<String> listKeys(String prefix) {
    return s3
        .listObjectsV2Paginator(
            ListObjectsV2Request.builder()
                .bucket(S3TestcontainersConfiguration.BUCKET)
                .prefix(prefix)
                .build())
        .contents()
        .stream()
        .map(S3Object::key)
        .sorted()
        .toList();
  }
}
