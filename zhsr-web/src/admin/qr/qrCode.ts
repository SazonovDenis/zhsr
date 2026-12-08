import type { Font } from 'opentype.js'
import { parse } from 'opentype.js'
import QRCode from 'qrcode'
import { shallowRef } from 'vue'

import fontUrl from './fonts/Oswald-300.ttf?url'

/** Вагон, станция или вагон для бота Telegram (подписка пассажира на рейс вагона): для чего делается QR-код. */
export type QrKind = 'wagon' | 'station' | 'telegram'

/** Формат файла QR-кода. */
export type QrFormat = 'svg' | 'png'

/** Размеры PNG по ширине, в пикселях. */
export const QR_PNG_SIZES = [256, 512, 1024, 2048]

/** Объект, для которого делается QR-код. */
export interface QrItem {
  kind: QrKind
  /** часть адреса после базового: «qr/wagon/304943»; при заданном url — только ключ объекта */
  path: string
  /** полный адрес — без базового: ссылка на бота Telegram; нет — базовый адрес и path */
  url?: string
  /** подпись объекта: «Вагон 304943» или название станции; уже переведена (подсказки, alt) */
  caption: string
  /** надпись на плашке в центре кода под логотипом: номер вагона или название станции */
  plateText: string
  /** имя в имени файла: номер вагона или название станции латиницей */
  fileName: string
}

/** Параметры картинки QR-кода. */
export interface QrOptions {
  url: string
  /** надпись на плашке в центре кода под логотипом */
  plateText: string
  topText: string
  bottomText: string
}

/** Поля вокруг кода, в модулях (по стандарту QR — 4). */
const QUIET = 4
/** Высота полосы текста над кодом и под ним, в модулях; полосы нет, если текста нет. */
const BAND = 2
/** Расстояние от текста до модулей кода, в модулях: текст заходит в поле вокруг кода, остаётся не меньше двух модулей. */
const TEXT_GAP = 2.2
/** Наибольший шрифт текста над кодом и под ним, в модулях. */
const TEXT_SIZE = 3
/** Размер надписи на плашке в долях высоты плашки. */
const PLATE_TEXT_SIZE = 0.34
/** Какую долю ширины плашки занимает надпись: остальное — поля. */
const PLATE_TEXT_FILL = 0.88
/** Наибольшая ширина плашки в долях размера кода. */
const MAX_BOX_WIDTH = 0.5
/** Логотип: размеры знака эталона src/shared/icons/logo.svg. */
const LOGO_WIDTH = 203.59
const LOGO_HEIGHT = 240
const LOGO_SVG =
  '<g stroke-width="40" stroke-linecap="round">' +
  '<line x1="77.35" y1="20" x2="20" y2="220" stroke="#1E4BD2"/>' +
  '<line x1="130.47" y1="44" x2="86.88" y2="196" stroke="#E5603A"/>' +
  '<line x1="183.59" y1="68" x2="153.76" y2="172" stroke="#F2A33A"/></g>'

/** Ближайшее нечётное целое число модулей. */
function oddModules(value: number): number {
  const rounded = Math.round(value)
  return rounded % 2 === 1 ? rounded : rounded + 1
}

/** Число для атрибута SVG: до тысячных. */
function num(value: number): string {
  return String(Math.round(value * 1000) / 1000)
}

/**
 * Шрифт надписей на коде: Oswald 300 (SIL Open Font License, текст лицензии —
 * fonts/OFL.txt). Надписи выводятся контурами (path), а не текстом SVG, поэтому от шрифтов у пользователя ничего не
 * зависит.
 */

/** Загруженный шрифт; null — ещё не загружен (читается реактивно: панель показывает код, когда он готов). */
export const qrFont = shallowRef<Font | null>(null)
let fontLoading: Promise<Font> | null = null

async function loadFont(url: string): Promise<Font> {
  const response = await fetch(url)
  if (!response.ok) throw new Error(`Font is not loaded: ${url}`)
  return parse(await response.arrayBuffer())
}

/** Загрузить шрифт один раз; после ошибки следующий вызов пробует снова. */
export function loadQrFont(): Promise<Font> {
  fontLoading ??= loadFont(fontUrl)
    .then((font) => (qrFont.value = font))
    .catch((e: unknown) => {
      fontLoading = null
      throw e
    })
  return fontLoading
}

/** Высота прописных букв шрифта в долях размера: по ней текст ставится на нужном расстоянии от кода. */
function capHeight(font: Font): number {
  const cap = (font.tables as { os2?: { sCapHeight?: number } }).os2?.sCapHeight
  return (cap ?? font.unitsPerEm * 0.7) / font.unitsPerEm
}

/** Раскладка строки: глифы, их позиции и ширина строки в единицах шрифта (ширина глифа плюс кернинг пары). */
function layoutText(font: Font, text: string) {
  const glyphs = [...text].map((char) => font.charToGlyph(char))
  const offsets: number[] = []
  let units = 0
  glyphs.forEach((glyph, i) => {
    offsets.push(units)
    units += glyph.advanceWidth ?? 0
    const next = glyphs[i + 1]
    if (next) units += font.getKerningValue(glyph, next)
  })
  return { glyphs, offsets, units }
}

/**
 * Строка текста по центру контурами шрифта: размер не крупнее maxSize и не шире, чем влезает в width. baseline —
 * линия письма или функция от размера шрифта.
 *
 * Буквы раскладываются здесь (ширина глифа плюс кернинг пары), а не через font.getPath: он применяет таблицу замен
 * шрифта (GSUB), которую opentype.js у Oswald разобрать не может.
 */
function textLine(
  font: Font,
  text: string,
  cx: number,
  baseline: number | ((size: number) => number),
  width: number,
  maxSize: number,
): string {
  const { glyphs, offsets, units } = layoutText(font, text)
  const size = Math.min(maxSize, (width * font.unitsPerEm) / units)
  const scale = size / font.unitsPerEm
  const y = typeof baseline === 'number' ? baseline : baseline(size)
  const left = cx - (units * scale) / 2
  const d = glyphs.map((glyph, i) => glyph.getPath(left + offsets[i]! * scale, y, size).toPathData(3)).join('')
  return `<path d="${d}" fill="#000"/>`
}

/** Знак логотипа размером logoH по высоте с левым верхним углом в (x, y). */
function logoAt(x: number, y: number, logoH: number): string {
  return `<g transform="translate(${num(x)} ${num(y)}) scale(${num(logoH / LOGO_HEIGHT)})">${LOGO_SVG}</g>`
}

/** Содержимое плашки в центре кода (центр cx, cy; размеры boxW, boxH): логотип сверху, надпись под ним. */
function plateContent(font: Font, text: string, cx: number, cy: number, boxW: number, boxH: number): string[] {
  const top = cy - boxH / 2
  const logoH = boxH * 0.4
  const logoW = (logoH * LOGO_WIDTH) / LOGO_HEIGHT
  return [
    logoAt(cx - logoW / 2, top + boxH * 0.1, logoH),
    textLine(font, text, cx, top + boxH * 0.87, boxW * PLATE_TEXT_FILL, boxH * PLATE_TEXT_SIZE),
  ]
}

/**
 * QR-код как SVG: уровень коррекции H (до 30% кода можно закрыть), в центре на белой плашке логотип и подпись,
 * над кодом topText, под ним bottomText (пустой текст — полосы нет). Размер в SVG — в модулях; размер картинки
 * задаёт вызывающий атрибутом width.
 */
export function buildQrSvg(options: QrOptions, width: number, font: Font): string {
  const qr = QRCode.create(options.url, { errorCorrectionLevel: 'H' })
  const n = qr.modules.size
  const data = qr.modules.data
  const total = n + QUIET * 2
  const top = options.topText ? BAND : 0
  const bottom = options.bottomText ? BAND : 0
  const height = total + top + bottom

  let path = ''
  for (let y = 0; y < n; y++) {
    for (let x = 0; x < n; x++) {
      if (data[y * n + x]) path += `M${x + QUIET} ${y + QUIET + top}h1v1h-1z`
    }
  }

  // плашка в центре: около 13% площади кода
  const cx = total / 2
  const cy = top + total / 2
  // плашка — по границам модулей кода: размеры нечётные (n нечётно), поэтому края плашки симметричны и целые
  // плашка — квадрат; надпись шире квадрата (длинное название станции) растягивает её в прямоугольник, но не шире
  // MAX_BOX_WIDTH доли кода: дальше надпись сжимается по ширине плашки
  const boxH = oddModules(n * 0.3)
  const textNeed = (layoutText(font, options.plateText).units / font.unitsPerEm) * boxH * PLATE_TEXT_SIZE
  const boxW = Math.min(oddModules(Math.max(boxH, textNeed / PLATE_TEXT_FILL)), oddModules(n * MAX_BOX_WIDTH))

  const parts = [
    `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${num((width * height) / total)}" viewBox="0 0 ${num(total)} ${num(height)}">`,
    `<rect width="${num(total)}" height="${num(height)}" fill="#fff"/>`,
    `<path d="${path}" fill="#000" shape-rendering="crispEdges"/>`,
    `<rect x="${num(cx - boxW / 2)}" y="${num(cy - boxH / 2)}" width="${num(boxW)}" height="${num(boxH)}" fill="#fff"/>`,
    ...plateContent(font, options.plateText, cx, cy, boxW, boxH),
  ]
  const textWidth = total - QUIET
  // текст — над кодом и под ним на расстоянии TEXT_GAP от его модулей
  const codeTop = top + QUIET
  const codeBottom = codeTop + n
  if (options.topText) {
    parts.push(textLine(font, options.topText, cx, codeTop - TEXT_GAP, textWidth, TEXT_SIZE))
  }
  if (options.bottomText) {
    parts.push(
      textLine(
        font,
        options.bottomText,
        cx,
        (size) => codeBottom + TEXT_GAP + size * capHeight(font),
        textWidth,
        TEXT_SIZE,
      ),
    )
  }
  parts.push('</svg>')
  return parts.join('')
}

/** SVG как адрес для картинки на странице. */
export function svgDataUrl(svg: string): string {
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

/** SVG в PNG: рисует картинку на холсте нужной ширины. */
export async function svgToPng(svg: string): Promise<Blob> {
  const image = new Image()
  image.src = svgDataUrl(svg)
  await image.decode()
  const canvas = document.createElement('canvas')
  canvas.width = image.naturalWidth
  canvas.height = image.naturalHeight
  const context = canvas.getContext('2d')
  if (!context) throw new Error('Canvas 2D is not available')
  context.drawImage(image, 0, 0, canvas.width, canvas.height)
  return new Promise((resolve, reject) => {
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('PNG is not created'))), 'image/png')
  })
}

/** QR-код файлом: SVG или PNG заданной ширины. */
export async function buildQrFile(options: QrOptions, format: QrFormat, pngSize: number): Promise<Blob> {
  const font = await loadQrFont()
  if (format === 'svg') return new Blob([buildQrSvg(options, 1024, font)], { type: 'image/svg+xml' })
  return svgToPng(buildQrSvg(options, pngSize, font))
}

/** Скачать файл под заданным именем. */
export function downloadBlob(blob: Blob, fileName: string) {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/** Имя файла: qr-wagon-58932.svg, qr-station-astana.png. */
export function qrFileName(item: QrItem, format: QrFormat): string {
  return `qr-${item.kind}-${item.fileName}.${format}`
}

const TRANSLIT: Record<string, string> = {
  а: 'a',
  б: 'b',
  в: 'v',
  г: 'g',
  д: 'd',
  е: 'e',
  ё: 'e',
  ж: 'zh',
  з: 'z',
  и: 'i',
  й: 'y',
  к: 'k',
  л: 'l',
  м: 'm',
  н: 'n',
  о: 'o',
  п: 'p',
  р: 'r',
  с: 's',
  т: 't',
  у: 'u',
  ф: 'f',
  х: 'kh',
  ц: 'ts',
  ч: 'ch',
  ш: 'sh',
  щ: 'shch',
  ъ: '',
  ы: 'y',
  ь: '',
  э: 'e',
  ю: 'yu',
  я: 'ya',
  ә: 'a',
  ғ: 'g',
  қ: 'k',
  ң: 'n',
  ө: 'o',
  ұ: 'u',
  ү: 'u',
  һ: 'h',
  і: 'i',
}

/** Название латиницей для имени файла: «Сары-шаган» → «sary-shagan»; прочие знаки — дефис. */
export function fileSlug(name: string): string {
  const latin = [...name.toLowerCase()].map((c) => TRANSLIT[c] ?? c).join('')
  return latin.replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '')
}

/** Адрес из базового и части адреса объекта: слэши на стыке не дублируются. */
export function qrUrl(base: string, path: string): string {
  return `${base.trim().replace(/\/+$/, '')}/${path}`
}
