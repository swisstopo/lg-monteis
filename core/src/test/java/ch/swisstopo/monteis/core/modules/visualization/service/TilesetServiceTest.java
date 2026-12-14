package ch.swisstopo.monteis.core.modules.visualization.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ch.swisstopo.monteis.core.infrastructure.document.DocumentMetadata;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetStorage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

class TilesetServiceTest {
  private TilesetStorage storage;
  private TilesetService service;

  @BeforeEach
  void setUp() {
    storage = mock(TilesetStorage.class);
    service = new TilesetService(storage);
  }

  @Test
  void store_rejectsEmptyFileList() {
    assertThrows(ObjectBusinessValidationException.class, () -> service.store(List.of()));

    verifyNoInteractions(storage);
  }

  @Test
  void store_rejectsMissingTileset() {
    List<MultipartFile> tiles = List.of(file("tile_1.glb", "model/gltf-binary", "tile bytes"));

    assertThrows(ObjectBusinessValidationException.class, () -> service.store(tiles));

    verifyNoInteractions(storage);
  }

  @Test
  void store_rejectsUnsupportedFilename() {
    MultipartFile tileset = file("tileset.json", "application/json", "{}");
    MultipartFile invalid = file("../other.json", "application/json", "{}");
    List<MultipartFile> tiles = List.of(tileset, invalid);

    assertThrows(ObjectBusinessValidationException.class, () -> service.store(tiles));

    verifyNoInteractions(storage);
  }

  @Test
  void store_uploadsFilesAndSetsInitialPointerWhenNoCurrentKeyExists() throws Exception {
    given(storage.loadInt("", "current")).willThrow(missingKey());

    MultipartFile tileset = file("tileset.json", "application/json", "{\"root\":{}}");
    MultipartFile tile = file("tile_1.glb", "model/gltf-binary", "tile bytes");

    service.store(List.of(tileset, tile));

    verify(storage, times(2)).store(eq("0"), any(DocumentMetadata.class), any(InputStream.class));
    verify(storage).storeInt("", "current", 0);
    verify(storage, never()).deleteAllWithPrefix(anyString());
  }

  @Test
  void storeIncrementsCurrentPointerAndDeletesOlderPrefix() throws Exception {
    given(storage.loadInt("", "current")).willReturn(4);

    service.store(List.of(file("tileset.json", "application/json", "{}")));

    verify(storage).store(eq("5"), any(DocumentMetadata.class), any(InputStream.class));
    verify(storage).storeInt("", "current", 5);
    verify(storage).deleteAllWithPrefix("3");
  }

  @Test
  void getTileLoadsFromCurrentPrefix() throws Exception {
    given(storage.loadInt("", "current")).willReturn(12);
    InputStreamWithByteSize expected = input("tile bytes");
    given(storage.load("12", "tile_7.glb")).willReturn(expected);

    assertSame(expected, service.getTile("tile_7.glb"));

    verify(storage).loadInt("", "current");
    verify(storage).load("12", "tile_7.glb");
    verifyNoMoreInteractions(storage);
  }

  @Test
  void getTilesetLoadsFromCurrentPrefix() throws Exception {
    given(storage.loadInt("", "current")).willReturn(12);
    InputStreamWithByteSize expected = input("{\"root\":{}}");
    given(storage.load("12", "tileset.json")).willReturn(expected);

    assertSame(expected, service.getTileset());
  }

  @Test
  void getTileUsesPrefixZeroWhenCurrentKeyDoesNotExist() throws Exception {
    given(storage.loadInt("", "current")).willThrow(missingKey());
    given(storage.load("-1", "tile_1.glb")).willThrow(missingKey());
    assertThrows(NoSuchKeyException.class, () -> service.getTile("tile_1.glb"));

    verify(storage).loadInt("", "current");
    verify(storage).load("-1", "tile_1.glb");
    verifyNoMoreInteractions(storage);
  }

  @Test
  void getCurrentIdTestNotExisting() throws Exception {
    given(storage.loadInt("", "current")).willThrow(missingKey());
    assertEquals(-1, service.getCurrentId());
  }

  @Test
  void getCurrentIdTest() throws Exception {
    given(storage.loadInt("", "current")).willReturn(42);
    assertEquals(42, service.getCurrentId());
  }

  private static MockMultipartFile file(String name, String contentType, String contents) {
    return new MockMultipartFile(
        "files", name, contentType, contents.getBytes(StandardCharsets.UTF_8));
  }

  private static InputStreamWithByteSize input(String contents) {
    byte[] bytes = contents.getBytes(StandardCharsets.UTF_8);
    return new InputStreamWithByteSize(new ByteArrayInputStream(bytes), bytes.length);
  }

  private static NoSuchKeyException missingKey() {
    return NoSuchKeyException.builder().message("Key not found").build();
  }
}
