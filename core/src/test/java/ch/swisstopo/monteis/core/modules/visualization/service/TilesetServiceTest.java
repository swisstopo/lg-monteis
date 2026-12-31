package ch.swisstopo.monteis.core.modules.visualization.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.*;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetStorage;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetUploadAlreadyRunningException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

class TilesetServiceTest {

  private static final int MINUTES = 1_000;
  private static final MultipartFile TILESET = tileset("tile_0.glb");
  private static final List<MultipartFile> FILES = List.of(TILESET, file("tile_0.glb"));

  private final TilesetStorage storage = mock(TilesetStorage.class);
  private final LockProvider lockProvider = mock(LockProvider.class);
  private final SimpleLock lock = mock(SimpleLock.class);
  private final TilesetService service =
      new TilesetService(
          storage,
          lockProvider,
          Clock.fixed(Instant.ofEpochSecond(MINUTES * 60L), ZoneOffset.UTC),
          JsonMapper.shared());

  @BeforeEach
  void setUp() {
    given(lockProvider.lock(any())).willReturn(Optional.of(lock));
    given(storage.loadCurrentId()).willReturn(OptionalInt.empty());
    given(storage.loadHighestId()).willReturn(OptionalInt.empty());
  }

  @Test
  void should_reject_an_upload_without_files() {
    assertRejected(List.of(), "tiles.upload.empty");
  }

  @Test
  void should_reject_an_upload_without_tileset_json() {
    assertRejected(List.of(file("tile_1.glb")), "tiles.upload.missingTileset");
  }

  @Test
  void should_reject_other_file_names() {
    assertRejected(List.of(TILESET, file("../other.json")), "tiles.upload.rejectedFileName");
  }

  @Test
  void should_reject_two_files_with_the_same_name() {
    assertRejected(
        List.of(TILESET, file("tile_0.glb"), file("tile_0.glb")), "tiles.upload.duplicateFile");
    assertRejected(List.of(TILESET, TILESET, file("tile_0.glb")), "tiles.upload.duplicateFile");
  }

  @Test
  void should_reject_an_empty_file() {
    assertRejected(List.of(TILESET, file("tile_0.glb", "")), "tiles.upload.emptyFile");
  }

  @Test
  void should_reject_a_tileset_whose_tiles_are_not_all_uploaded() {
    assertRejected(
        List.of(tileset("tile_0.glb", "tile_1.glb"), file("tile_0.glb")),
        "tiles.upload.missingTile");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"root\":{\"content\":{\"uri\":\"tileset.json\"}}}",
        "{\"root\":{\"content\":{}}}",
        "{\"root\":{\"content\":{\"uri\":{}}}}"
      })
  void should_reject_a_content_that_is_not_a_tile(String content) {
    assertRejected(
        List.of(file("tileset.json", content), file("tile_0.glb")), "tiles.upload.missingTile");
  }

  // cut off, not JSON, without any tile, and with a uri outside of the tiles
  @ParameterizedTest
  @ValueSource(strings = {"{\"root\":{", "content", "{}", "{\"extras\":{\"uri\":\"tile_0.glb\"}}"})
  void should_reject_an_unusable_tileset_json(String content) {
    assertRejected(
        List.of(file("tileset.json", content), file("tile_0.glb")), "tiles.upload.invalidTileset");
  }

  private void assertRejected(List<MultipartFile> files, String messageKey) {
    ObjectBusinessValidationException exception =
        assertThrows(ObjectBusinessValidationException.class, () -> service.store(files));

    assertEquals(messageKey, exception.getMessageKey());
    verifyNoInteractions(storage, lockProvider);
  }

  @Test
  void should_switch_to_the_first_tileset_after_all_files_are_stored() {
    // given
    List<MultipartFile> files =
        Stream.concat(
                Stream.of(TILESET),
                IntStream.range(0, 20).mapToObj(i -> file("tile_" + i + ".glb")))
            .toList();

    // when
    service.store(files);

    // then
    InOrder inOrder = inOrder(storage, lock);
    inOrder
        .verify(storage, times(21))
        .store(eq(MINUTES), any(DocumentMetadata.class), any(InputStream.class));
    inOrder.verify(storage).storeCurrentId(MINUTES);
    inOrder.verify(lock).unlock();
    verify(storage)
        .store(
            eq(MINUTES),
            eq(DocumentMetadata.of("tileset.json", "application/json", TILESET.getSize())),
            any());
    verify(storage)
        .store(eq(MINUTES), eq(DocumentMetadata.of("tile_7.glb", "model/gltf-binary", 7)), any());
    verify(storage, never()).deleteOlderThan(anyInt());
  }

  // 5: an id from the counter used before, 1000: a second upload within the same minute
  @ParameterizedTest
  @CsvSource({"5, 1000", "1000, 1001", "2000, 2001"})
  void should_never_reuse_an_id_and_keep_the_previous_tileset(int previousId, int newId) {
    // given
    given(storage.loadCurrentId()).willReturn(OptionalInt.of(previousId));

    // when
    service.store(FILES);

    // then
    verify(storage).storeCurrentId(newId);
    verify(storage).deleteOlderThan(previousId);
  }

  @Test
  void should_not_reuse_the_id_of_a_failed_upload() {
    // given
    given(storage.loadCurrentId()).willReturn(OptionalInt.of(MINUTES - 1));
    given(storage.loadHighestId()).willReturn(OptionalInt.of(MINUTES));

    // when
    service.store(FILES);

    // then
    verify(storage, times(2)).store(eq(MINUTES + 1), any(), any());
    verify(storage).storeCurrentId(MINUTES + 1);
    verify(storage).deleteOlderThan(MINUTES - 1);
  }

  @Test
  void should_keep_the_current_tileset_when_a_file_cannot_be_stored() {
    // given
    IllegalStateException failure = new IllegalStateException("S3 is down");
    willThrow(failure)
        .given(storage)
        .store(anyInt(), argThat(file -> file.fileName().equals("tile_1.glb")), any());
    List<MultipartFile> files = List.of(TILESET, file("tile_0.glb"), file("tile_1.glb"));

    // when
    assertThrows(RuntimeException.class, () -> service.store(files));

    // then
    verify(storage, never()).storeCurrentId(anyInt());
    verify(storage, never()).deleteOlderThan(anyInt());
    verify(lock).unlock();
  }

  @Test
  void should_succeed_even_if_the_old_tilesets_cannot_be_deleted() {
    // given
    given(storage.loadCurrentId()).willReturn(OptionalInt.of(5));
    willThrow(new IllegalStateException("S3 is down")).given(storage).deleteOlderThan(5);

    // when
    assertDoesNotThrow(() -> service.store(FILES));

    // then
    verify(storage).storeCurrentId(MINUTES);
    verify(lock).unlock();
  }

  @Test
  void should_refuse_a_second_upload_at_the_same_time() {
    // given
    given(lockProvider.lock(any())).willReturn(Optional.empty());

    // when
    assertThrows(TilesetUploadAlreadyRunningException.class, () -> service.store(FILES));

    // then
    verifyNoInteractions(storage);
  }

  @Test
  void should_load_a_file_of_the_requested_tileset() {
    // given
    InputStreamWithByteSize expected =
        new InputStreamWithByteSize(new ByteArrayInputStream(new byte[3]), 3);
    given(storage.load(12, "tile_7.glb")).willReturn(expected);

    // when / then
    assertSame(expected, service.getFile(12, "tile_7.glb"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"../current", "other.json", "tile_1.glb.bak"})
  void should_not_look_for_other_files(String fileName) {
    assertThrows(ObjectNotFoundException.class, () -> service.getFile(12, fileName));

    verifyNoInteractions(storage);
  }

  @Test
  void should_find_no_current_tileset_before_the_first_upload() {
    assertThrows(ObjectNotFoundException.class, service::getCurrentId);
  }

  /** Nests the tiles like the webapp does. */
  private static MockMultipartFile tileset(String... uris) {
    String tiles =
        Stream.of(uris)
            .map("{\"children\":[{\"content\":{\"uri\":\"%s\"}}]}"::formatted)
            .collect(Collectors.joining(","));
    return file("tileset.json", "{\"root\":{\"children\":[" + tiles + "]}}");
  }

  private static MockMultipartFile file(String name) {
    return file(name, "content");
  }

  private static MockMultipartFile file(String name, String content) {
    // browsers send no useful content type for the generated files
    return new MockMultipartFile("files", name, null, content.getBytes(StandardCharsets.UTF_8));
  }
}
