package ch.swisstopo.monteis.core.modules.sensor.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.sensor.domain.Coordinates;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorFulcrumMetadata;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorFulcrumMetadataService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@ControllerTest(SensorFulcrumMetadataController.class)
@Import(SensorFulcrumMetadataWebMapperImpl.class)
class SensorFulcrumMetadataControllerTest {

  private static final UUID FULCRUM_ID = UUID.fromString("29d8aee7-d9c6-4459-ac9d-bbd6e10f6518");
  private static final String ACCESS_DENIED_BODY =
      "{\"target\":\"GLOBAL\",\"field\":null,\"actualValue\":null,"
          + "\"messageKey\":\"access.denied\",\"params\":{}}";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private SensorFulcrumMetadataService sensorFulcrumMetadataService;

  @Test
  void should_let_an_admin_look_up_the_sensor_fulcrum_metadata() throws Exception {
    // given
    given(sensorFulcrumMetadataService.getMetadataOf(FULCRUM_ID))
        .willReturn(
            new SensorFulcrumMetadata(
                FULCRUM_ID, "BFS-2 Piezometer", new Coordinates(2579321.5, 1247865.25, 512.0)));

    // when / then
    mockMvc
        .perform(
            get("/api/fulcrum/sensors/{fulcrumId}", FULCRUM_ID)
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication())))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {
                      "fulcrumId": "29d8aee7-d9c6-4459-ac9d-bbd6e10f6518",
                      "name": "BFS-2 Piezometer",
                      "coordinates": {"x": 2579321.5, "y": 1247865.25, "z": 512.0}
                    }
                    """,
                    JsonCompareMode.STRICT));
  }

  @ParameterizedTest
  @EnumSource(
      value = PrivilegeLevel.class,
      names = {"BASISROLLE", "EXPERIMENT_USER", "EXPERIMENT_PI"})
  void should_forbid_the_lookup_to_non_admins(PrivilegeLevel level) throws Exception {
    // when / then
    mockMvc
        .perform(
            get("/api/fulcrum/sensors/{fulcrumId}", FULCRUM_ID)
                .with(authentication(level.authentication())))
        .andExpect(status().isForbidden())
        .andExpect(content().json(ACCESS_DENIED_BODY, JsonCompareMode.STRICT));

    then(sensorFulcrumMetadataService).shouldHaveNoInteractions();
  }
}
