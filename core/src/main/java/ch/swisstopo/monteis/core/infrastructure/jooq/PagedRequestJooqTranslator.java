package ch.swisstopo.monteis.core.infrastructure.jooq;

import ch.swisstopo.monteis.core.infrastructure.exception.InvalidPagedRequestException;
import ch.swisstopo.monteis.core.infrastructure.query.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.SortField;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;

/**
 * Translates a generic {@link PagedRequest} into jOOQ {@link Condition}/{@link SortField}s. Each
 * module supplies its own {@code colId -> jOOQ Field} mapping (jOOQ fields are inherently
 * module-specific), so this is the one place the sort/filter iteration and dispatch logic lives.
 */
public final class PagedRequestJooqTranslator {

  private static final int MIN_SEARCH_TERM_LENGTH = 3;

  private PagedRequestJooqTranslator() {}

  public record JooqPageCriteria(Condition condition, Collection<SortField<?>> sortFields) {}

  /**
   * @param columnsByColId maps ag-grid {@code colId}s to the jOOQ field they sort/filter on
   * @param defaultSort used when the request has no sort model, to keep offset-based paging
   *     stable across requests
   */
  public static JooqPageCriteria translate(
      PagedRequest request, Map<String, Field<?>> columnsByColId, SortField<?> defaultSort) {
    Condition condition = toCondition(request.filterModel(), columnsByColId);
    Collection<SortField<?>> sortFields = toSortFields(request.sortModel(), columnsByColId);
    if (sortFields.isEmpty() && defaultSort != null) {
      sortFields = List.of(defaultSort);
    }
    return new JooqPageCriteria(condition, sortFields);
  }

  public static Condition quickSearchCondition(
      @Nullable String search, List<Field<?>> searchableFields) {
    if (search == null
        || search.isBlank()
        || searchableFields == null
        || searchableFields.isEmpty()) {
      return DSL.noCondition();
    }

    List<Field<String>> fields =
        searchableFields.stream().map(field -> field.cast(String.class)).toList();

    // TODO: split with + or white space will refactor one out
    Condition[] termConditions =
        Arrays.stream(search.trim().split("[+\\s]+"))
            .map(String::trim)
            .filter(term -> term.length() >= MIN_SEARCH_TERM_LENGTH)
            .map(term -> DSL.or(fields.stream().map(f -> f.containsIgnoreCase(term)).toList()))
            .toArray(Condition[]::new);

    return termConditions.length == 0 ? DSL.noCondition() : DSL.and(termConditions);
  }

  private static Collection<SortField<?>> toSortFields(
      List<SortModelItem> sortModel, Map<String, Field<?>> columnsByColId) {
    List<SortField<?>> sortFields = new ArrayList<>();
    for (SortModelItem item : sortModel) {
      Field<?> field = requireField(item.colId(), columnsByColId);
      sortFields.add(
          switch (item.sort()) {
            case ASC -> field.asc();
            case DESC -> field.desc();
          });
    }
    return sortFields;
  }

  private static Condition toCondition(
      Map<String, FilterModelItem> filterModel, Map<String, Field<?>> columnsByColId) {
    Condition condition = DSL.noCondition();
    for (Map.Entry<String, FilterModelItem> entry : filterModel.entrySet()) {
      Field<?> field = requireField(entry.getKey(), columnsByColId);
      condition = condition.and(toCondition(field, entry.getValue()));
    }
    return condition;
  }

  private static Condition toCondition(Field<?> field, FilterModelItem model) {
    return switch (model) {
      case TextFilterModel text -> textCondition(field, text);
      case NumberFilterModel number -> numberCondition(field, number);
      case DateFilterModel date -> dateCondition(field, date);
      case SetFilterModel set -> setCondition(field, set);
    };
  }

  private static Condition textCondition(Field<?> raw, TextFilterModel model) {
    Field<String> field = raw.cast(String.class);
    return switch (model.type()) {
      case AgGridFilter.CONTAINS -> field.containsIgnoreCase(model.filter());
      case AgGridFilter.NOT_CONTAINS -> field.notContainsIgnoreCase(model.filter());
      case AgGridFilter.EQUALS -> field.equalIgnoreCase(model.filter());
      case AgGridFilter.NOT_EQUAL -> field.notEqualIgnoreCase(model.filter());
      case AgGridFilter.STARTS_WITH -> field.startsWithIgnoreCase(model.filter());
      case AgGridFilter.ENDS_WITH -> field.endsWithIgnoreCase(model.filter());
      case AgGridFilter.BLANK -> field.isNull().or(field.eq(""));
      case AgGridFilter.NOT_BLANK -> field.isNotNull().and(field.ne(""));
      case null, default ->
          throw new InvalidPagedRequestException("Unsupported text filter type: " + model.type());
    };
  }

  private static Condition numberCondition(Field<?> raw, NumberFilterModel model) {
    // Cast rather than an unchecked (Field<Double>) cast: the underlying column may be any
    // numeric type (Integer, Double, ...) depending on the module, and .cast() coerces it to
    // Double at the SQL level regardless, instead of failing at bind time on a type mismatch.
    Field<Double> field = raw.cast(Double.class);
    return switch (model.type()) {
      case AgGridFilter.EQUALS -> field.eq(model.filter());
      case AgGridFilter.NOT_EQUAL -> field.ne(model.filter());
      case AgGridFilter.LESS_THAN -> field.lt(model.filter());
      case AgGridFilter.LESS_THAN_OR_EQUAL -> field.le(model.filter());
      case AgGridFilter.GREATER_THAN -> field.gt(model.filter());
      case AgGridFilter.GREATER_THAN_OR_EQUAL -> field.ge(model.filter());
      case AgGridFilter.IN_RANGE -> field.between(model.filter(), model.filterTo());
      case AgGridFilter.BLANK -> field.isNull();
      case AgGridFilter.NOT_BLANK -> field.isNotNull();
      case null, default ->
          throw new InvalidPagedRequestException("Unsupported number filter type: " + model.type());
    };
  }

  private static Condition dateCondition(Field<?> raw, DateFilterModel model) {
    Field<LocalDate> field = raw.cast(LocalDate.class);

    LocalDate fromDate = model.dateFrom() != null ? LocalDate.parse(model.dateFrom()) : null;

    LocalDate toDate = model.dateTo() != null ? LocalDate.parse(model.dateTo()) : null;

    return switch (model.type()) {
      case AgGridFilter.EQUALS -> field.eq(fromDate);
      case AgGridFilter.NOT_EQUAL -> field.ne(fromDate);
      case AgGridFilter.LESS_THAN -> field.lt(fromDate);
      case AgGridFilter.LESS_THAN_OR_EQUAL -> field.le(fromDate);
      case AgGridFilter.GREATER_THAN -> field.gt(fromDate);
      case AgGridFilter.GREATER_THAN_OR_EQUAL -> field.ge(fromDate);
      case AgGridFilter.IN_RANGE -> field.between(fromDate, toDate);
      case AgGridFilter.BLANK -> field.isNull();
      case AgGridFilter.NOT_BLANK -> field.isNotNull();
      case null, default ->
          throw new InvalidPagedRequestException("Unsupported date filter type: " + model.type());
    };
  }

  private static Condition setCondition(Field<?> raw, SetFilterModel model) {
    Set<String> values = model.values();
    if (values == null || values.isEmpty()) {
      return DSL.falseCondition();
    }

    // Mirrors ag-grid's own Set Filter convention: a null entry in `values` means "match blank
    // (null) cells" - e.g. MultiSelectFilter's "No Main Experiment" pseudo-option for a sensor
    // with no main experiment.
    List<String> nonNullValues = values.stream().filter(Objects::nonNull).toList();
    boolean includeBlanks = nonNullValues.size() != values.size();

    Field<String> field = raw.cast(String.class);
    Condition condition = nonNullValues.isEmpty() ? DSL.falseCondition() : field.in(nonNullValues);
    return includeBlanks ? condition.or(field.isNull()) : condition;
  }

  private static final class AgGridFilter {
    static final String EQUALS = "equals";
    static final String NOT_EQUAL = "notEqual";
    static final String LESS_THAN = "lessThan";
    static final String LESS_THAN_OR_EQUAL = "lessThanOrEqual";
    static final String GREATER_THAN = "greaterThan";
    static final String GREATER_THAN_OR_EQUAL = "greaterThanOrEqual";
    static final String IN_RANGE = "inRange";
    static final String BLANK = "blank";
    static final String NOT_BLANK = "notBlank";
    // text specific
    static final String CONTAINS = "contains";
    static final String NOT_CONTAINS = "notContains";
    static final String STARTS_WITH = "startsWith";
    static final String ENDS_WITH = "endsWith";
  }

  private static Field<?> requireField(String colId, Map<String, Field<?>> columnsByColId) {
    Field<?> field = columnsByColId.get(colId);
    if (field == null) {
      throw new InvalidPagedRequestException("Unknown sortable/filterable column: " + colId);
    }
    return field;
  }
}
