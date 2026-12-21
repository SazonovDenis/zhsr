// Сверка переводов: находит в исходниках тексты интерфейса на русском и сообщает, каких нет в kk.json и en.json,
// а также переводы, текст которых в исходниках больше не встречается.
//
// Текст интерфейса — это:
// - любая строка на русском в одинарных кавычках в .ts и .vue: t('…'), колонки таблиц, значения фильтров, подписи
//   быстрых вариантов и месяцев;
// - атрибуты компонентов с русским текстом без привязки (label="…", placeholder="…", title="…" и другие);
// - label в src/desktop/menu/menu.json;
// - тексты справочников, которые переводятся через t() (translate: 'i18n' в src/shared/dict/dicts.ts) — из
//   фиктивных данных src/api/dict.ts;
// - DATA_KEYS — тексты, которые приходят с сервера в данных и переводятся при показе.
// Остальное в src/api не проверяется: это фиктивные данные (названия станций, маршрутов, фамилии), их не переводят.
// src/shared/locale.ts не проверяется: названия языков написаны каждое на своём языке.
//
// Запуск: npm run i18n:check. Код выхода 1 — есть тексты без перевода.

import { readFileSync, readdirSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'

const root = new URL('..', import.meta.url).pathname
const src = join(root, 'src')
// текст интерфейса — с кириллицей или знаком «№»
const cyr = /[А-Яа-яЁё№]/

// тексты из данных сервера, которые показываются через t(): данные, сообщения об ошибках (errorText), заголовки колонок
// таблиц администрирования (AdminTables.java)
const DATA_KEYS = [
  'Пассажирский',
  'Состав',
  'Бригада',
  'Неверный логин или пароль',
  // сообщения сервера, которых нет первым аргументом ApiException и Msg.of: тексты приходят через переменную, ключ
  // склеен из частей (вид отметки, занятость вагона, имя ограничения БД)
  'Укажите, кто сдал вагоны',
  'Укажите, кто принял вагоны',
  'Рейс отменён',
  'План ответственных после рейса правится до прибытия',
  'ЛНП и ПЭМ меняют ЛНП рейса, в том числе бывший, и планировщик вагонов',
  'Ответственных за вагоны меняют ЛНП рейса и планировщики',
  'Рейс отменяет планировщик вагонов',
  'Маршрут рейса отменяет планировщик вагонов',
  'Бригаду рейса меняют планировщик вагонов и планировщик проводников',
  'Отправление отмечает ЛНП этого рейса',
  'Прибытие отмечает ЛНП этого рейса',
  'Исправляет и отменяет отметку отправления ЛНП этого рейса',
  'Исправляет и отменяет отметку прибытия ЛНП этого рейса',
  'Рейс создаёт и исправляет планировщик вагонов',
  'Отметки отправления нет',
  'Отметки прибытия нет',
  'Сотрудник уже в этом депо',
  'У сотрудника уже эта категория',
  'Действие недоступно в текущем статусе заявки',
  'Берёт в работу только назначенный исполнитель',
  'Берёт в работу сотрудник службы заявки, которому она видна, или мастер депо',
  'Только исполнитель заявки',
  'Принимает работу: вагон в рейсе - ЛНП рейса или проводник вагона, иначе - инструктор поездных бригад или эксплуатационщик депо станции вагона',
  'Откладывает мастер депо станции вагона или исполнитель заявки в работе',
  'Отклоняет сотрудник службы заявки или мастер депо',
  'Отменяет только автор заявки',
  'Исправить примечание может только автор',
  'Удалить фото может только автор',
  'Исправить примечание можно в течение 10 минут после создания',
  'Удалить фото можно в течение 10 минут после создания',
  'Шаблон ответов не найден',
  'Вариант ответа не найден',
  'Шаблон чек-листа не найден',
  'Пункт не найден',
  'Норматив не найден',
  'После отметки отправления были изменения («{change}»: отцепка, прицепка, порядок и нумерация вагонов, передача или смена ответственных) - сначала отмените их',
  'После отметки прибытия были изменения («{change}»: отцепка, прицепка, порядок и нумерация вагонов, передача или смена ответственных) - сначала отмените их',
  'в этот период он занят в рейсе {route} {name} с {from}',
  'в этот период он занят в рейсе {route} {name} с {from} до {to}',
  'в этот период он будет занят в рейсе {route} {name} с {from}',
  'в этот период он будет занят в рейсе {route} {name} с {from} до {to}',
  'Запись с таким значением уже есть ({name})',
  'Ссылка ведёт на несуществующую запись ({name})',
  'Значение не проходит проверку ({name})',
  'Не заполнено обязательное поле ({name})',
  // текст ошибки без ответа сервера: src/api не проверяется
  'Ошибка сервера: {status} {text}',
]

function files(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name)
    if (statSync(path).isDirectory()) return name === 'api' || name === 'i18n' ? [] : files(path)
    if (path.endsWith(join('shared', 'locale.ts'))) return []
    return /\.(ts|vue)$/.test(name) ? [path] : []
  })
}

// блочный комментарий — с начала строки или после пробела: «image/*» в атрибуте accept комментарием не считается
function stripComments(text) {
  return text
    .replace(/(^|\s)\/\*[\s\S]*?\*\//g, '$1')
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/(^|\s)\/\/.*$/gm, '$1')
}

const patterns = [
  /'((?:[^'\\\n]|\\.)*)'/g,
  /(?<![:@\w-])(?:label|placeholder|title|empty|hint|ok-text|date-text|text|keypath)="([^"]+)"/g,
]

const used = new Map()
function add(key, where) {
  if (!cyr.test(key)) return
  if (!used.has(key)) used.set(key, new Set())
  used.get(key).add(where)
}

for (const path of files(src)) {
  const text = stripComments(readFileSync(path, 'utf8'))
  for (const re of patterns) for (const m of text.matchAll(re)) add(m[1], relative(root, path))
}
// справочники с translate: 'i18n' — их тексты в фиктивных данных
const dictDefs = readFileSync(join(src, 'shared/dict/dicts.ts'), 'utf8')
const i18nDicts = [...dictDefs.matchAll(/(\w+): \{ translate: 'i18n'/g)].map((m) => m[1])
const dictData = readFileSync(join(src, 'api/dict.ts'), 'utf8')
for (const name of i18nDicts) {
  const block = dictData.match(new RegExp(`\\n  ${name}: \\[([\\s\\S]*?)\\n  \\]`))?.[1] ?? ''
  for (const m of block.matchAll(/text: '([^']+)'/g)) add(m[1], 'src/api/dict.ts')
}
for (const key of DATA_KEYS) add(key, 'данные сервера')

// сообщения сервера (zhsr-app): первый аргумент ApiException.*(…), Msg.of(…) и withName(…) — строки и их склейки
// «"…" + "…"»; тексты FkMessages и заголовки AdminTables. Часть склейки с переменной (начинается или кончается пробелом) — не ключ: такие
// ключи и тексты, которые приходят в ошибку через переменную, перечислены в DATA_KEYS
const server = join(root, '../zhsr-app/src/main/java')
function javaFiles(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name)
    return statSync(path).isDirectory() ? javaFiles(path) : name.endsWith('.java') ? [path] : []
  })
}
// первый аргумент вызова: до запятой или скобки своего уровня, строки пропускаются целиком
function firstArg(text, from) {
  let depth = 0
  for (let i = from; i < text.length; i++) {
    const c = text[i]
    if (c === '"') {
      for (i++; text[i] !== '"'; i++) if (text[i] === '\\') i++
    } else if ('([{'.includes(c)) depth++
    else if (')]}'.includes(c)) {
      if (depth === 0) return text.slice(from, i)
      depth--
    } else if (c === ',' && depth === 0) return text.slice(from, i)
  }
  return ''
}
const javaString = /"(?:[^"\\]|\\.)*"(?:\s*\+\s*"(?:[^"\\]|\\.)*")*/g
function javaStrings(code) {
  return [...code.matchAll(javaString)]
    .map((m) => [...m[0].matchAll(/"((?:[^"\\]|\\.)*)"/g)].map((p) => p[1].replace(/\\"/g, '"')).join(''))
    .filter((s) => !s.startsWith(' ') && !s.endsWith(' '))
}
for (const path of javaFiles(server)) {
  const text = readFileSync(path, 'utf8')
  const where = relative(root, path)
  // FkMessages — тексты ошибок, AdminTables — заголовки таблиц и колонок администрирования: все строки на русском
  if (path.endsWith('FkMessages.java') || path.endsWith('AdminTables.java'))
    for (const s of javaStrings(text)) add(s, where)
  for (const m of text.matchAll(
    /(?:ApiException\.(?:badRequest|unauthorized|forbidden|notFound|conflict)|Msg\.of|withName)\(/g,
  ))
    for (const s of javaStrings(firstArg(text, m.index + m[0].length))) add(s, where)
}

// пункты меню на любой глубине: label всех вложенных объектов
const menu = JSON.parse(readFileSync(join(src, 'desktop/menu/menu.json'), 'utf8'))
function addLabels(node) {
  if (Array.isArray(node)) node.forEach(addLabels)
  else if (node && typeof node === 'object') {
    if (typeof node.label === 'string') add(node.label, 'src/desktop/menu/menu.json')
    Object.values(node).forEach(addLabels)
  }
}
addLabels(menu)

let missing = 0
for (const lang of ['kk', 'en']) {
  const messages = JSON.parse(readFileSync(join(src, `i18n/${lang}.json`), 'utf8'))
  const absent = [...used.keys()].filter((key) => !(key in messages))
  const unused = Object.keys(messages).filter((key) => !used.has(key))
  missing += absent.length
  if (absent.length) {
    console.log(`\n${lang}.json — нет перевода (${absent.length}):`)
    for (const key of absent) console.log(`  ${JSON.stringify(key)}  ← ${[...used.get(key)].join(', ')}`)
  }
  if (unused.length) {
    console.log(
      `\n${lang}.json — текст не найден в исходниках (${unused.length}), возможно, он изменился или его дают данные:`,
    )
    for (const key of unused) console.log(`  ${JSON.stringify(key)}`)
  }
}
console.log(missing ? `\nНе переведено: ${missing}` : '\nВсе тексты интерфейса переведены')
process.exit(missing ? 1 : 0)
