package ch.swisstopo.monteis.core.infrastructure.error;

import ch.swisstopo.monteis.contracts.fulcrum.BadRequestResponse;
import ch.swisstopo.monteis.core.infrastructure.api.DocumentUploadMapper;
import ch.swisstopo.monteis.core.infrastructure.exception.FieldBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.InvalidPagedRequestException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectBusinessValidationException;
import ch.swisstopo.monteis.core.infrastructure.exception.ObjectNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.exception.TooManyExportRowsException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumAuthenticationException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumDisabledException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSensorNotFoundException;
import ch.swisstopo.monteis.core.infrastructure.fulcrum.FulcrumSyncAlreadyRunningException;
import ch.swisstopo.monteis.core.infrastructure.tileset.TilesetUploadAlreadyRunningException;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.UserDirectoryDeniedException;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.UserDirectoryUnavailableException;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.tomcat.util.http.fileupload.impl.FileSizeLimitExceededException;
import org.apache.tomcat.util.http.fileupload.impl.SizeException;
import org.jooq.exception.DataChangedException;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Global exception handler responsible for translating backend exceptions and
 * validation failures into the API error contract represented by {@link ErrorDto}.
 *
 * <p>This advice acts as the boundary between application/domain errors and the
 * HTTP layer. It converts different validation sources into a consistent error
 * representation:
 *
 * <ul>
 *   <li>{@link ObjectBusinessValidationException} is mapped to a form-level
 *       error because the violation affects the validity of an object as a
 *       whole.</li>
 *   <li>{@link FieldBusinessValidationException} is mapped to a field-level
 *       error because the violation can be associated with a specific input
 *       value.</li>
 *   <li>Jakarta Bean Validation errors are mapped based on whether they are
 *       field or object constraint violations.</li>
 *   <li>{@link ObjectNotFoundException} (missing or hidden by row-level
 *       security) and row-level security write refusals are mapped to global
 *       404 {@code object.not-found} and 403 {@code access.denied} errors.</li>
 *   <li>Unexpected technical failures are mapped to global errors and receive
 *       a correlation identifier for troubleshooting.</li>
 * </ul>
 *
 * <p>The resulting {@link ErrorDto} structure provides a stable contract for
 * clients regardless of whether the error originated from domain validation,
 * request validation, or infrastructure failures.
 */
@RestControllerAdvice
public class GlobalErrorControllerAdvice extends ResponseEntityExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalErrorControllerAdvice.class);

  private static final Set<String> INTERNAL_ANNOTATION_KEYS =
      Set.of("message", "groups", "payload");
  public static final String ERROR_ID = "errorId";

  @ExceptionHandler(ObjectBusinessValidationException.class)
  @ApiResponse(
      responseCode = "422",
      description = "Business validation failure across object fields.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleObjectBusinessValidationException(
      ObjectBusinessValidationException e) {
    ErrorDto payload = ErrorDto.form(e.getMessageKey(), e.getParams());

    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(payload);
  }

  @ExceptionHandler(FieldBusinessValidationException.class)
  @ApiResponse(
      responseCode = "422",
      description = "Business validation failure on object field.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleFieldBusinessValidationException(
      FieldBusinessValidationException e) {
    ErrorDto payload =
        ErrorDto.field(e.getField(), e.getActualValue(), e.getMessageKey(), e.getParams());

    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(payload);
  }

  @ApiResponse(
      responseCode = "400",
      description = "Validation failure on request parameters (e.g. @RequestParam, @PathVariable).",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  @Override
  protected ResponseEntity<@NonNull Object> handleHandlerMethodValidationException(
      HandlerMethodValidationException ex,
      @NonNull HttpHeaders headers,
      @NonNull HttpStatusCode status,
      @NonNull WebRequest request) {

    HttpServletRequest servletRequest = ((ServletWebRequest) request).getRequest();
    RequestErrorContext ctx = getErrorContext(servletRequest);
    String details =
        ex.getParameterValidationResults().stream()
            .map(this::describeParameterValidationResult)
            .collect(Collectors.joining("; "));

    log.warn(
        "Request parameter validation failed at {} {} [ErrorID: {}]: {}",
        ctx.method(),
        ctx.uri(),
        ctx.errorId(),
        details);

    ErrorDto payload = ErrorDto.global(Map.of(ERROR_ID, ctx.errorId()));

    return ResponseEntity.status(status).headers(headers).body(payload);
  }

  private String describeParameterValidationResult(ParameterValidationResult result) {
    String parameterName = result.getMethodParameter().getParameterName();
    String messages =
        result.getResolvableErrors().stream()
            .map(MessageSourceResolvable::getDefaultMessage)
            .collect(Collectors.joining(", "));

    return "%s=%s (%s)".formatted(parameterName, result.getArgument(), messages);
  }

  @ApiResponse(
      responseCode = "422",
      description = "Business validation failure on User Input",
      content = @Content(array = @ArraySchema(schema = @Schema(implementation = ErrorDto.class))))
  @Override
  protected ResponseEntity<@NonNull Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex,
      @NonNull HttpHeaders headers,
      @NonNull HttpStatusCode status,
      @NonNull WebRequest request) {

    List<ErrorDto> errors =
        ex.getBindingResult().getAllErrors().stream().map(this::mapToErrorDto).toList();

    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(errors);
  }

  @ExceptionHandler(DataChangedException.class)
  @ApiResponse(
      responseCode = "409",
      description = "Concurrent update of Entity happened",
      content = @Content(array = @ArraySchema(schema = @Schema(implementation = ErrorDto.class))))
  protected ResponseEntity<ErrorDto> handleOptimisticLocking(DataChangedException ex) {
    ErrorDto payload = ErrorDto.form("optimistic.locking", Map.of());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(payload);
  }

  @ExceptionHandler(FulcrumDisabledException.class)
  @ApiResponse(
      responseCode = "503",
      description = "Fulcrum is switched off in this environment (monteis.fulcrum.enabled=false).",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleFulcrumDisabled(FulcrumDisabledException e) {
    ErrorDto payload = ErrorDto.global(FulcrumDisabledException.MESSAGE_KEY, Map.of());
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(payload);
  }

  @ExceptionHandler(FulcrumSensorNotFoundException.class)
  @ApiResponse(
      responseCode = "404",
      description = "Fulcrum holds no sensor record with this Fulcrum ID.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleFulcrumSensorNotFound(FulcrumSensorNotFoundException e) {
    ErrorDto payload = ErrorDto.global(FulcrumSensorNotFoundException.MESSAGE_KEY, Map.of());
    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(payload);
  }

  @ExceptionHandler(FulcrumSyncAlreadyRunningException.class)
  @ApiResponse(
      responseCode = "409",
      description = "A Fulcrum Document sync is already running, on this or another pod.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleFulcrumSyncAlreadyRunning(
      FulcrumSyncAlreadyRunningException e) {
    ErrorDto payload = ErrorDto.global(FulcrumSyncAlreadyRunningException.MESSAGE_KEY, Map.of());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(payload);
  }

  @ExceptionHandler(TilesetUploadAlreadyRunningException.class)
  @ApiResponse(
      responseCode = "409",
      description = "A tileset upload is already running, on this or another pod.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleTilesetUploadAlreadyRunning(
      TilesetUploadAlreadyRunningException e) {
    ErrorDto payload = ErrorDto.global(TilesetUploadAlreadyRunningException.MESSAGE_KEY, Map.of());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(payload);
  }

  /**
   * Same body as a filter-chain denial ({@code MonteisAccessDeniedHandler}), so clients have one
   * message path for 403 (contract C5).
   */
  @ExceptionHandler({PermissionDeniedDataAccessException.class, AccessDeniedException.class})
  @ApiResponse(
      responseCode = "403",
      description =
          "Write rejected by row-level security (e.g. experiment not writable) or by a check in"
              + " the controller (e.g. owners changed by a non-admin).",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  protected ResponseEntity<ErrorDto> handlePermissionDenied(RuntimeException ex) {
    return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ErrorDto.accessDenied());
  }

  /**
   * A missing object and one hidden by row-level security get the identical response, so
   * existence never leaks (BR4.11, NFR1.4). Nothing about the requested id is echoed.
   */
  @ExceptionHandler(ObjectNotFoundException.class)
  @ApiResponse(
      responseCode = "404",
      description = "Object does not exist or is not visible to the caller.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleObjectNotFound(ObjectNotFoundException e) {
    ErrorDto payload = ErrorDto.global(ObjectNotFoundException.MESSAGE_KEY, Map.of());
    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(payload);
  }

  @ExceptionHandler(UserDirectoryUnavailableException.class)
  @ApiResponse(
      responseCode = "503",
      description = "Keycloak could not be asked for users.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleUserDirectoryUnavailable(
      UserDirectoryUnavailableException e) {
    log.warn("User directory unavailable: {}", e.getMessage());
    ErrorDto payload = ErrorDto.global(UserDirectoryUnavailableException.MESSAGE_KEY, Map.of());
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(payload);
  }

  @ExceptionHandler(UserDirectoryDeniedException.class)
  @ApiResponse(
      responseCode = "502",
      description =
          "Keycloak refused to show users, its permissions for MONTEIS are misconfigured.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleUserDirectoryDenied(UserDirectoryDeniedException e) {
    log.error("User directory denied access: {}", e.getMessage());
    ErrorDto payload = ErrorDto.global(UserDirectoryDeniedException.MESSAGE_KEY, Map.of());
    return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(payload);
  }

  @ExceptionHandler(InvalidPagedRequestException.class)
  @ApiResponse(
      responseCode = "400",
      description = "Malformed paging request (unparseable sort/filter model, or unknown column).",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleInvalidPagedRequest(
      InvalidPagedRequestException e, HttpServletRequest request) {
    RequestErrorContext ctx = getErrorContext(request);
    log.warn(
        "Invalid paged request at {} {} [ErrorID: {}]: {}",
        ctx.method(),
        ctx.uri(),
        ctx.errorId(),
        e.getMessage());
    ErrorDto payload = ErrorDto.global("error.paging.invalid", Map.of(ERROR_ID, ctx.errorId()));
    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(payload);
  }

  @ExceptionHandler(TooManyExportRowsException.class)
  @ApiResponse(
      responseCode = "400",
      description = "CSV export matches more rows than the configured maximum.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleTooManyExportRows(TooManyExportRowsException e) {
    ErrorDto payload =
        ErrorDto.global(TooManyExportRowsException.MESSAGE_KEY, Map.of("max", e.getMaxRows()));
    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(payload);
  }

  @ApiResponse(
      responseCode = "413",
      description = "Upload exceeds a limit, named in the parameter max if it is known.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  @Override
  protected ResponseEntity<@NonNull Object> handleMaxUploadSizeExceededException(
      MaxUploadSizeExceededException ex,
      @NonNull HttpHeaders headers,
      @NonNull HttpStatusCode status,
      @NonNull WebRequest request) {
    String path = ((ServletWebRequest) request).getRequest().getRequestURI();
    return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(uploadTooLarge(ex, path));
  }

  // spring's exception carries no limit, only its root cause from tomcat does
  private static ErrorDto uploadTooLarge(MaxUploadSizeExceededException ex, String path) {
    if (!(NestedExceptionUtils.getRootCause(ex) instanceof SizeException cause)) {
      // e.g. too many files
      return ErrorDto.form("upload.tooLarge", Map.of());
    }
    // documents have a lower limit of their own, tomcat's would promise too much
    if (path.endsWith("/documents")) {
      return ErrorDto.form(
          "document.validation.tooLarge", maxParam(DocumentUploadMapper.MAX_FILE_SIZE));
    }
    return ErrorDto.form(
        cause instanceof FileSizeLimitExceededException
            ? "document.validation.tooLarge"
            : "upload.totalTooLarge",
        maxParam(DataSize.ofBytes(cause.getPermittedSize())));
  }

  private static Map<String, Object> maxParam(DataSize max) {
    return Map.of("max", max.toMegabytes() + " MB");
  }

  @Override
  protected ResponseEntity<@NonNull Object> handleExceptionInternal(
      Exception ex,
      Object body,
      @NonNull HttpHeaders headers,
      @NonNull HttpStatusCode statusCode,
      @NonNull WebRequest request) {

    String errorId = UUID.randomUUID().toString();
    log.warn("Spring MVC Framework Error [ErrorID: {}]: {}", errorId, ex.getMessage());
    ErrorDto payload = ErrorDto.global(Map.of(ERROR_ID, errorId));

    return ResponseEntity.status(statusCode).headers(headers).body(payload);
  }

  /**
   * A misconfigured or rejected Fulcrum token is a deployment problem, not something the user can
   * act on, and naming the upstream would tell them which third party Monteis talks to and that its
   * credentials are broken. The response is therefore the generic system error, carrying only the
   * error id; the cause is written to the log under that same id, so support can correlate the two
   * and see that it is Fulcrum's authentication that failed.
   */
  @ExceptionHandler(FulcrumAuthenticationException.class)
  @ApiResponse(
      responseCode = "502",
      description = "An upstream API Monteis depends on refused the request.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleFulcrumAuthenticationFailure(
      FulcrumAuthenticationException e, HttpServletRequest request) {
    RequestErrorContext ctx = getErrorContext(request);

    log.error(
        "Fulcrum authentication failed during {} {} [ErrorID: {}]: {}",
        ctx.method(),
        ctx.uri(),
        ctx.errorId(),
        e.getMessage(),
        e);

    ErrorDto payload = ErrorDto.global(Map.of(ERROR_ID, ctx.errorId()));

    return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(payload);
  }

  @ExceptionHandler(RestClientResponseException.class)
  @ApiResponse(
      responseCode = "502",
      description = "An upstream API Monteis depends on refused or failed the request.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleUpstreamApiFailure(
      RestClientResponseException e, HttpServletRequest request) {
    RequestErrorContext ctx = getErrorContext(request);

    if (log.isErrorEnabled()) {
      log.atError()
          .setMessage("Upstream API failed with {} during {} {} [ErrorID: {}]: {}")
          .addArgument(e.getStatusCode())
          .addArgument(ctx.method())
          .addArgument(ctx.uri())
          .addArgument(ctx.errorId())
          .addArgument(() -> upstreamDetail(e))
          .log();
    }

    ErrorDto payload = ErrorDto.global(Map.of(ERROR_ID, ctx.errorId()));

    return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(payload);
  }

  @ExceptionHandler(ResourceAccessException.class)
  @ApiResponse(
      responseCode = "502",
      description = "An upstream API Monteis depends on could not be reached.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleUnreachableUpstreamApi(
      ResourceAccessException e, HttpServletRequest request) {
    RequestErrorContext ctx = getErrorContext(request);
    log.error(
        "Upstream API unreachable during {} {} [ErrorID: {}]: {}",
        ctx.method(),
        ctx.uri(),
        ctx.errorId(),
        e.getMessage());

    ErrorDto payload = ErrorDto.global(Map.of(ERROR_ID, ctx.errorId()));

    return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(payload);
  }

  private static String upstreamDetail(RestClientResponseException e) {
    try {
      BadRequestResponse parsed = e.getResponseBodyAs(BadRequestResponse.class);
      if (parsed != null && parsed.getError() != null) {
        return parsed.getError();
      }
    } catch (RuntimeException conversionFailure) {
      log.debug("Upstream error body is not the documented envelope", conversionFailure);
    }

    return e.getResponseBodyAsString();
  }

  @ExceptionHandler(Exception.class)
  @ApiResponse(
      responseCode = "500",
      description = "Unexpected Failure on Backend.",
      content = @Content(schema = @Schema(implementation = ErrorDto.class)))
  public ResponseEntity<ErrorDto> handleAllOtherExceptions(
      Exception e, HttpServletRequest request) {
    RequestErrorContext ctx = getErrorContext(request);
    log.error(
        "Unexpected system error at {} {} [ErrorID: {}]",
        ctx.method(),
        ctx.uri(),
        ctx.errorId(),
        e);

    ErrorDto payload = ErrorDto.global(Map.of(ERROR_ID, ctx.errorId()));

    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(payload);
  }

  private ErrorDto mapToErrorDto(ObjectError error) {
    String messageKey = error.getDefaultMessage();

    Map<String, Object> params = extractConstraintParams(error);

    if (error instanceof FieldError fieldError) {
      String field = fieldError.getField();
      Object actualValue = fieldError.getRejectedValue();
      return ErrorDto.field(field, actualValue, messageKey, params);
    }

    return ErrorDto.form(messageKey, params);
  }

  /**
   * Extracts annotation attributes from Bean Validation constraints so clients can render
   * parameterized messages.
   *
   * <p>For example, {@code @Size(min = 3, max = 20)} becomes: {@code {"min": 3, "max": 20}}.
   * The attributes Bean Validation puts on every constraint ({@code message}, {@code groups},
   * {@code payload}, see {@link #INTERNAL_ANNOTATION_KEYS}) are dropped: they describe the
   * constraint's own wiring, not the rule the user broke.
   *
   * <p>An error that carries no {@link ConstraintViolation} - a programmatically registered
   * {@link ObjectError}, for instance - has no attributes to extract, which is not a failure:
   * the message key alone then has to carry the meaning, and the parameters stay empty.
   *
   * @param error validation error containing the constraint metadata
   * @return constraint parameters or an empty map if metadata cannot be extracted
   */
  private Map<String, Object> extractConstraintParams(ObjectError error) {

    try {
      ConstraintViolation<?> violation = error.unwrap(ConstraintViolation.class);
      return violation.getConstraintDescriptor().getAttributes().entrySet().stream()
          .filter(e -> !INTERNAL_ANNOTATION_KEYS.contains(e.getKey()))
          .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    } catch (RuntimeException _) {
      return Map.of();
    }
  }

  private record RequestErrorContext(String errorId, String method, String uri) {}

  private RequestErrorContext getErrorContext(HttpServletRequest request) {
    return new RequestErrorContext(
        UUID.randomUUID().toString(), request.getMethod(), request.getRequestURI());
  }
}
