import type { DocumentLayout, PrintBlock } from './document-designer-model'

export type CanvasRow = { full: true; block: PrintBlock } | { full: false; cells: (PrintBlock | undefined)[] }
export type CanvasPosition = { row: number; column: 1 | 2; insert: boolean }

const paperSizes = { A4: [210, 297], LETTER: [215.9, 279.4], LEGAL: [215.9, 355.6] }

export function pageSize({ paperSize, orientation }: DocumentLayout) {
  const [short, long] = paperSizes[paperSize]
  return orientation === 'LANDSCAPE' ? { width: long, height: short } : { width: short, height: long }
}

export function printableSize(layout: DocumentLayout) {
  const { width, height } = pageSize(layout)
  return { width: width - layout.marginLeft - layout.marginRight, height: height - layout.marginTop - layout.marginBottom }
}

export function isFullWidth(block: PrintBlock, columns: number) {
  return columns === 1 || block.span === columns || block.kind === 'CONTENT' || block.kind === 'PAGE_BREAK'
    || block.kind === 'TABLE' || !!block.positionMode && block.positionMode !== 'FLOW'
}

export function positionId(block: PrintBlock) {
  return block.kind === 'CONTENT' ? 'content' : block.id
}

export function canAnchorTo(block: PrintBlock, columns: number) {
  return block.kind === 'CONTENT' || block.kind !== 'PAGE_BREAK' && isFullWidth(block, columns)
    && (!block.positionMode || block.positionMode === 'FLOW') && !block.visibleWhen && block.whenEmpty !== 'HIDE'
}

export function flowPosition(block: PrintBlock): PrintBlock {
  return { ...block, positionMode: undefined, anchorId: undefined, xMm: undefined, yMm: undefined, widthMm: undefined, heightMm: undefined }
}

export function placeAnchors(blocks: PrintBlock[], columns: number) {
  const targets = new Set(blocks.filter(block => canAnchorTo(block, columns)).map(positionId))
  const result: PrintBlock[] = []
  for (const block of blocks) {
    if (block.positionMode !== 'ANCHORED') {
      result.push(block)
      const id = positionId(block)
      if (id && targets.has(id)) {
        result.push(...blocks.filter(item => item.positionMode === 'ANCHORED' && item.anchorId === id))
      }
    } else if (!block.anchorId || !targets.has(block.anchorId)) {
      result.push(flowPosition(block))
    }
  }
  return result
}

export function canvasRows({ blocks, columns }: DocumentLayout): CanvasRow[] {
  const rows: CanvasRow[] = []
  let pending: (PrintBlock | undefined)[] = []
  function finishRow() {
    if (pending.length) rows.push({ full: false, cells: pending })
    pending = []
  }
  for (const block of blocks) {
    if (isFullWidth(block, columns)) {
      finishRow()
      rows.push({ full: true, block })
    } else {
      if (block.startsRow || block.columnStart === 1) finishRow()
      if (!pending.length && block.columnStart === 2) pending.push(undefined)
      pending.push(block)
      if (pending.length === columns) finishRow()
    }
  }
  finishRow()
  return rows
}

export function placeOnCanvas(rows: CanvasRow[], columns: 1 | 2, block: PrintBlock, position: CanvasPosition) {
  const next = rows.map(row => row.full ? { ...row } : { ...row, cells: row.cells.slice() })
  const full = isFullWidth(block, columns)
  const target = next[position.row]
  const source = next.findIndex(row => row.full ? row.block === block : row.cells.includes(block))
  let displaced: PrintBlock | undefined
  if (!position.insert) {
    if (!target || full !== target.full) return undefined
    displaced = target.full ? target.block : target.cells[position.column - 1]
    if (displaced === block || (displaced && source < 0)) return undefined
  }

  // Keep source rows in place until after the target has been resolved.
  if (source >= 0) {
    const row = next[source]
    if (row.full) {
      if (displaced) row.block = displaced
      else next[source] = { full: false, cells: [] }
    } else {
      row.cells[row.cells.indexOf(block)] = displaced
    }
  }
  if (position.insert) {
    if (full) next.splice(position.row, 0, { full: true, block })
    else {
      const cells: (PrintBlock | undefined)[] = []
      cells[position.column - 1] = block
      next.splice(position.row, 0, { full: false, cells })
    }
  } else if (target) {
    if (target.full) target.block = block
    else target.cells[position.column - 1] = block
  }

  let selected = -1
  const blocks: PrintBlock[] = []
  for (const row of next) {
    if (row.full) {
      if (row.block === block) selected = blocks.length
      blocks.push({ ...row.block, columnStart: undefined, startsRow: undefined })
      continue
    }
    let first = true
    row.cells.forEach((cell, index) => {
      if (!cell) return
      if (cell === block) selected = blocks.length
      blocks.push({ ...cell, columnStart: index === 0 ? 1 : 2, startsRow: first || undefined })
      first = false
    })
  }
  if (selected < 0 || blocks.some((item, index) => item.kind === 'PAGE_BREAK' &&
    (index === 0 || index === blocks.length - 1 || blocks[index - 1].kind === 'PAGE_BREAK'))) return undefined
  const active = blocks[selected]
  const ordered = placeAnchors(blocks, columns)
  if (ordered.some((item, index) => item.kind === 'PAGE_BREAK' &&
    (index === 0 || index === ordered.length - 1 || ordered[index - 1].kind === 'PAGE_BREAK'))) return undefined
  return { blocks: ordered, selected: ordered.indexOf(active) }
}
