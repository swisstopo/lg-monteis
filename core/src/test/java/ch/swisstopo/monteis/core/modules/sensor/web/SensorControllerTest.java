package ch.swisstopo.monteis.core.modules.sensor.web;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.contracts.Das;
import ch.swisstopo.monteis.core.infrastructure.exception.InvalidPagedRequestException;
import ch.swisstopo.monteis.core.infrastructure.query.PagedRequest;
import ch.swisstopo.monteis.core.infrastructure.query.PagedRequestParser;
import ch.swisstopo.monteis.core.infrastructure.query.PagedResult;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.sensor.domain.Formula;
import ch.swisstopo.monteis.core.modules.sensor.domain.Sensor;
import ch.swisstopo.monteis.core.modules.sensor.domain.SensorType;
import ch.swisstopo.monteis.core.modules.sensor.domain.Unit;
import ch.swisstopo.monteis.core.modules.sensor.query.SensorCsvExportQueryRepository;
import ch.swisstopo.monteis.core.modules.sensor.query.SensorParameterRowQueryRepository;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorFulcrumRefreshService;
import ch.swisstopo.monteis.core.modules.sensor.service.SensorService;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.inbound.FulcrumRefreshRequestDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.inbound.WriteFormulaDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.inbound.WriteSensorDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.inbound.WriteSensorParameterDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.inbound.WriteSensorTypeDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.AlarmLimitsDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.CoordinatesDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.nested.RangeLimitsDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.FormulaResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.SensorParameterResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.SensorParameterRowResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.SensorResponseDto;
import ch.swisstopo.monteis.core.modules.sensor.web.dto.outbound.SensorTypeResponseDto;
import java.io.Writer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

@ControllerTest(SensorController.class)
class SensorControllerTest {

  private static final UUID SENSOR_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
  private static final UUID OTHER_SENSOR_ID =
      UUID.fromString("20000000-0000-0000-0000-000000000002");
  private static final UUID PARAMETER_ID = UUID.fromString("20000000-0000-0000-0000-000000000301");
  private static final UUID TYPE_ID = UUID.fromString("20000000-0000-0000-0000-000000000101");
  private static final UUID OTHER_TYPE_ID = UUID.fromString("20000000-0000-0000-0000-000000000102");
  private static final UUID FORMULA_ID = UUID.fromString("20000000-0000-0000-0000-000000000201");
  private static final UUID OTHER_FORMULA_ID =
      UUID.fromString("20000000-0000-0000-0000-000000000202");

  private static final String ACCESS_DENIED_BODY =
      "{\"target\":\"GLOBAL\",\"field\":null,\"actualValue\":null,"
          + "\"messageKey\":\"access.denied\",\"params\":{}}";

  @Autowired private MockMvc mockMvc;

  private final ObjectMapper objectMapper = new ObjectMapper();

  @MockitoBean private SensorService service;
  @MockitoBean private SensorFulcrumRefreshService fulcrumRefreshService;

  @MockitoBean private SensorWebMapper mapper;
  @MockitoBean private PagedRequestParser pagedRequestParser;
  @MockitoBean private Clock clock;
  @MockitoBean private SensorCsvExportQueryRepository csvExportQueryRepository;
  @MockitoBean private SensorParameterRowQueryRepository parameterRowQueryRepository;

  @BeforeEach
  void setUpClock() {
    // Set up LocalDate.now(clock) to be the exact date
    Clock fixedClock = Clock.fixed(Instant.parse("2024-01-01T12:00:00Z"), ZoneId.of("UTC"));

    given(clock.instant()).willReturn(fixedClock.instant());
    given(clock.getZone()).willReturn(fixedClock.getZone());
  }

  @Test
  void should_route_get_sensor_and_verify_output() throws Exception {
    // given
    SensorResponseDto expectedResponseDto = defaultResponseDto(SENSOR_ID, "Test", 1, 1);
    Sensor mockDomain = mock(Sensor.class);

    given(service.getSensor(SENSOR_ID)).willReturn(mockDomain);
    given(service.canWriteAnExperimentOf(SENSOR_ID)).willReturn(true);
    given(mapper.toDto(eq(mockDomain), eq(true), any(LocalDate.class)))
        .willReturn(expectedResponseDto);

    // when / then
    mockMvc
        .perform(
            get("/api/sensors/{id}", SENSOR_ID)
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(expectedResponseDto.id().toString()))
        .andExpect(jsonPath("$.dasSensorAlias").value(expectedResponseDto.dasSensorAlias()))
        .andExpect(jsonPath("$.das").value(expectedResponseDto.das().name()))
        .andExpect(jsonPath("$.name").value(expectedResponseDto.name()))
        .andExpect(
            jsonPath("$.parameters[0].type.name")
                .value(expectedResponseDto.parameters().getFirst().type().name()));

    then(service).should().getSensor(SENSOR_ID);
    then(mapper).should().toDto(eq(mockDomain), eq(true), any(LocalDate.class));
  }

  @Test
  void should_route_get_sensors_and_return_paged_result() throws Exception {
    // given: one row, carrying its parameter nested (the one-per-SensorParameter grain)
    SensorParameterRowResponseDto row =
        new SensorParameterRowResponseDto(
            SENSOR_ID,
            "Test 1",
            "SENS-01",
            Das.SOL_EXPERTS,
            null,
            null,
            null,
            new CoordinatesDto(0.0, 0.0, 0.0),
            true,
            null,
            defaultResponseParameterDto(1));

    given(pagedRequestParser.parse(any())).willReturn(new PagedRequest(0, 20, List.of(), Map.of()));
    given(parameterRowQueryRepository.findPaged(any()))
        .willReturn(new PagedResult<>(List.of(row), 1));

    // when / then
    mockMvc
        .perform(
            get("/api/sensors")
                .queryParam("startRow", "0")
                .queryParam("endRow", "20")
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalCount").value(1))
        .andExpect(jsonPath("$.rows[0].sensorId").value(row.sensorId().toString()))
        .andExpect(jsonPath("$.rows[0].dasSensorAlias").value(row.dasSensorAlias()))
        .andExpect(jsonPath("$.rows[0].parameter.type.name").value(row.parameter().type().name()));

    then(pagedRequestParser).should().parse(any());
    then(parameterRowQueryRepository).should().findPaged(any());
  }

  @Test
  void should_route_get_sensors_csv_and_stream_csv_content() throws Exception {
    // given
    PagedRequest exportRequest = new PagedRequest(0, 50000, List.of(), Map.of());
    given(pagedRequestParser.parseForExport(any())).willReturn(exportRequest);
    willAnswer(
            invocation -> {
              Writer writer = invocation.getArgument(1);
              writer.write("dasSensorAlias,name\r\nSENS-01,Test\r\n");
              return null;
            })
        .given(csvExportQueryRepository)
        .streamCsv(eq(exportRequest), any());

    // when / then
    MvcResult csv =
        mockMvc
            .perform(get("/api/sensors/csv").with(asAdmin()))
            .andExpect(request().asyncStarted())
            .andReturn();

    mockMvc
        .perform(asyncDispatch(csv))
        .andExpect(status().isOk())
        .andExpect(content().contentType("text/csv;charset=UTF-8"))
        .andExpect(header().string("Content-Disposition", "attachment; filename=\"sensors.csv\""))
        .andExpect(content().string("\uFEFFdasSensorAlias,name\r\nSENS-01,Test\r\n"));

    then(pagedRequestParser).should().parseForExport(any());
    then(csvExportQueryRepository).should().streamCsv(eq(exportRequest), any());
  }

  @Test
  void should_return_bad_request_when_csv_export_query_rejects_the_filter() throws Exception {
    // given: the repository throws before writing any bytes (an unknown filter column) - this
    // must still surface as a normal 400 via GlobalErrorControllerAdvice, not a broken/partial
    // 200 response
    PagedRequest exportRequest = new PagedRequest(0, 50000, List.of(), Map.of());
    given(pagedRequestParser.parseForExport(any())).willReturn(exportRequest);
    willThrow(new InvalidPagedRequestException("Unknown sortable/filterable column: bogus"))
        .given(csvExportQueryRepository)
        .streamCsv(eq(exportRequest), any());

    // when / then
    MvcResult csv =
        mockMvc
            .perform(get("/api/sensors/csv").with(asAdmin()))
            .andExpect(request().asyncStarted())
            .andReturn();

    mockMvc
        .perform(asyncDispatch(csv))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.messageKey").value("error.paging.invalid"));
  }

  @Test
  void should_route_create_sensor_and_verify_output() throws Exception {
    // given: Instantiate DTOs for input and expected output
    WriteSensorDto requestDto = defaultWriteDto(null, null, null, null);
    SensorResponseDto expectedResponseDto = defaultResponseDto(SENSOR_ID, "Test", 1, 1);

    // Strictly mock the domain object
    Sensor mockDomain = mock(Sensor.class);

    given(mapper.toDomain(any(WriteSensorDto.class))).willReturn(mockDomain);
    given(service.createSensor(mockDomain)).willReturn(mockDomain);
    given(mapper.toDto(eq(mockDomain), anyBoolean(), any(LocalDate.class)))
        .willReturn(expectedResponseDto);

    // when / then: Perform request and assert the actual JSON fields match our expected output
    // DTO
    mockMvc
        .perform(
            post("/api/sensors")
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestDto)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(expectedResponseDto.id().toString()))
        .andExpect(jsonPath("$.dasSensorAlias").value(expectedResponseDto.dasSensorAlias()))
        .andExpect(jsonPath("$.das").value(expectedResponseDto.das().name()))
        .andExpect(jsonPath("$.name").value(expectedResponseDto.name()))
        .andExpect(
            jsonPath("$.parameters[0].unit")
                .value(expectedResponseDto.parameters().getFirst().unit().name()))
        .andExpect(
            jsonPath("$.parameters[0].type.name")
                .value(expectedResponseDto.parameters().getFirst().type().name()))
        .andExpect(jsonPath("$.coordinates.x").value(expectedResponseDto.coordinates().x()))
        .andExpect(jsonPath("$.coordinates.y").value(expectedResponseDto.coordinates().y()))
        .andExpect(jsonPath("$.coordinates.z").value(expectedResponseDto.coordinates().z()))
        .andExpect(
            jsonPath("$.parameters[0].alarmLimits.lower")
                .value(expectedResponseDto.parameters().getFirst().alarmLimits().lower()))
        .andExpect(
            jsonPath("$.parameters[0].alarmLimits.upper")
                .value(expectedResponseDto.parameters().getFirst().alarmLimits().upper()))
        .andExpect(jsonPath("$.active").value(expectedResponseDto.active()))
        .andExpect(jsonPath("$.version").value(expectedResponseDto.version()));

    // Verify interaction sequence
    then(mapper).should().toDomain(any(WriteSensorDto.class));
    then(service).should().createSensor(mockDomain);
    then(mapper).should().toDto(eq(mockDomain), anyBoolean(), any(LocalDate.class));
  }

  @Test
  void should_route_create_sensor_with_formula_and_verify_output() throws Exception {
    // given: request carries a WriteFormulaDto to exercise the nested formula mapping
    WriteSensorParameterDto parameterDto =
        new WriteSensorParameterDto(
            null,
            "Temperature",
            "TEMP-1",
            Unit.METER,
            new WriteSensorTypeDto("Other"),
            new AlarmLimitsDto(0.0, 100.0),
            new RangeLimitsDto(-1000.0, 1000.0),
            null,
            null,
            null,
            null,
            null,
            true,
            new WriteFormulaDto("x * 2"),
            null);
    WriteSensorDto requestDto =
        new WriteSensorDto(
            null,
            "SENS-02",
            "Formula",
            Das.SOL_EXPERTS,
            null,
            null,
            null,
            new CoordinatesDto(0.0, 0.0, 0.0),
            true,
            null,
            List.of(parameterDto));

    SensorParameterResponseDto expectedParameterDto =
        new SensorParameterResponseDto(
            PARAMETER_ID,
            "Temperature",
            "TEMP-1",
            new SensorTypeResponseDto(TYPE_ID, "Other", 1),
            Unit.METER,
            new FormulaResponseDto(FORMULA_ID, "x * 2", 1),
            new AlarmLimitsDto(0.0, 100.0),
            new RangeLimitsDto(-1000.0, 1000.0),
            null,
            null,
            null,
            null,
            null,
            true,
            null);
    SensorResponseDto expectedResponseDto =
        new SensorResponseDto(
            SENSOR_ID,
            "SENS-02",
            "Formula",
            Das.SOL_EXPERTS,
            null,
            null,
            null,
            new CoordinatesDto(0.0, 0.0, 0.0),
            true,
            null,
            1,
            List.of(expectedParameterDto),
            true);

    Sensor mockDomain = mock(Sensor.class);

    given(mapper.toDomain(any(WriteSensorDto.class))).willReturn(mockDomain);
    given(service.createSensor(mockDomain)).willReturn(mockDomain);
    given(mapper.toDto(eq(mockDomain), anyBoolean(), any(LocalDate.class)))
        .willReturn(expectedResponseDto);

    // when / then
    mockMvc
        .perform(
            post("/api/sensors")
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestDto)))
        .andExpect(status().isCreated())
        .andExpect(
            jsonPath("$.parameters[0].formula.id")
                .value(expectedParameterDto.formula().id().toString()))
        .andExpect(
            jsonPath("$.parameters[0].formula.expression")
                .value(expectedParameterDto.formula().expression()))
        .andExpect(
            jsonPath("$.parameters[0].formula.version")
                .value(expectedParameterDto.formula().version()));

    // Verify interaction sequence
    then(mapper).should().toDomain(any(WriteSensorDto.class));
    then(service).should().createSensor(mockDomain);
    then(mapper).should().toDto(eq(mockDomain), anyBoolean(), any(LocalDate.class));
  }

  @Test
  void should_route_update_sensor_and_verify_output() throws Exception {
    // given
    WriteSensorDto requestDto = defaultWriteDto(SENSOR_ID, 1, PARAMETER_ID, 1);
    SensorResponseDto expectedResponseDto = defaultResponseDto(SENSOR_ID, "Updated", 2, 1);

    Sensor mockDomain = mock(Sensor.class);

    given(mapper.toDomain(any(WriteSensorDto.class))).willReturn(mockDomain);
    given(service.updateSensor(mockDomain)).willReturn(mockDomain);
    given(mapper.toDto(eq(mockDomain), anyBoolean(), any(LocalDate.class)))
        .willReturn(expectedResponseDto);

    // when / then
    mockMvc
        .perform(
            put("/api/sensors/{id}", SENSOR_ID)
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestDto)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(expectedResponseDto.id().toString()))
        .andExpect(jsonPath("$.name").value(expectedResponseDto.name()))
        .andExpect(jsonPath("$.dasSensorAlias").value(expectedResponseDto.dasSensorAlias()))
        .andExpect(
            jsonPath("$.parameters[0].unit")
                .value(expectedResponseDto.parameters().getFirst().unit().name()))
        .andExpect(
            jsonPath("$.parameters[0].type.name")
                .value(expectedResponseDto.parameters().getFirst().type().name()))
        .andExpect(jsonPath("$.coordinates.x").value(expectedResponseDto.coordinates().x()))
        .andExpect(jsonPath("$.coordinates.y").value(expectedResponseDto.coordinates().y()))
        .andExpect(jsonPath("$.coordinates.z").value(expectedResponseDto.coordinates().z()))
        .andExpect(
            jsonPath("$.parameters[0].alarmLimits.lower")
                .value(expectedResponseDto.parameters().getFirst().alarmLimits().lower()))
        .andExpect(
            jsonPath("$.parameters[0].alarmLimits.upper")
                .value(expectedResponseDto.parameters().getFirst().alarmLimits().upper()))
        .andExpect(jsonPath("$.active").value(expectedResponseDto.active()))
        .andExpect(jsonPath("$.version").value(expectedResponseDto.version()));

    // Verify interaction sequence
    then(mapper).should().toDomain(any(WriteSensorDto.class));
    then(service).should().updateSensor(mockDomain);
    then(mapper).should().toDto(eq(mockDomain), anyBoolean(), any(LocalDate.class));
  }

  @Test
  void should_route_update_sensor_with_a_new_parameter_lacking_id_and_version() throws Exception {
    // given: an update mixing an existing parameter (id+version) with a brand new one being
    // added in the same request (no id/version yet, since it doesn't exist until this save)
    WriteSensorDto requestDto =
        new WriteSensorDto(
            SENSOR_ID,
            "Test",
            "SENS-01",
            Das.SOL_EXPERTS,
            null,
            null,
            null,
            new CoordinatesDto(0.0, 0.0, 0.0),
            true,
            1,
            List.of(
                defaultWriteParameterDto(PARAMETER_ID, 1), defaultWriteParameterDto(null, null)));
    SensorResponseDto expectedResponseDto = defaultResponseDto(SENSOR_ID, "Updated", 2, 1);

    Sensor mockDomain = mock(Sensor.class);

    given(mapper.toDomain(any(WriteSensorDto.class))).willReturn(mockDomain);
    given(service.updateSensor(mockDomain)).willReturn(mockDomain);
    given(mapper.toDto(eq(mockDomain), anyBoolean(), any(LocalDate.class)))
        .willReturn(expectedResponseDto);

    // when / then: must pass bean validation (not 422) despite the second parameter's missing
    // id/version
    mockMvc
        .perform(
            put("/api/sensors/{id}", SENSOR_ID)
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestDto)))
        .andExpect(status().isOk());

    then(service).should().updateSensor(mockDomain);
  }

  @Test
  void should_reject_update_when_path_id_does_not_match_body_id() throws Exception {
    // given: path id (SENSOR_ID) and body id (OTHER_SENSOR_ID) disagree
    WriteSensorDto requestDto = defaultWriteDto(OTHER_SENSOR_ID, 1, PARAMETER_ID, 1);

    // when / then
    mockMvc
        .perform(
            put("/api/sensors/{id}", SENSOR_ID)
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestDto)))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.field").doesNotExist())
        .andExpect(jsonPath("$.messageKey").value("id.validation.mismatch"));

    // Verify the mismatch is caught before any domain/service work happens
    then(mapper).shouldHaveNoInteractions();
    then(service).shouldHaveNoInteractions();
  }

  @Test
  void should_route_find_formulas_and_return_json_array() throws Exception {
    // given
    Formula formula1 = Formula.builder().id(FORMULA_ID).expression("x * 2").version(1).build();
    Formula formula2 =
        Formula.builder().id(OTHER_FORMULA_ID).expression("x / 2").version(1).build();
    FormulaResponseDto dto1 = new FormulaResponseDto(FORMULA_ID, "x * 2", 1);
    FormulaResponseDto dto2 = new FormulaResponseDto(OTHER_FORMULA_ID, "x / 2", 1);

    given(service.findAllFormulas()).willReturn(List.of(formula1, formula2));
    given(mapper.toDto(formula1)).willReturn(dto1);
    given(mapper.toDto(formula2)).willReturn(dto2);

    // when / then
    mockMvc
        .perform(
            get("/api/sensors/formulas").with(asAdmin()).contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(dto1.id().toString()))
        .andExpect(jsonPath("$[0].expression").value(dto1.expression()))
        .andExpect(jsonPath("$[1].id").value(dto2.id().toString()))
        .andExpect(jsonPath("$[1].expression").value(dto2.expression()));

    then(service).should().findAllFormulas();
  }

  @Test
  void should_route_find_types_and_return_json_array() throws Exception {
    // given
    SensorType type1 = new SensorType(TYPE_ID, "Other", 1);
    SensorType type2 = new SensorType(OTHER_TYPE_ID, "Temperature", 1);
    SensorTypeResponseDto dto1 = new SensorTypeResponseDto(TYPE_ID, "Other", 1);
    SensorTypeResponseDto dto2 = new SensorTypeResponseDto(OTHER_TYPE_ID, "Temperature", 1);

    given(service.findAllTypes()).willReturn(List.of(type1, type2));
    given(mapper.toDto(type1)).willReturn(dto1);
    given(mapper.toDto(type2)).willReturn(dto2);

    // when / then
    mockMvc
        .perform(get("/api/sensors/types").with(asAdmin()).contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(dto1.id().toString()))
        .andExpect(jsonPath("$[0].name").value(dto1.name()))
        .andExpect(jsonPath("$[1].id").value(dto2.id().toString()))
        .andExpect(jsonPath("$[1].name").value(dto2.name()));

    then(service).should().findAllTypes();
  }

  /**
   * Sensor reads are open to every authenticated caller: row-level security filters the rows by
   * experiment, so the filter chain has nothing to add.
   */
  @ParameterizedTest
  @EnumSource(PrivilegeLevel.class)
  void should_let_every_privilege_level_read_sensors(PrivilegeLevel level) throws Exception {
    List<String> paths =
        List.of(
            "/api/sensors/" + SENSOR_ID,
            "/api/sensors?startRow=0&endRow=20",
            "/api/sensors/csv",
            "/api/sensors/formulas",
            "/api/sensors/types");

    for (String path : paths) {
      int status =
          mockMvc
              .perform(get(path).with(authentication(level.authentication())))
              .andReturn()
              .getResponse()
              .getStatus();
      assertNotEquals(403, status, path + " as " + level);
    }
  }

  /**
   * Sensor writes are admin-only; every other privilege level gets 403 with the access-denied
   * ErrorDto, and no service is reached.
   */
  @ParameterizedTest
  @EnumSource(
      value = PrivilegeLevel.class,
      names = {"BASISROLLE", "EXPERIMENT_USER", "EXPERIMENT_PI", "GLOBAL_EDITOR"})
  void should_forbid_sensor_writes_to_non_admins(PrivilegeLevel level) throws Exception {
    String body = objectMapper.writeValueAsString(defaultWriteDto(SENSOR_ID, 1, PARAMETER_ID, 1));
    List<MockHttpServletRequestBuilder> requests =
        List.of(
            MockMvcRequestBuilders.request(HttpMethod.POST, "/api/sensors")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
            MockMvcRequestBuilders.request(HttpMethod.PUT, "/api/sensors/{id}", SENSOR_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
            MockMvcRequestBuilders.request(HttpMethod.POST, "/api/sensors/republish-config"));

    for (var request : requests) {
      mockMvc
          .perform(request.with(csrf()).with(authentication(level.authentication())))
          .andExpect(status().isForbidden())
          .andExpect(content().json(ACCESS_DENIED_BODY, JsonCompareMode.STRICT));
    }

    then(service).shouldHaveNoInteractions();
  }

  @Test
  void should_let_an_admin_republish_the_sensor_config() throws Exception {
    mockMvc
        .perform(post("/api/sensors/republish-config").with(asAdmin()))
        .andExpect(status().isAccepted());

    then(service).should().republishAllActiveParameterConfigs();
  }

  // denied levels: SecurityConfigAuthorizationTest
  @ParameterizedTest
  @EnumSource(
      value = PrivilegeLevel.class,
      names = {"EXPERIMENT_PI", "GLOBAL_EDITOR", "MONTEIS_ADMIN"})
  void should_let_experiment_writers_refresh_sensors_from_fulcrum(PrivilegeLevel level)
      throws Exception {
    // when / then
    mockMvc
        .perform(
            post("/api/sensors/fulcrum-refresh")
                .with(csrf())
                .with(authentication(level.authentication()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sensorIds\":[\"%s\",\"%s\"]}".formatted(SENSOR_ID, OTHER_SENSOR_ID)))
        .andExpect(status().isNoContent());

    then(fulcrumRefreshService).should().refreshSelected(Set.of(SENSOR_ID, OTHER_SENSOR_ID));
  }

  @Test
  void should_refresh_every_visible_sensor_when_no_sensor_ids_are_given() throws Exception {
    // when / then
    mockMvc
        .perform(
            post("/api/sensors/fulcrum-refresh")
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isNoContent());

    then(fulcrumRefreshService).should().refreshAllVisible();
  }

  @Test
  void should_reject_an_empty_list_of_sensor_ids() throws Exception {
    expectRejectedFulcrumRefresh("{\"sensorIds\":[]}", "validation.size");
  }

  @Test
  void should_reject_more_than_1000_sensor_ids() throws Exception {
    List<UUID> sensorIds =
        Stream.generate(UUID::randomUUID)
            .limit(FulcrumRefreshRequestDto.MAX_SENSOR_IDS + 1L)
            .toList();
    expectRejectedFulcrumRefresh(
        objectMapper.writeValueAsString(Map.of("sensorIds", sensorIds)), "validation.size");
  }

  @Test
  void should_reject_a_null_sensor_id() throws Exception {
    expectRejectedFulcrumRefresh(
        "{\"sensorIds\":[\"%s\",null]}".formatted(SENSOR_ID), "validation.required");
  }

  @Test
  void should_reject_closely_monitored_parameter_without_special_alarm_limits() throws Exception {
    // given
    WriteSensorParameterDto parameterDto =
        new WriteSensorParameterDto(
            null,
            "Temperature",
            "TEMP-1",
            Unit.METER,
            new WriteSensorTypeDto("Other"),
            new AlarmLimitsDto(0.0, 100.0),
            null,
            null,
            null,
            null,
            true,
            null,
            true,
            null,
            null);
    WriteSensorDto requestDto =
        new WriteSensorDto(
            null,
            "Test",
            "SENS-01",
            Das.SOL_EXPERTS,
            null,
            null,
            null,
            new CoordinatesDto(0.0, 0.0, 0.0),
            true,
            null,
            List.of(parameterDto));

    // when / then
    mockMvc
        .perform(
            post("/api/sensors")
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestDto)))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$[0].messageKey").value("sensor.specialAlarmLimits.required"));

    then(service).shouldHaveNoInteractions();
  }

  @Test
  void should_reject_notification_active_parameter_without_alarm_limits() throws Exception {
    // given
    WriteSensorParameterDto parameterDto =
        new WriteSensorParameterDto(
            null,
            "Temperature",
            "TEMP-1",
            Unit.METER,
            new WriteSensorTypeDto("Other"),
            null,
            null,
            true,
            null,
            null,
            null,
            null,
            true,
            null,
            null);
    WriteSensorDto requestDto =
        new WriteSensorDto(
            null,
            "Test",
            "SENS-01",
            Das.SOL_EXPERTS,
            null,
            null,
            null,
            new CoordinatesDto(0.0, 0.0, 0.0),
            true,
            null,
            List.of(parameterDto));

    // when / then
    mockMvc
        .perform(
            post("/api/sensors")
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(requestDto)))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$[0].messageKey").value("sensor.alarmLimits.required"));

    then(service).shouldHaveNoInteractions();
  }

  private void expectRejectedFulcrumRefresh(String body, String messageKey) throws Exception {
    mockMvc
        .perform(
            post("/api/sensors/fulcrum-refresh")
                .with(asAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$[0].messageKey").value(messageKey));

    then(fulcrumRefreshService).shouldHaveNoInteractions();
  }

  private static RequestPostProcessor asAdmin() {
    RequestPostProcessor admin = authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication());
    return request -> admin.postProcessRequest(csrf().postProcessRequest(request));
  }

  private WriteSensorParameterDto defaultWriteParameterDto(UUID id, Integer version) {
    return new WriteSensorParameterDto(
        id,
        "Temperature",
        "TEMP-1",
        Unit.METER,
        new WriteSensorTypeDto("Other"),
        new AlarmLimitsDto(0.0, 100.0),
        new RangeLimitsDto(-1000.0, 1000.0),
        null,
        null,
        null,
        null,
        null,
        true,
        null,
        version);
  }

  private WriteSensorDto defaultWriteDto(
      UUID id, Integer version, UUID paramId, Integer paramVersion) {
    return new WriteSensorDto(
        id,
        "Test",
        "SENS-01",
        Das.SOL_EXPERTS,
        null,
        null,
        null,
        new CoordinatesDto(0.0, 0.0, 0.0),
        true,
        version,
        List.of(defaultWriteParameterDto(paramId, paramVersion)));
  }

  private SensorParameterResponseDto defaultResponseParameterDto(Integer version) {
    return new SensorParameterResponseDto(
        PARAMETER_ID,
        "Temperature",
        "TEMP-1",
        new SensorTypeResponseDto(TYPE_ID, "Other", 1),
        Unit.METER,
        null,
        new AlarmLimitsDto(0.0, 100.0),
        new RangeLimitsDto(-1000.0, 1000.0),
        null,
        null,
        null,
        null,
        null,
        true,
        version);
  }

  private SensorResponseDto defaultResponseDto(
      UUID id, String name, Integer sensorVersion, Integer paramVersion) {
    return new SensorResponseDto(
        id,
        name,
        "SENS-01",
        Das.SOL_EXPERTS,
        null,
        null,
        null,
        new CoordinatesDto(0.0, 0.0, 0.0),
        true,
        null,
        sensorVersion,
        List.of(defaultResponseParameterDto(paramVersion)),
        false);
  }
}
