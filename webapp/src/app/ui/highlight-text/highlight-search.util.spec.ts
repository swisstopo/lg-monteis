import { describe, expect, it } from 'vitest';
import { extractSearchTerms, splitHighlightSegments } from './highlight-search.util';

describe('highlight-search.util', () => {
  describe('extractSearchTerms', () => {
    it('splits by whitespace and + and filters out terms shorter than 3 characters', () => {
      expect(extractSearchTerms('a ab+abc   def+g')).toEqual(['abc', 'def']);
    });

    it('returns an empty array for empty or missing queries', () => {
      expect(extractSearchTerms()).toEqual([]);
      expect(extractSearchTerms(null)).toEqual([]);
      expect(extractSearchTerms('  +  ')).toEqual([]);
    });
  });

  describe('splitHighlightSegments', () => {
    it('returns a single unhighlighted segment when there are no matching terms', () => {
      expect(splitHighlightSegments('Alpine ridge', 'ab')).toEqual([
        { text: 'Alpine ridge', highlight: false },
      ]);
      expect(splitHighlightSegments(null, 'alpine')).toEqual([{ text: '', highlight: false }]);
    });

    it('highlights matching segments case-insensitively while preserving text', () => {
      expect(splitHighlightSegments('Alpine ridge', 'RIDGE+alpine')).toEqual([
        { text: 'Alpine', highlight: true },
        { text: ' ', highlight: false },
        { text: 'ridge', highlight: true },
      ]);
    });

    it('escapes regex metacharacters in search terms', () => {
      expect(splitHighlightSegments('Sensor [1]+(test) OK', '[1]+(test)')).toEqual([
        { text: 'Sensor ', highlight: false },
        { text: '[1]+(test)', highlight: true },
        { text: ' OK', highlight: false },
      ]);
    });
  });
});
