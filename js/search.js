// Pure text-search logic over already-extracted page text.
// app.js is responsible for extracting text per page via PDF.js'
// getTextContent() and feeding it in here; this module knows nothing
// about PDF.js or the DOM.

function escapeRegExp(str) {
  return str.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * @param {string[]} pageTexts - pageTexts[0] is page 1's text, etc.
 * @param {string} query
 * @returns {{page:number, index:number}[]} matches in document order
 */
export function searchPages(pageTexts, query) {
  const q = query.trim();
  if (!q) return [];
  const re = new RegExp(escapeRegExp(q), 'gi');
  const results = [];
  pageTexts.forEach((text, i) => {
    if (!text) return;
    let m;
    while ((m = re.exec(text)) !== null) {
      results.push({ page: i + 1, index: m.index });
      if (m.index === re.lastIndex) re.lastIndex++; // guard zero-length
    }
  });
  return results;
}

export function nextMatch(results, currentIndex) {
  if (results.length === 0) return -1;
  return (currentIndex + 1) % results.length;
}

export function prevMatch(results, currentIndex) {
  if (results.length === 0) return -1;
  return (currentIndex - 1 + results.length) % results.length;
}
