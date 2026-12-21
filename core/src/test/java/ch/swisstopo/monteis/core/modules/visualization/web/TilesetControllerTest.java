package ch.swisstopo.monteis.core.modules.visualization.web;

import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.s3.InputStreamWithByteSize;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.visualization.service.TilesetService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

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
            multipart("/api/tiles")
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
            multipart("/api/tiles")
                .file(tileset)
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isUnprocessableContent());
  }

  @Test
  void should_serve_tileset_json() throws Exception {
    String tileset = "{\"root\":{}}";
    byte[] bytes = tileset.getBytes(StandardCharsets.UTF_8);

    willReturn(new InputStreamWithByteSize(new ByteArrayInputStream(bytes), bytes.length))
        .given(service)
        .getTileset();

    // StreamingResponseBody writes asynchronously: wait for it before reading the body
    MvcResult result =
        mockMvc
            .perform(
                get("/api/tiles/tileset.json")
                    .with(csrf())
                    .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
            .andExpect(request().asyncStarted())
            .andReturn();

    mockMvc
        .perform(asyncDispatch(result))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(content().json(tileset));
  }

  @Test
  void should_serve_glb_tile() throws Exception {
    String tileId = "tile-123.glb";
    String payload = "GLB test payload";
    byte[] glbBytes = payload.getBytes(StandardCharsets.UTF_8);

    willReturn(new InputStreamWithByteSize(new ByteArrayInputStream(glbBytes), glbBytes.length))
        .given(service)
        .getTile(tileId);

    mockMvc
        .perform(
            get("/api/tiles/tile-123.glb", tileId)
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_OCTET_STREAM))
        .andExpect(content().bytes(glbBytes));
  }

  @Test
  void should_return_500_on_non_existing_tiliset() throws Exception {
    String tileId = "tile-123";

    willThrow(new IOException("not existing!")).given(service).getTile(tileId);

    mockMvc
        .perform(
            get("/api/tiles/tile-123.glb", tileId)
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().is5xxServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
  }
}
