const MIN_LENGTH = 3;
// To escape all the possible special characters
const REGEX_META = /[.*+?^${}()|[\]\\]/g;

export interface TextSegment {
  text: string;
  highlight: boolean;
}

export function extractSearchTerms(query?: string | null): string[] {
  if (!query) return [];
  // To split with + or space
  return query.split(/[+\s]+/).filter((term) => term.length >= MIN_LENGTH);
}

export function splitHighlightSegments(
  text?: string | null,
  searchQuery?: string | null,
): TextSegment[] {
  const value = text ?? '';
  const terms = extractSearchTerms(searchQuery);
  if (!value || terms.length === 0) return [{ text: value, highlight: false }];

  const pattern = new RegExp(
    `(${terms.map((t) => t.replace(REGEX_META, '\\$&')).join('|')})`,
    // Global and case-insensitive flag
    'gi',
  );
  const segments: TextSegment[] = [];
  let cursor = 0;

  for (const { index = 0, [0]: match } of value.matchAll(pattern)) {
    if (index > cursor) segments.push({ text: value.slice(cursor, index), highlight: false });
    segments.push({ text: match, highlight: true });
    cursor = index + match.length;
  }

  if (cursor < value.length) segments.push({ text: value.slice(cursor), highlight: false });
  return segments;
}
