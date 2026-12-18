'use strict'
const lang = document.documentElement.lang
const manualTitle = document.title
const base = '/api/v1/manual/' + lang
const $ = selector => document.querySelector(selector)
const main = $('main')
const list = $('#chapter-list')
const search = $('#chapter-search')
const paging = $('#chapter-pagination')
const viewer = $('.image-viewer')
const menu = $('.menu-toggle')
const contents = $('.contents')
const section = document.createElement('section')
section.className = 'chapter'
main.prepend(section)
let topics, context, idle, expiry, timer, current, revision = 0, query = 0
const lessonText = {
  en: ['Watch with Dyna', 'English audio and captions', 'Close video', 'Transcript', 'Playback unavailable. Retry or read the transcript.'],
  ar: ['شاهد مع داينا', 'صوت ونص باللغة العربية', 'إغلاق الفيديو', 'النص المكتوب', 'تعذر تشغيل الفيديو. أعد المحاولة أو اقرأ النص.'],
  fr: ['Voir avec Dyna', 'Audio et sous-titres en français', 'Fermer la vidéo', 'Transcription', 'Lecture indisponible. Réessayez ou consultez la transcription.'],
}[lang]
function stopLesson() {
  const player = section.querySelector('video')
  if (!player) return
  player.onerror = null
  player.pause()
  player.removeAttribute('src')
  player.load()
  player.remove()
}

function addLesson(lesson) {
  if (!lesson || lesson.id !== current) return
  const panel = document.createElement('div')
  panel.className = 'lesson'
  const intro = section.querySelector(':scope > p, :scope > ol, :scope > ul, :scope > dl')
  ;(intro || section.querySelector('h2')).after(panel)
  const toggle = element('button', '', panel)
  toggle.className = 'lesson-toggle'
  toggle.type = 'button'
  toggle.setAttribute('aria-expanded', 'false')
  toggle.setAttribute('aria-controls', 'lesson-screen')
  const icon = element('span', '', toggle)
  icon.className = 'lesson-icon'
  icon.setAttribute('aria-hidden', 'true')
  const label = element('span', '', toggle)
  const name = element('strong', lessonText[0], label)
  element('small', lessonText[1], label)
  const time = Math.floor(lesson.seconds / 60) + ':' + String(lesson.seconds % 60).padStart(2, '0')
  element('bdi', time, toggle).dir = 'ltr'
  const screen = element('div', '', panel)
  screen.id = 'lesson-screen'
  screen.hidden = true
  const error = element('p', lessonText[4], panel)
  error.setAttribute('role', 'status')
  error.hidden = true
  const details = element('details', '', panel)
  element('summary', lessonText[3], details)
  const transcript = element('ol', '', details)
  lesson.transcript.forEach(text => element('li', text, transcript))

  function close() {
    stopLesson()
    screen.hidden = true
    toggle.setAttribute('aria-expanded', 'false')
    name.textContent = lessonText[0]
  }
  toggle.onclick = () => {
    if (!screen.hidden) return close()
    error.hidden = true
    screen.hidden = false
    toggle.setAttribute('aria-expanded', 'true')
    name.textContent = lessonText[2]
    const video = element('video', '', screen)
    video.setAttribute('aria-label', section.querySelector('h2').textContent)
    video.controls = true
    video.playsInline = true
    video.disablePictureInPicture = true
    video.setAttribute('controlslist', 'nodownload noremoteplayback')
    video.onerror = () => {
      if (!video.isConnected) return
      close()
      error.hidden = false
    }
    video.src = base + '/videos/' + encodeURIComponent(lesson.id)
    video.play().catch(() => { /* Native controls remain available if playback needs another gesture. */ })
    video.focus({ preventScroll: true })
    screen.scrollIntoView({ block: 'nearest' })
  }
}
const marks = [document.body, viewer].map(parent => {
  const mark = document.createElement('span')
  mark.className = 'watermark'
  parent.append(mark)
  return mark
})
function clearReader() {
  document.title = manualTitle
  revision++
  query++
  document.body.hidden = true
  stopLesson()
  viewer.close()
  $('dialog img').removeAttribute('src')
  section.replaceChildren()
  paging.replaceChildren()
  list.replaceChildren()
}
function leave() {
  clearReader()
  location.replace('/')
}
function resetTimeout() {
  clearTimeout(expiry)
  if (idle > 0) expiry = setTimeout(leave, idle * 1000)
}
async function request(path) {
  const response = await fetch(base + path, { cache: 'no-store', credentials: 'same-origin' })
  if (!response.ok) throw Error('Manual unavailable')
  const data = await response.json()
  if (data.context && context && context !== data.context) {
    clearReader()
    location.reload()
    throw Error('Workspace changed')
  }
  resetTimeout()
  return data
}
function element(tag, text, parent) {
  const el = document.createElement(tag)
  el.textContent = text
  parent.append(el)
  return el
}
function link(topic, parent, prefix = '') {
  const a = element('a', prefix, parent)
  // Titles and groups are trusted, pre-escaped manual source, never user input.
  const label = document.createElement('span')
  label.innerHTML = topic.title
  a.append(label)
  a.href = '#' + topic.id
  return a
}
function setMenu(open) {
  contents.toggleAttribute('data-open', open)
  menu.setAttribute('aria-expanded', String(open))
}
const toggleChapters = $('#toggle-chapters')
let expandAll = false
toggleChapters.onclick = () => {
  expandAll = !expandAll
  expandGroup(null)
  contents.scrollTop = 0
}
function expandGroup(selected) {
  toggleChapters.textContent = expandAll ? toggleChapters.dataset.collapse : toggleChapters.dataset.expand
  toggleChapters.hidden = !list.childElementCount
  for (const button of list.querySelectorAll('h2 button')) {
    const open = expandAll || button === selected
    button.setAttribute('aria-expanded', String(open))
    button.parentElement.nextElementSibling.hidden = !open
  }
}
function renderNavigation(rows) {
  list.replaceChildren()
  let group, ul
  for (const row of rows) {
    if (row.group !== group) {
      group = row.group
      const box = element('div', '', list)
      const button = element('button', '', element('h2', '', box))
      button.type = 'button'
      element('span', '', button).innerHTML = group
      ul = element('ul', '', box)
      ul.id = 'topics-' + row.id
      button.setAttribute('aria-controls', ul.id)
      button.onclick = () => {
        const close = !expandAll && button.getAttribute('aria-expanded') === 'true'
        expandAll = false
        expandGroup(close ? null : button)
        button.scrollIntoView({ block: 'nearest' })
      }
    }
    const a = link(row, element('li', '', ul))
    if (row.id === current) a.setAttribute('aria-current', 'page')
  }
  const active = list.querySelector('[aria-current]')
  expandGroup(search.value.trim() ? list.querySelector('button') : active?.closest('div').querySelector('button'))
  $('#no-chapters').hidden = !!rows.length
}
async function read() {
  if (location.hash === '#manual-content') { main.focus(); return }
  stopLesson()
  const version = ++revision
  const topic = topics.find(t => t.id === location.hash.slice(1)) || topics[0]
  if (!topic) return leave()
  viewer.close()
  setMenu(false)
  const data = await request('/chapters/' + topic.id)
  if (version !== revision) return
  current = topic.id
  if (location.hash && location.hash !== '#' + current) history.replaceState(null, '', '#' + current)
  marks.forEach(m => { m.textContent = data.stamp })
  section.id = current
  section.innerHTML = data.html
  addLesson(data.video)
  for (const a of list.querySelectorAll('a')) {
    if (a.hash === '#' + current) a.setAttribute('aria-current', 'page')
    else a.removeAttribute('aria-current')
  }
  const active = list.querySelector('[aria-current]')
  if (active) expandGroup(active.closest('div').querySelector('button'))
  else if (search.value.trim()) {
    search.value = ''
    search.dispatchEvent(new Event('input'))
  }
  const i = topics.indexOf(topic)
  paging.replaceChildren()
  if (i) link(topics[i-1], paging, paging.dataset.previous + ' · ')
  if (topics[i+1]) link(topics[i+1], paging, paging.dataset.next + ' · ')
  document.body.hidden = false
  const heading = section.querySelector('h2')
  document.title = heading.textContent.trim() + ' · ' + manualTitle
  heading.tabIndex = -1
  heading.focus({preventScroll:true})
  window.scrollTo(0,0)
  list.querySelector('[aria-current]')?.scrollIntoView({ block: 'nearest' })
}
async function init() {
  const result = await request('/topics')
  topics = result.topics
  context = result.context
  idle = result.idle
  resetTimeout()
  renderNavigation(topics)
  $('.search').hidden = paging.hidden = false
  search.maxLength = 160
  if (location.hash === '#manual-content') history.replaceState(null,'','#start')
  await read()
  if (new URLSearchParams(location.search).has('search')) {
    setMenu(true)
    search.focus()
  }
  window.addEventListener('hashchange', () => read().catch(leave))
}
search.addEventListener('input', () => {
  const version = ++query
  clearTimeout(timer)
  if (!search.value.trim()) return renderNavigation(topics)
  list.replaceChildren()
  timer = setTimeout(async () => {
    try {
      const result = await request('/topics?q=' + encodeURIComponent(search.value))
      if (version === query) renderNavigation(result.topics)
    } catch { leave() }
  }, 220)
})
search.addEventListener('keydown', e => {
  if (e.key === 'Escape') { search.value = ''; search.dispatchEvent(new Event('input')) }
  if (e.key === 'Enter') list.querySelector('ul:not([hidden]) a')?.click()
})
menu.onclick = () => {
  setMenu(!contents.hasAttribute('data-open'))
  if (contents.hasAttribute('data-open')) search.focus()
}
document.addEventListener('click', e => {
  const img = e.target.closest('figure button')?.querySelector('img')
  if (img) {
    $('dialog img').src = img.src
    $('dialog img').alt = img.alt
    $('dialog p').textContent = img.closest('figure').querySelector('figcaption').textContent
    viewer.showModal()
  }
  const a = e.target.closest('a')
  if (a && a.hash === location.hash) setMenu(false)
})
viewer.onclose = () => { if (!viewer.open) $('dialog img').removeAttribute('src') }
document.addEventListener('contextmenu', e => { if (e.target.closest('img,video')) e.preventDefault() })
document.addEventListener('keydown', e => {
  if ((e.ctrlKey || e.metaKey) && ['s','p'].includes(e.key.toLowerCase())) e.preventDefault()
})
window.addEventListener('pagehide', clearReader)
window.addEventListener('pageshow', e => { if (e.persisted) location.reload() })
if ('BroadcastChannel' in window) {
  const changes = new BroadcastChannel('tmsone-workspace')
  changes.onmessage = e => { if(e.data === 'logout') leave(); else {clearReader(); location.reload()} }
}
document.addEventListener('visibilitychange', async () => {
  if (document.hidden) {
    section.querySelector('video')?.pause()
    document.documentElement.style.visibility = 'hidden'
    return
  }
  try {
    await request('/topics')
    if (!document.hidden) document.documentElement.style.visibility = ''
  } catch { leave() }
})
init().catch(leave)
