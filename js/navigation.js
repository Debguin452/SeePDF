// Pure page-navigation logic. No DOM access — keeps this testable and
// independent from the renderer, per the project's architecture rule.

export function clampPage(page, totalPages) {
  const total = Math.max(1, totalPages | 0);
  let p = Number.isFinite(page) ? Math.trunc(page) : 1;
  if (p < 1) p = 1;
  if (p > total) p = total;
  return p;
}

export function nextPage(current, totalPages) {
  return clampPage(current + 1, totalPages);
}

export function prevPage(current, totalPages) {
  return clampPage(current - 1, totalPages);
}

export function goToPage(target, totalPages) {
  return clampPage(target, totalPages);
}

export function isValidPageNumber(page, totalPages) {
  const total = Math.max(1, totalPages | 0);
  return (
    typeof page === 'number' &&
    Number.isInteger(page) &&
    page >= 1 &&
    page <= total
  );
}
