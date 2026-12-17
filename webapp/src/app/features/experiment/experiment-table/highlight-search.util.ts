const MIN_SEARCH_TERM_LENGTH = 3;

export function extractSearchTerms(query: string | null | undefined): string[] {
  if (!query) {
    return [];
  }
  return query
    .trim()
    .split(/[+\s]+/)
    .map((term) => term.trim())
    .filter((term) => term.length >= MIN_SEARCH_TERM_LENGTH);
}

function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

export function highlightTextHtml(
  text: string | null | undefined,
  searchQuery: string | null | undefined,
): string {
  const safeText = escapeHtml(text ?? '');
  const terms = extractSearchTerms(searchQuery);
  if (!safeText || terms.length === 0) {
    return safeText;
  }

  const pattern = new RegExp(
    `(${terms.map((term) => escapeRegExp(escapeHtml(term))).join('|')})`,
    'gi',
  );
  return safeText.replace(pattern, '<mark class="search-highlight">$1</mark>');
}
