package ch.swisstopo.monteis.core.infrastructure.error;

import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.contracts.fulcrum.BadRequestResponse;
import ch.swisstopo.monteis.core.infrastructure.exception.FieldBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.InvalidPagedRequestException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumAuthenticationException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSensorNotFoundException;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import jakarta.validation.Constraint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.jooq.exception.DataChangedException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@ControllerTest
@ContextConfiguration(
    classes = {
      GlobalErrorControllerAdviceTest.DummyController.class,
      GlobalErrorControllerAdvice.class
    })
@Import(GlobalErrorControllerAdvice.class)
class GlobalErrorControllerAdviceTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void should_translate_max_upload_size_exceeded_exception_return_413() throws Exception {
    // given a request to an endpoint that throws a MaxUploadSizeExceededException without the
    // limit, as the servlet container does

    // when
    var response = mockMvc.perform(get("/dummy/upload-too-large-error").with(jwt()));

    // then
    response
        .andExpect(status().isContentTooLarge())
        .andExpect(jsonPath("$.target").value("FORM"))
        .andExpect(jsonPath("$.messageKey").value("document.validation.tooLarge"))
        .andExpect(jsonPath("$.params.max").value("500 MB"));
  }

  @Test
  void should_translate_object_business_validation_exception_return_422() throws Exception {
    // given a request to an endpoint that throws an ObjectBusinessValidationException

    // when
    var response = mockMvc.perform(get("/dummy/object-error").with(jwt()));

    // then
    response
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.messageKey").value("object.invalid"))
        .andExpect(
            jsonPath("$.field")
                .doesNotExist()) // Proves it is mapped as a form-level error, not a field error
        .andExpect(jsonPath("$.actualValue").doesNotExist());
  }

  @Test
  void should_translate_field_business_validation_exception_return_422() throws Exception {
    // given a request to an endpoint that throws a FieldBusinessValidationException

    // when
    var response = mockMvc.perform(get("/dummy/field-error").with(jwt()));

    // then
    response
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.field").value("code"))
        .andExpect(jsonPath("$.actualValue").value("DUP-01"))
        .andExpect(jsonPath("$.messageKey").value("validation.unique"));
  }

  @Test
  void should_translate_data_changed_exception_return_409() throws Exception {
    // given a request to an endpoint that throws a jOOQ DataChangedException (Optimistic Locking)

    // when
    var response = mockMvc.perform(get("/dummy/optimistic-lock-error").with(jwt()));

    // then
    response
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.messageKey").value("optimistic.locking"));
  }

  @Test
  void should_translate_unexpected_exception_return_500() throws Exception {
    // given a request to an endpoint that throws an unhandled RuntimeException

    // when
    var response = mockMvc.perform(get("/dummy/unexpected-error").with(jwt()));

    // then
    response
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.field").doesNotExist())
        .andExpect(
            jsonPath("$.params.errorId").exists()) // Ensures the UUID is generated for tracing
        .andExpect(jsonPath("$.params.errorId").isString());
  }

  @Test
  void should_translate_upstream_api_failure_return_502() throws Exception {
    var response = mockMvc.perform(get("/dummy/upstream-error").with(jwt()));

    response
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.target").value("GLOBAL"))
        .andExpect(jsonPath("$.messageKey").value("error.system.internal"))
        .andExpect(jsonPath("$.params.length()").value(1))
        .andExpect(jsonPath("$.params.errorId").isString())
        .andExpect(content().string(not(containsStringIgnoringCase("relation does not exist"))));
  }

  @Test
  void should_translate_upstream_api_failure_whose_body_cannot_be_converted_return_502()
      throws Exception {
    var response = mockMvc.perform(get("/dummy/upstream-error-unconvertible").with(jwt()));

    response
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.messageKey").value("error.system.internal"))
        .andExpect(jsonPath("$.params.errorId").isString())
        .andExpect(content().string(not(containsStringIgnoringCase("gateway exploded"))));
  }

  @Test
  void should_translate_unreachable_upstream_api_return_502() throws Exception {
    var response = mockMvc.perform(get("/dummy/upstream-unreachable").with(jwt()));

    response
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.target").value("GLOBAL"))
        .andExpect(jsonPath("$.messageKey").value("error.system.internal"))
        .andExpect(jsonPath("$.params.errorId").isString())
        .andExpect(content().string(not(containsStringIgnoringCase("connection refused"))));
  }

  @Test
  void should_translate_fulcrum_sensor_not_found_return_404() throws Exception {
    var response = mockMvc.perform(get("/dummy/fulcrum-sensor-not-found").with(jwt()));

    response
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.target").value("GLOBAL"))
        .andExpect(jsonPath("$.messageKey").value("fulcrum.sensor.not-found"));
  }

  @Test
  void should_translate_fulcrum_authentication_failure_return_502() throws Exception {

    var response = mockMvc.perform(get("/dummy/fulcrum-auth-error").with(jwt()));

    response
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.target").value("GLOBAL"))
        .andExpect(jsonPath("$.messageKey").value("error.system.internal"))
        .andExpect(jsonPath("$.params.errorId").isString())
        .andExpect(jsonPath("$.params.length()").value(1))
        .andExpect(content().string(not(containsStringIgnoringCase("fulcrum"))))
        .andExpect(content().string(not(containsStringIgnoringCase("token"))));
  }

  @Test
  void should_translate_invalid_paged_request_exception_return_400() throws Exception {
    // given a request to an endpoint that throws an InvalidPagedRequestException

    // when
    var response = mockMvc.perform(get("/dummy/invalid-paged-request-error").with(jwt()));

    // then
    response
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.messageKey").value("error.paging.invalid"));
  }

  @Test
  void should_reject_negative_start_row_with_400() throws Exception {
    // when / then: Spring MVC intercepts invalid pagination parameter constraints before handler
    // execution
    mockMvc
        .perform(
            get("/dummy/paging")
                .queryParam("startRow", "-1")
                .queryParam("endRow", "20")
                .with(jwt()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void should_handle_404_no_resource_found() throws Exception {
    // when: We request an endpoint that does not exist at all
    mockMvc
        .perform(get("/dummy/this-does-not-exist").with(jwt()))
        // then: Spring resolves it to 404 Not Found, and our advice intercepts it
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.params.errorId").exists());
  }

  @Test
  void should_translate_jakarta_validation_and_extract_params_return_422() throws Exception {
    // given: A payload that violates the @Size(min=2) constraint on our DummyDto
    String invalidJson =
        """
        { "name": "A" }
        """;

    // when / then: Spring catches the violation, the advice extracts min/max into the params map
    mockMvc
        .perform(
            post("/dummy/validate")
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidJson))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$").isArray())
        .andExpect(jsonPath("$[?(@.field == 'name')].field").value("name"))
        .andExpect(jsonPath("$[?(@.field == 'name')].actualValue").value("A"))
        .andExpect(jsonPath("$[?(@.field == 'name')].messageKey").value("size.invalid"))
        .andExpect(jsonPath("$[?(@.field == 'name')].params.min").value(2))
        .andExpect(jsonPath("$[?(@.field == 'name')].params.max").value(5))
        .andExpect(jsonPath("$[?(@.field == 'id')].field").value("id"))
        .andExpect(jsonPath("$[?(@.field == 'id')].actualValue").value((Object) null))
        .andExpect(jsonPath("$[?(@.field == 'id')].messageKey").value("required"))
        .andExpect(jsonPath("$[?(@.field == 'id')].params").value((Object) Map.of()));
  }

  @Test
  void should_translate_handler_method_validation_exception_return_400() throws Exception {
    // given: a request whose @RequestParam violates @Positive (method-level validation,
    // as opposed to @Valid @RequestBody which raises MethodArgumentNotValidException instead)

    // when
    var response =
        mockMvc.perform(get("/dummy/method-validation-error").param("id", "-1").with(jwt()));

    // then: mapped to a global error rather than exposing the parameter/value/message
    // details to the client; those are logged instead (see GlobalErrorControllerAdvice)
    response
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.messageKey").value("error.system.internal"))
        .andExpect(jsonPath("$.field").doesNotExist())
        .andExpect(jsonPath("$.actualValue").doesNotExist())
        .andExpect(jsonPath("$.params.errorId").exists())
        .andExpect(jsonPath("$.params.errorId").isString());
  }

  @Test
  void should_translate_jakarta_global_validation_error_return_422() throws Exception {
    // given: A payload that passes field validation but fails class-level validation
    String validJson =
        """
        { "data": "Something" }
        """;

    // when / then: Spring registers an ObjectError, and the advice drops the 'field' attribute
    mockMvc
        .perform(
            post("/dummy/validate-global")
                .with(csrf())
                .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(validJson))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$").isArray())
        .andExpect(jsonPath("$[0].field").doesNotExist()) // Proves it is a global/form-level error
        .andExpect(jsonPath("$[0].actualValue").doesNotExist())
        .andExpect(jsonPath("$[0].messageKey").value("form.invalid"));
  }

  @Test
  void should_translate_object_not_found_exception_return_404_global() throws Exception {
    mockMvc
        .perform(get("/dummy/not-found-error").with(jwt()))
        .andExpect(status().isNotFound())
        .andExpect(
            content()
                .json(
                    "{\"target\":\"GLOBAL\",\"field\":null,\"actualValue\":null,"
                        + "\"messageKey\":\"object.not-found\",\"params\":{}}",
                    JsonCompareMode.STRICT));
  }

  @Test
  void should_render_every_not_found_with_a_byte_identical_body() throws Exception {
    // no error id, no echoed id: two lookups cannot be told apart (NFR1.4)
    String first =
        mockMvc
            .perform(get("/dummy/not-found-error").with(jwt()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String second =
        mockMvc
            .perform(get("/dummy/not-found-error").with(jwt()))
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertEquals(first, second);
    assertFalse(first.contains("Experiment"), first);
  }

  @Test
  void should_translate_row_level_security_refusal_return_403_global_access_denied()
      throws Exception {
    mockMvc
        .perform(get("/dummy/rls-denied-error").with(jwt()))
        .andExpect(status().isForbidden())
        .andExpect(
            content()
                .json(
                    "{\"target\":\"GLOBAL\",\"field\":null,\"actualValue\":null,"
                        + "\"messageKey\":\"access.denied\",\"params\":{}}",
                    JsonCompareMode.STRICT))
        .andExpect(content().string(not(containsStringIgnoringCase("row-level security"))));
  }

  // --- Fakes to test the Advice ---
  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @Constraint(validatedBy = FakeGlobalValidator.class)
  public @interface ValidDummyForm {
    String message() default "form.invalid";

    Class<?>[] groups() default {};

    Class<? extends jakarta.validation.Payload>[] payload() default {};
  }

  // --- Fake Validator (Always fails) ---
  public static class FakeGlobalValidator
      implements jakarta.validation.ConstraintValidator<ValidDummyForm, GlobalDummyDto> {
    @Override
    public boolean isValid(
        GlobalDummyDto dto, jakarta.validation.ConstraintValidatorContext context) {
      return false; // Force a class-level ObjectError
    }
  }

  // --- The DTO with class-level constraint ---
  @ValidDummyForm
  public record GlobalDummyDto(String data) {}

  // --- The DTO with field-level constraints ---
  public record DummyDto(
      @NotNull(message = "required") Long id,
      @Size(min = 2, max = 5, message = "size.invalid") String name) {}

  /**
   * A fake controller used exclusively by this test class to trigger our exception handlers.
   * This keeps our error contract tests decoupled from real business controllers.
   */
  @RestController
  static class DummyController {

    @GetMapping("/dummy/upload-too-large-error")
    public void throwUploadTooLargeError() {
      throw new MaxUploadSizeExceededException(-1);
    }

    @GetMapping("/dummy/object-error")
    public void throwObjectError() {
      throw new ObjectBusinessValidationException("object.invalid", Map.of());
    }

    @GetMapping("/dummy/not-found-error")
    public void throwNotFoundError() {
      throw new ObjectNotFoundException(Object.class);
    }

    @GetMapping("/dummy/rls-denied-error")
    public void throwRlsDeniedError() {
      throw new PermissionDeniedDataAccessException(
          "new row violates row-level security policy for table experiments", null);
    }

    @GetMapping("/dummy/field-error")
    public void throwFieldError() {
      throw new FieldBusinessValidationException("code", "DUP-01", "validation.unique", Map.of());
    }

    @GetMapping("/dummy/optimistic-lock-error")
    public void throwOptimisticLockError() {
      throw new DataChangedException("Concurrent update simulated");
    }

    @GetMapping("/dummy/unexpected-error")
    public void throwUnexpectedError() {
      throw new RuntimeException("Simulated catastrophic failure, like a DB timeout");
    }

    @GetMapping("/dummy/upstream-error")
    public void throwUpstreamError() {
      throw upstreamFailure(
          "{\"error\":\"relation does not exist\",\"status\":400}",
          new BadRequestResponse().error("relation does not exist").status(400));
    }

    @GetMapping("/dummy/upstream-error-unconvertible")
    public void throwUnconvertibleUpstreamError() {
      throw upstreamFailure("<html>gateway exploded</html>", null);
    }

    private static RestClientResponseException upstreamFailure(
        String body, BadRequestResponse converted) {
      RestClientResponseException e =
          HttpClientErrorException.create(
              HttpStatus.BAD_REQUEST,
              "Bad Request",
              HttpHeaders.EMPTY,
              body.getBytes(StandardCharsets.UTF_8),
              StandardCharsets.UTF_8);
      if (converted != null) {
        e.setBodyConvertFunction(type -> converted);
      }
      return e;
    }

    @GetMapping("/dummy/upstream-unreachable")
    public void throwUpstreamUnreachable() {
      throw new ResourceAccessException("I/O error: Connection refused");
    }

    @GetMapping("/dummy/fulcrum-sensor-not-found")
    public void throwFulcrumSensorNotFound() {
      throw new FulcrumSensorNotFoundException(UUID.randomUUID());
    }

    @GetMapping("/dummy/fulcrum-auth-error")
    public void throwFulcrumAuthError() {
      throw new FulcrumAuthenticationException(
          "Fulcrum rejected the configured API token with 401");
    }

    @GetMapping("/dummy/method-validation-error")
    public void throwMethodValidationError(@RequestParam @Positive Long id) {
      // Do nothing, Spring's method validation intercepts this before the body executes
    }

    @GetMapping("/dummy/invalid-paged-request-error")
    public void throwInvalidPagedRequestError() {
      throw new InvalidPagedRequestException("Unsupported text filter type: bogus");
    }

    @GetMapping("/dummy/paging")
    public void getPaged(
        @RequestParam(defaultValue = "0") @Min(0) int startRow,
        @RequestParam(defaultValue = "50") @Min(1) int endRow) {
      // Do nothing, Spring validates the @Min constraints
    }

    @PostMapping("/dummy/validate")
    public void validateInput(@Valid @RequestBody DummyDto dto) {
      // Do nothing, Spring's validation intercepts this before the body executes
    }

    @PostMapping("/dummy/validate-global")
    public void validateGlobalInput(@Valid @RequestBody GlobalDummyDto dto) {
      // Do nothing, Spring's validation intercepts this and throws the ObjectError
    }
  }
}
