package ch.swisstopo.monteis.core.infrastructure.query;

import static org.junit.jupiter.api.Assertions.*;

import ch.swisstopo.monteis.core.infrastructure.exception.InvalidPagedRequestException;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.JacksonException;

/**
 * Exercises the actual JSON parsing path against realistic ag-grid wire payloads (not just
 * hand-built Java records) - ag-grid includes extra fields (e.g. sortModel's {@code type},
 * filterModel's {@code filterType} discriminator) that {@link SortModelItem}/{@link
 * TextFilterModel}/{@link NumberFilterModel} must tolerate rather than reject.
 */
class PagedRequestParserTest {
  private final PagedRequestParser parser = new PagedRequestParser(50000);

  @Test
  void should_parse_sort_model_with_unknown_fields() {
    // given: a real ag-grid sortModel entry, e.g. from ag-grid-community 36's IGetRowsParams
    RawPagedRequest raw =
        new RawPagedRequest(
            0, 20, "[{\"colId\":\"name\",\"sort\":\"asc\",\"type\":\"text\"}]", null);

    // when
    PagedRequest parsed = parser.parse(raw);

    // then
    assertEquals(1, parsed.sortModel().size());
    assertEquals("name", parsed.sortModel().getFirst().colId());
    assertEquals(SortDirection.ASC, parsed.sortModel().getFirst().sort());
  }

  @Test
  void should_parse_text_filter_model_with_discriminator_field() {
    // given: filterType is kept in the payload by EXISTING_PROPERTY and must be tolerated
    RawPagedRequest raw =
        new RawPagedRequest(
            0,
            20,
            null,
            "{\"code\":{\"filterType\":\"text\",\"type\":\"contains\",\"filter\":\"abc\"}}");

    // when
    PagedRequest parsed = parser.parse(raw);

    // then
    FilterModelItem model = parsed.filterModel().get("code");
    assertInstanceOf(TextFilterModel.class, model);
    assertEquals("contains", ((TextFilterModel) model).type());
    assertEquals("abc", ((TextFilterModel) model).filter());
  }

  @Test
  void should_parse_number_filter_model_with_discriminator_field() {
    RawPagedRequest raw =
        new RawPagedRequest(
            0,
            20,
            null,
            "{\"coordinates.x\":{\"filterType\":\"number\",\"type\":\"inRange\",\"filter\":1.0,\"filterTo\":5.0}}");

    // when
    PagedRequest parsed = parser.parse(raw);

    // then
    FilterModelItem model = parsed.filterModel().get("coordinates.x");
    assertInstanceOf(NumberFilterModel.class, model);
    assertEquals("inRange", ((NumberFilterModel) model).type());
    assertEquals(1.0, ((NumberFilterModel) model).filter());
    assertEquals(5.0, ((NumberFilterModel) model).filterTo());
  }

  @Test
  void should_parse_date_filter_model_with_discriminator_field() {
    // given
    RawPagedRequest raw =
        new RawPagedRequest(
            0,
            20,
            null,
            "{\"createdAt\":{\"filterType\":\"date\",\"type\":\"inRange\",\"dateFrom\":\"2026-01-01\",\"dateTo\":\"2026-12-31\"}}");

    // when
    PagedRequest parsed = parser.parse(raw);

    // then
    FilterModelItem model = parsed.filterModel().get("createdAt");
    assertInstanceOf(DateFilterModel.class, model);

    DateFilterModel dateModel = (DateFilterModel) model;
    assertEquals("inRange", dateModel.type());
    assertEquals("2026-01-01", dateModel.dateFrom());
    assertEquals("2026-12-31", dateModel.dateTo());
  }

  @Test
  void should_parse_set_filter_model_with_discriminator_field() {
    // given
    RawPagedRequest raw =
        new RawPagedRequest(
            0,
            20,
            null,
            "{\"createdAt\":{\"filterType\":\"set\",\"values\":[\"ACTIVE\",\"HISTORIC\"]}}");

    // when
    PagedRequest parsed = parser.parse(raw);

    // then
    FilterModelItem model = parsed.filterModel().get("createdAt");

    assertInstanceOf(SetFilterModel.class, model);

    SetFilterModel setModel = (SetFilterModel) model;
    assertEquals(Set.of("ACTIVE", "HISTORIC"), setModel.values());
  }

  @Test
  void should_default_to_empty_when_no_sort_or_filter_given() {
    RawPagedRequest raw = new RawPagedRequest(0, 20, null, null);

    PagedRequest parsed = parser.parse(raw);

    assertTrue(parsed.sortModel().isEmpty());
    assertTrue(parsed.filterModel().isEmpty());
    assertNull(parsed.search());
  }

  @Test
  void should_default_to_empty_when_sort_or_filter_is_blank() {
    // given: whitespace-only strings, distinct from null - isBlank() must catch these too
    RawPagedRequest raw = new RawPagedRequest(0, 20, "   ", " ");

    PagedRequest parsed = parser.parse(raw);

    assertTrue(parsed.sortModel().isEmpty());
    assertTrue(parsed.filterModel().isEmpty());
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("invalidJsonScenarios")
  void should_wrap_jackson_parsing_errors_in_invalid_request_exception(
      String testName, String sortModel, String filterModel) {

    // given
    RawPagedRequest raw = new RawPagedRequest(0, 20, sortModel, filterModel);

    // when / then
    InvalidPagedRequestException ex =
        assertThrows(InvalidPagedRequestException.class, () -> parser.parse(raw));

    assertInstanceOf(JacksonException.class, ex.getCause());
  }

  private static Stream<Arguments> invalidJsonScenarios() {
    return Stream.of(
        Arguments.of("Malformed sort model (unterminated array)", "[{", null),
        Arguments.of("Malformed filter model (invalid JSON)", null, "{not json"),
        Arguments.of("Sort model with wrong JSON shape (object instead of array)", "{}", null),
        Arguments.of(
            "Filter model with unknown discriminator",
            null,
            "{\"code\":{\"filterType\":\"boolean\",\"type\":\"equals\"}}"),
        Arguments.of(
            "Filter model with missing discriminator",
            null,
            "{\"code\":{\"type\":\"equals\",\"filter\":\"abc\"}}"));
  }

  @Test
  void should_reject_start_row_greater_than_end_row() {
    RawPagedRequest raw = new RawPagedRequest(50, 10, null, null);

    assertThrows(InvalidPagedRequestException.class, () -> parser.parse(raw));
  }

  @Test
  void should_reject_page_size_exceeding_maximum() {
    RawPagedRequest raw = new RawPagedRequest(0, 501, null, null);

    assertThrows(InvalidPagedRequestException.class, () -> parser.parse(raw));
  }

  @Test
  void should_allow_page_size_exactly_at_maximum() {
    RawPagedRequest raw = new RawPagedRequest(0, 500, null, null);

    assertDoesNotThrow(() -> parser.parse(raw));
  }

  @Test
  void should_parse_export_request_starting_at_zero_capped_at_configured_max_rows() {
    // given: an export request has no startRow/endRow of its own
    RawExportRequest raw =
        new RawExportRequest("[{\"colId\":\"name\",\"sort\":\"asc\",\"type\":\"text\"}]", null);

    // when
    PagedRequest parsed = parser.parseForExport(raw);

    // then: starts at 0, limit is the configured export cap (50000 in this test), not the 500
    // page-size cap parse(...) enforces
    assertEquals(0, parsed.startRow());
    assertEquals(50000, parsed.endRow());
    assertEquals(50000, parsed.limit());
    assertEquals("name", parsed.sortModel().getFirst().colId());
    assertNull(parsed.search());
  }

  @Test
  void should_default_export_request_to_empty_sort_and_filter_when_blank() {
    RawExportRequest raw = new RawExportRequest(null, null);

    PagedRequest parsed = parser.parseForExport(raw);

    assertTrue(parsed.sortModel().isEmpty());
    assertTrue(parsed.filterModel().isEmpty());
  }

  @Test
  void should_wrap_malformed_filter_model_json_in_export_request() {
    RawExportRequest raw = new RawExportRequest(null, "{not json");

    InvalidPagedRequestException ex =
        assertThrows(InvalidPagedRequestException.class, () -> parser.parseForExport(raw));
    assertInstanceOf(JacksonException.class, ex.getCause());
  }

  @Test
  void should_trim_and_normalize_search_in_export_request() {
    RawExportRequest raw = new RawExportRequest(null, null, "  export+term  ");

    PagedRequest parsed = parser.parseForExport(raw);

    assertEquals("export+term", parsed.search());
  }

  @Test
  void should_trim_and_normalize_search_when_provided() {
    RawPagedRequest raw = new RawPagedRequest(0, 20, null, null, "  sensor+alpha  ");

    PagedRequest parsed = parser.parse(raw);

    assertEquals("sensor+alpha", parsed.search());
  }

  @Test
  void should_normalize_blank_search_to_null() {
    RawPagedRequest raw = new RawPagedRequest(0, 20, null, null, "   ");

    PagedRequest parsed = parser.parse(raw);

    assertNull(parsed.search());
  }
}
