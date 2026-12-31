package ch.swisstopo.monteis.core.modules.visualization.web;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetStorage;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetUploadAlreadyRunningException;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.visualization.service.TilesetService;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@ControllerTest(TilesetController.class)
class TilesetControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private TilesetService service;

  @Test
  void should_store_uploaded_tiles_and_return_201() throws Exception {
    MockMultipartFile tileset =
        new MockMultipartFile("files", "tileset.json", "application/json", "{}".getBytes());
    MockMultipartFile tile =
        new MockMultipartFile("files", "tile_0.glb", "model/gltf-binary", new byte[] {1, 2, 3});

    mockMvc
        .perform(
            multipart("/api/tilesets")
                .file(tileset)
                .file(tile)
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isCreated());

    then(service).should().store(java.util.List.of(tileset, tile));
  }

  @Test
  void should_translate_validation_failure_into_422() throws Exception {
    MockMultipartFile tileset =
        new MockMultipartFile("files", "tileset.json", "application/json", "{}".getBytes());

    willThrow(new ObjectBusinessValidationException("tiles.upload.missingTileset", Map.of()))
        .given(service)
        .store(java.util.List.of(tileset));

    mockMvc
        .perform(
            multipart("/api/tilesets")
                .file(tileset)
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_refuse_a_second_upload_with_409() throws Exception {
    willThrow(new TilesetUploadAlreadyRunningException()).given(service).store(anyList());

    mockMvc
        .perform(
            multipart("/api/tilesets")
                .file(new MockMultipartFile("files", "tileset.json", null, "{}".getBytes()))
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.messageKey").value("tiles.upload.alreadyRunning"));
  }

  @Test
  void should_return_the_current_id_without_caching_it() throws Exception {
    willReturn(42).given(service).getCurrentId();

    mockMvc
        .perform(read("/api/tilesets/current"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(42))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
  }

  @ParameterizedTest
  @CsvSource({"tileset.json, application/json", "tile_3.glb, model/gltf-binary"})
  void should_serve_a_file_that_browsers_may_keep(String fileName, String contentType)
      throws Exception {
    byte[] bytes = "content".getBytes(StandardCharsets.UTF_8);
    willReturn(new InputStreamWithByteSize(new ByteArrayInputStream(bytes), bytes.length))
        .given(service)
        .getFile(42, fileName);

    // the generated client accepts only JSON, whatever the file
    mockMvc
        .perform(read("/api/tilesets/42/" + fileName).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(content().contentType(contentType))
        .andExpect(content().bytes(bytes))
        .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, bytes.length))
        .andExpect(
            header().string(HttpHeaders.CACHE_CONTROL, "max-age=31536000, private, immutable"));
  }

  @Test
  void should_return_404_for_a_missing_file() throws Exception {
    willThrow(new ObjectNotFoundException(TilesetStorage.class))
        .given(service)
        .getFile(42, "tile_3.glb");

    mockMvc
        .perform(read("/api/tilesets/42/tile_3.glb"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.messageKey").value("object.not-found"))
        .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
  }

  private static MockHttpServletRequestBuilder read(String path) {
    return get(path).with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication()));
  }
}
