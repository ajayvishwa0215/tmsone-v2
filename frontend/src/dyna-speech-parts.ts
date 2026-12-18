/** Fit complete sentences in Dyna requests where possible, preserving long identifiers. */
export function speechParts(text: string): string[] {
  const parts: string[] = []
  let rest = text.trim()
  while (rest.length > 500) {
    const limit = parts.length ? 420 : 180
    let space = 0, sentence = 0
    for (let i = 1; i <= limit; i++) {
      if (!/\s/.test(rest[i])) continue
      space = i
      if (/[.!?؟…]/.test(rest[i - 1])) sentence = i
    }
    let end = sentence || space || limit
    if (/[\uD800-\uDBFF]/.test(rest[end - 1])) end--
    parts.push(rest.slice(0, end))
    rest = rest.slice(end).trimStart()
  }
  if (rest) parts.push(rest)
  return parts
}
