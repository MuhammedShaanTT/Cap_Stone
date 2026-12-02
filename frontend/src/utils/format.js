/** Turns an enum value like "NEEDS_REVIEW" into sentence case: "Needs review". */
export function humanize(value) {
  if (value === null || value === undefined || value === '') return '';
  const text = String(value).replace(/[_-]+/g, ' ').trim().toLowerCase();
  return text.charAt(0).toUpperCase() + text.slice(1);
}
