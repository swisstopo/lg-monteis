package ch.swisstopo.monteis.core.infrastructure.query;

import org.jspecify.annotations.Nullable;

/**
 * The flat, query-parameter-bindable shape of a CSV export request: {@code sortModel}/{@code
 * filterModel} (JSON strings, see {@link RawPagedRequest}) plus an optional {@code search} string -
 * unlike a paged grid request, an export has no client-driven {@code startRow}/{@code endRow}; the
 * row cap is server-side and configured. Use {@link PagedRequestParser#parseForExport(RawExportRequest)}
 * to turn this into a {@link PagedRequest}.
 */
public record RawExportRequest(
    @Nullable String sortModel, @Nullable String filterModel, @Nullable String search) {

  public RawExportRequest(@Nullable String sortModel, @Nullable String filterModel) {
    this(sortModel, filterModel, null);
  }
}
