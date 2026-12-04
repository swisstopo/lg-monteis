export function caseInsensitiveComparator(a: string, b: string): number {
  return a.localeCompare(b, undefined, { sensitivity: 'base' });
}

export function timestampComparator(a: string | undefined, b: string | undefined): number {
  return toEpochMillis(a) - toEpochMillis(b);
}

// no timestamp => earliest, like ag-grid's default for empty values
function toEpochMillis(timestamp: string | undefined): number {
  return timestamp ? Date.parse(timestamp) : Number.NEGATIVE_INFINITY;
}
