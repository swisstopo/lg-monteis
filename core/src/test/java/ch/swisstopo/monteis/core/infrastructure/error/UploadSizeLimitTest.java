package ch.swisstopo.monteis.core.infrastructure.error;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import ch.swisstopo.monteis.core.infrastructure.api.DocumentUploadMapper;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.servlet.autoconfigure.MultipartAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The upload limits from application.properties on a real tomcat. mockMvc has no connection to
 * close, so only here does it show what a client gets back.
 */
@SpringBootTest(
    classes = UploadSizeLimitTest.UploadApp.class,
    webEnvironment = WebEnvironment.RANDOM_PORT)
class UploadSizeLimitTest {

  // the webapp refuses a too large file before uploading it, with this copy of the limit
  private static final Path WEBAPP_LIMIT =
      Path.of("../webapp/src/app/ui/documents/max-document-size.ts");

  @Value("${spring.servlet.multipart.max-file-size}")
  private DataSize maxFileSize;

  @Value("${spring.servlet.multipart.max-request-size}")
  private DataSize maxRequestSize;

  @Value("${server.tomcat.max-part-count}")
  private int maxPartCount;

  @LocalServerPort private int port;
  @TempDir private Path tempDir;

  private final HttpClient client = HttpClient.newHttpClient();

  @Test
  void should_accept_a_tile_of_exactly_the_file_limit() throws Exception {
    // when
    HttpResponse<String> response = upload(ApiPaths.TILESETS, maxFileSize);

    // then
    assertAll(
        () -> assertEquals(200, response.statusCode()),
        () -> assertEquals(maxFileSize.toBytes(), Long.parseLong(response.body())));
  }

  // within the request limit tomcat reads the whole request before refusing the file, so the 413
  // reaches the client
  @Test
  void should_name_the_file_limit_for_a_tile_over_it() throws Exception {
    // when
    HttpResponse<String> response = upload(ApiPaths.TILESETS, plusOneByte(maxFileSize));

    // then
    assertError(response, 413, "document.validation.tooLarge", maxFileSize);
  }

  // the mapper refuses the first one, tomcat the second one
  @ParameterizedTest
  @ValueSource(strings = {ApiPaths.EXPERIMENT_DOCUMENTS, ApiPaths.SENSOR_DOCUMENTS})
  void should_always_name_the_document_limit_for_a_document(String path) throws Exception {
    // when
    HttpResponse<String> overDocumentLimit =
        upload(path, plusOneByte(DocumentUploadMapper.MAX_FILE_SIZE));
    HttpResponse<String> overFileLimit = upload(path, plusOneByte(maxFileSize));

    // then
    String messageKey = "document.validation.tooLarge";
    assertError(overDocumentLimit, 422, messageKey, DocumentUploadMapper.MAX_FILE_SIZE);
    assertError(overFileLimit, 413, messageKey, DocumentUploadMapper.MAX_FILE_SIZE);
  }

  @Test
  void should_name_the_request_limit_for_a_tileset_over_it() throws IOException {
    // when
    String response = announceRequestOverTheLimit(ApiPaths.TILESETS);

    // then
    assertAll(
        () -> assertTrue(response.startsWith("HTTP/1.1 413"), response),
        () -> assertTrue(response.contains("\"upload.totalTooLarge\""), response),
        () -> assertTrue(response.contains(megabytes(maxRequestSize)), response));
  }

  @Test
  void should_name_the_document_limit_for_a_document_over_the_request_limit() throws IOException {
    // when
    String response = announceRequestOverTheLimit(ApiPaths.EXPERIMENT_DOCUMENTS);

    // then
    assertAll(
        () -> assertTrue(response.startsWith("HTTP/1.1 413"), response),
        () -> assertTrue(response.contains("\"document.validation.tooLarge\""), response),
        () ->
            assertTrue(response.contains(megabytes(DocumentUploadMapper.MAX_FILE_SIZE)), response));
  }

  @Test
  void should_name_no_size_for_too_many_files() throws Exception {
    // when
    HttpResponse<String> response =
        post(
            ApiPaths.TILESETS,
            MultipartFileBody.of(
                Collections.nCopies(maxPartCount + 1, fileOf(DataSize.ofBytes(1)))));

    // then
    assertAll(
        () -> assertEquals(413, response.statusCode()),
        () -> assertEquals("upload.tooLarge", JsonPath.read(response.body(), "$.messageKey")),
        () -> assertEquals(Map.of(), JsonPath.read(response.body(), "$.params")));
  }

  @Test
  void should_be_the_limit_the_webapp_checks_before_uploading() throws IOException {
    // when
    Matcher webappLimit =
        Pattern.compile("MAX_DOCUMENT_SIZE_MB = ([0-9]+);").matcher(Files.readString(WEBAPP_LIMIT));

    // then
    assertTrue(webappLimit.find(), "no MAX_DOCUMENT_SIZE_MB in " + WEBAPP_LIMIT);
    assertEquals(
        DocumentUploadMapper.MAX_FILE_SIZE.toMegabytes(), Long.parseLong(webappLimit.group(1)));
  }

  private static void assertError(
      HttpResponse<String> response, int status, String messageKey, DataSize max) {
    assertAll(
        () -> assertEquals(status, response.statusCode()),
        () -> assertEquals(messageKey, JsonPath.read(response.body(), "$.messageKey")),
        () -> assertEquals(megabytes(max), JsonPath.read(response.body(), "$.params.max")));
  }

  private static String megabytes(DataSize size) {
    return size.toMegabytes() + " MB";
  }

  private static DataSize plusOneByte(DataSize size) {
    return DataSize.ofBytes(size.toBytes() + 1);
  }

  private HttpResponse<String> upload(String path, DataSize fileSize)
      throws IOException, InterruptedException {
    return post(path, MultipartFileBody.of(List.of(fileOf(fileSize))));
  }

  private HttpResponse<String> post(String path, BodyPublisher body)
      throws IOException, InterruptedException {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + withId(path)))
            .header(HttpHeaders.CONTENT_TYPE, MultipartFileBody.CONTENT_TYPE)
            .POST(body)
            .build();
    return client.send(request, BodyHandlers.ofString());
  }

  /**
   * Sends only the headers. tomcat refuses the request by its content length, and closes the
   * connection instead of reading the body, so a client that sends it may not get the answer.
   */
  private String announceRequestOverTheLimit(String path) throws IOException {
    String headers =
        """
        POST %s HTTP/1.1
        Host: localhost
        Connection: close
        Content-Type: %s
        Content-Length: %d

        """
            .formatted(withId(path), MultipartFileBody.CONTENT_TYPE, maxRequestSize.toBytes() + 1);
    try (Socket socket = new Socket("localhost", port)) {
      socket.setSoTimeout(30_000);
      socket
          .getOutputStream()
          .write(headers.replace("\n", "\r\n").getBytes(StandardCharsets.US_ASCII));
      socket.shutdownOutput();
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static String withId(String path) {
    return path.replace("{id}", UUID.randomUUID().toString());
  }

  // sparse, so even the largest file costs neither memory nor disk
  private Path fileOf(DataSize size) throws IOException {
    Path file = tempDir.resolve(size.toBytes() + ".bin");
    try (RandomAccessFile zeros = new RandomAccessFile(file.toFile(), "rw")) {
      zeros.setLength(size.toBytes());
    }
    return file;
  }

  /**
   * A multipart body with a part per file. it has a content length, as a browser's has, tomcat
   * refuses a request over the request limit by it before reading any of it.
   */
  private static final class MultipartFileBody {

    private static final String BOUNDARY = "upload-size-limit-test";
    static final String CONTENT_TYPE = "multipart/form-data; boundary=" + BOUNDARY;

    private static final String PART_HEAD =
        """
        --%s
        Content-Disposition: form-data; name="file"; filename="upload.bin"
        Content-Type: application/octet-stream

        """
            .formatted(BOUNDARY);

    private static final String BODY_END =
        """
        --%s--
        """
            .formatted(BOUNDARY);

    static BodyPublisher of(List<Path> files) throws IOException {
      List<BodyPublisher> parts = new ArrayList<>();
      for (Path file : files) {
        parts.add(withCrlf(PART_HEAD));
        parts.add(BodyPublishers.ofFile(file));
        parts.add(withCrlf("\n"));
      }
      parts.add(withCrlf(BODY_END));
      return BodyPublishers.concat(parts.toArray(BodyPublisher[]::new));
    }

    // multipart wants CRLF line breaks, a text block has LF ones
    private static BodyPublisher withCrlf(String text) {
      return BodyPublishers.ofString(text.replace("\n", "\r\n"));
    }
  }

  @Configuration(proxyBeanMethods = false)
  @ImportAutoConfiguration({
    TomcatServletWebServerAutoConfiguration.class,
    DispatcherServletAutoConfiguration.class,
    WebMvcAutoConfiguration.class,
    MultipartAutoConfiguration.class,
    HttpMessageConvertersAutoConfiguration.class,
    JacksonAutoConfiguration.class
  })
  @Import({UploadController.class, GlobalErrorControllerAdvice.class})
  static class UploadApp {}

  @RestController
  static class UploadController {

    private final DocumentUploadMapper documentMapper = new DocumentUploadMapper() {};

    @PostMapping({ApiPaths.EXPERIMENT_DOCUMENTS, ApiPaths.SENSOR_DOCUMENTS})
    long uploadDocument(@RequestPart("file") MultipartFile file) {
      return documentMapper.toMetadata(file).sizeBytes();
    }

    @PostMapping(ApiPaths.TILESETS)
    long uploadTile(@RequestPart("file") MultipartFile file) {
      return file.getSize();
    }
  }
}
