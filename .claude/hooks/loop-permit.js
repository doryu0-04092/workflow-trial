// まとめて取った許可（作業ごとの許可と、プロジェクトの登録）の、記録と照らし合わせの部品。
// 存在理由: Google Cloud の操作の許可を、作業の前に1回でまとめて取れるようにし、責任者が画面で見た一覧と
// 一字一句同じコマンドだけを、確認の画面なしで通すため。載せてよいものの一覧も、照らし合わせも、ここだけに置く。
//
// 使うもの:
//   gcloud-guard.js   確認の画面を出すと決めたあとに、usePermit で照らし合わせる
//   loop-gate.js      許可か登録を作る前に、readList で一覧を確かめて、確認の画面に出す
//   loop-cli.js       許可、登録、一覧を見る、取り消す、の4つの操作
// この部品が壊れても、ほかの守りと作業を止めないように、どれも、使うときに初めて読み込む。
//
// 2つの種類:
//   permit（作業ごとの許可）        見るだけの操作と、決めた変える操作。回数（10回まで）と期限（24時間）があり、作業の片付け（close）で消える
//   register（プロジェクトの登録）  見るだけの操作だけ。取り消すまで、何回でも使える
//
// 一覧のファイルの形: 次の項目を持つものの、JSON の並び。
//   tool: Bash か PowerShell   command: コマンドの全文   note: 何をする操作か（1行）   uses: 回数（permit だけ）
//     command の初めの語は、gcloud だけ（gcloud.cmd と gcloud.ps1 は断る）。PowerShell では、引用符と「,」の書き方にも決まりがある（POWERSHELL_WORD）
//   files: 結果をプログラムに渡す形のときだけ。スクリプトと、それが読むファイルの { "file": 絶対パス, "hash": 指紋（SHA-256） } の並び。
//     指紋も一覧に書くのは、責任者が画面を見ている間に中身を変えられても、変えたものを許可しないため
//
// 置き場所: agent-loop/permits/（loop-store.js の permitRoot）
//   now/index.txt                       記録の一覧（形は loop-store.js の初めのコメントのとおり）
//   now/permit/<番号>.json、now/register/<番号>.json   1回の画面で許可した、{ work: 作業の名前, at: 作った時刻, items: 上の一覧 }
//   now/revokes/                        取り消した印。{ work } か { item }。その印より前に書いたものに効く
//   now/uses/<番号>-<何件目>-<何回目>   使った印（空のファイル）。形を変えるときは、loop-snapshot.js の isNewUse も直す
//   old/                                すべて取り消したときに、それまでの now/ を残す場所。判定には使わない
//
// この部品は、コマンドもスクリプトも動かさない。スクリプトの中身は、決めた言葉があるかを見るだけで、
// わざと書き方を変えて言葉を隠す形までは防がない（スクリプトの全文は、許可の前に責任者が見る）。

'use strict';

const path = require('path');
const fs = require('fs');
const { everySegment } = require('./command-calls.js');
const { hasWindowsSpecialForm } = require('./guard-paths.js');
const { INDEX, fingerprint, randomName, permitRoot, addRecord, loadBook } = require('./loop-store.js');

// 回数と時間（ミリ秒）の上限（責任者の決定。使ってみて見直す）。
const MAX_USES = 10;
const TIME_LIMIT = 24 * 60 * 60 * 1000;

// ---------------------------------------------------------------
// 載せてよい操作と指定（根拠: https://docs.cloud.google.com/sdk/gcloud/reference ）
// ---------------------------------------------------------------
// ここにない操作と指定は、すべて断る。足すのは守りを弱める変更なので、責任者に聞いてから行う。
// gcloud が指定の名前の略し方を受け付けるかは資料にないので、書いたとおりの名前だけを載せる。

// 指定の値の形。値を取らない指定は null。
const NAME = /^[a-z0-9][a-z0-9._-]*$/i;
const COUNT = /^\d+$/;
const TIME = /^\d[\dsmhdw]*$/;
const SIZE = /^\d+(?:\.\d+)?[KMGT]?i?$/;
const CPU = /^\d+(?:\.\d+)?m?$/;
// 中身を番号で固定したイメージだけ。タグ（:latest など）は、あとから別の中身を指せるので断る。
const IMAGE = /^[a-z0-9][a-z0-9._/-]*@sha256:[0-9a-f]{64}$/;
// 版の名前=割合。版の名前は小文字だけなので、いちばん新しい版を指す LATEST は当たらない。小文字の latest も断る。
const REVISIONS = /^(?!latest=|.*,latest=)[a-z][a-z0-9-]*=\d{1,3}(?:,[a-z][a-z0-9-]*=\d{1,3})*$/;
// 結果の見せ方。pager は、結果を別のプログラム（ページャー）に渡す属性なので断る。
const FORMAT = /^(?!-)(?!.*pager)[ -~]+$/i;

const REGION = { '--region': NAME };
const LOCATION = { '--location': NAME };
const READ_FLAGS = { '--project': NAME, '--format': FORMAT };
const CHANGE_FLAGS = { ...READ_FLAGS, '--quiet': null, '-q': null };
const SERVICE_FLAGS = {
  ...CHANGE_FLAGS, ...REGION, '--image': IMAGE,
  '--min': COUNT, '--max': COUNT, '--min-instances': COUNT, '--max-instances': COUNT, '--scaling': /^(?:auto|\d+)$/,
  '--memory': SIZE, '--cpu': CPU, '--cpu-throttling': null, '--no-cpu-throttling': null, '--timeout': TIME, '--concurrency': COUNT,
};

// steps: グループと動詞の並び。flags: 使ってよい指定。needs: なければ断る指定。
// 位置引数（ものの名前）は、どの操作でも1個。logging read だけは、絞り込みの文で、0個か1個。
const OPERATIONS = [
  // 見るだけの操作（許可にも登録にも載せられる）
  ...['run services describe', 'run jobs describe', 'run jobs executions describe', 'run revisions describe', 'builds describe']
    .map((steps) => ({ steps, isRead: true, flags: { ...READ_FLAGS, ...REGION } })),
  { steps: 'scheduler jobs describe', isRead: true, flags: { ...READ_FLAGS, ...LOCATION } },
  { steps: 'logging read', isRead: true, isFilter: true, flags: { ...READ_FLAGS, '--freshness': TIME, '--limit': COUNT } },
  // 変える操作（作業ごとの許可だけ）
  { steps: 'run deploy', flags: SERVICE_FLAGS, needs: ['--image'] }, // --image がないと、手元のファイルを送って組み立てる形になる
  { steps: 'run services update', flags: SERVICE_FLAGS },
  { steps: 'run services update-traffic', flags: { ...CHANGE_FLAGS, ...REGION, '--to-revisions': REVISIONS } },
  // --wait と --execute-now は、更新のあとにそのまま実行するので、載せない。
  {
    steps: 'run jobs update',
    flags: {
      ...CHANGE_FLAGS, ...REGION, '--image': IMAGE, '--memory': SIZE, '--cpu': CPU,
      '--task-timeout': TIME, '--tasks': COUNT, '--parallelism': COUNT, '--max-retries': COUNT,
    },
  },
  { steps: 'run jobs execute', flags: { ...CHANGE_FLAGS, ...REGION, '--wait': null, '--task-timeout': TIME, '--tasks': COUNT } },
  ...['scheduler jobs run', 'scheduler jobs pause', 'scheduler jobs resume']
    .map((steps) => ({ steps, flags: { ...CHANGE_FLAGS, ...LOCATION } })),
  { steps: 'artifacts repositories create', flags: { ...CHANGE_FLAGS, ...LOCATION, '--repository-format': /^[a-z]+$/ } },
].map((one) => ({ isRead: false, isFilter: false, needs: [], ...one, steps: one.steps.split(' ') }));

// ---------------------------------------------------------------
// コマンドの形
// ---------------------------------------------------------------

// 1つの語。引用符の外は、どちらのシェルでも特別な意味を持たない文字だけ（@ は、イメージの番号の @sha256: だけ）。
//   引用符の中は、半角の見える文字から、置き換え（$ と `）、\、cmd が読み替える記号（& | ^ %）を除いたもの。
//   < と > は、記録の絞り込みの文（severity>=ERROR など）に要るので、引用符の中だけで認める。
//   半角だけにするのは、PowerShell が、全角に見える引用符（’ など）でも文字列を終わらせるため。
//   String.raw は、\ を書いたとおりに残す書き方。\x60 は ` の番号。(?!…) は「次の1文字が…でない」の意味。
const WORD = String.raw`(?:[A-Za-z0-9\-=,./_:+]|@sha256:|'(?:(?!['$\x60\\&|^%])[ -~])*'|"(?:(?!["$\x60\\&|^%])[ -~])*")+`;

// PowerShell で打つときの、1つの語。上の WORD に当たる形のうち、書いた語と gcloud に渡る語が必ず同じになるものだけを認める。
//   引用符のない語: 英字か _ か / で始まる語、-- と英字で始まる指定、-q のような1文字の指定、9桁までの整数。次の形は、渡る語が変わるので認めない。
//     , を含む語（, が空白に変わる）、@ で始まる語（消える）、数字で始まるほかの語（1d や 1e5 は、数として読まれて、別の文字になりうる）
//   引用符で囲む語: 語の全体か、--名前= の後ろの値の全体を、1組の引用符で囲む形だけ。次の形は、渡る語が変わるので認めない。
//     閉じる引用符のすぐ後ろに続きがある形（'json'--log-http は、2つの語に分かれる）、空の値（消える）、値の中の "（別の語に分かれることがある）
const POWERSHELL_QUOTED = String.raw`(?:'(?:(?!['"$\x60\\&|^%])[ -~])+'|"(?:(?!["$\x60\\&|^%])[ -~])+")`;
const POWERSHELL_WORD = String.raw`(?:(?:--)?[A-Za-z_/](?:[A-Za-z0-9\-=./_:+]|@sha256:)*|-[A-Za-z]|0|[1-9]\d{0,8}|(?:--[A-Za-z][A-Za-z0-9-]*=)?${POWERSHELL_QUOTED})`;

// 1つの gcloud の呼び出しか、その結果を1つの node に渡す形。word は、1つの語の形。
//   gcloud.cmd と gcloud.ps1 を認めないのは、cmd が、値の中の < と > を書き出しなどの記号として読むことがあるため。
const commandForm = (word) => new RegExp(String.raw`^gcloud(?: +${word})+(?: \| node(?: +${word})+)?$`);
const COMMAND_FORM = commandForm(WORD);
const POWERSHELL_FORM = commandForm(POWERSHELL_WORD);
const FORM_REASON = '載せてよいコマンドの形ではありません（1つの gcloud の呼び出しだけ。初めの語は、拡張子も場所も付けない gcloud だけ。前に付けた環境変数、つなぎ、書き出し、置き換え、変数、改行は使えません）';
const POWERSHELL_REASON = 'PowerShell で載せてよい語の形ではありません（書いた語と、渡る語が変わることがあるため）。引用符は、語の全体か、--名前= の後ろの値の全体を、1組で囲む形だけです。'
  + '「,」を含む値と、数字で始まる値（9桁までの整数を除く）は、引用符で囲んでください。空の値と、中に " のある値は、使えません（" が要るときは、Bash の道具で打つ形にしてください）';
const REDIRECT_REASON = 'PowerShell では、< か > のある値には、空白を入れてください（空白がないと、ファイルへの書き出しになることがあるため）。例: \'severity >= ERROR\'';

// コマンドを載せてよいかを調べて、だめな理由を並びで返す。空なら、載せてよい。
function commandProblems({ tool, command, files }, kind) {
  if (typeof command !== 'string' || !COMMAND_FORM.test(command)) return [FORM_REASON];
  if (tool === 'PowerShell' && !POWERSHELL_FORM.test(command)) return [POWERSHELL_REASON];
  const segments = [...everySegment(command, tool === 'PowerShell' ? 'powershell' : 'bash')];
  const [cloud, program, ...more] = segments;
  if (more.length > 0 || segments.some(({ targets, sources }) => targets.length + sources.length > 0)) return [FORM_REASON];
  // PowerShell は、空白のない語を、引用符を付けずに外のプログラムに渡す。gcloud が gcloud.cmd に決まる環境では、
  //   cmd が、その中の > を書き出しの記号として読む。空白のある語は、引用符が付いて渡るので、書き出しにならない。
  if (tool === 'PowerShell' && segments.some(({ words }) => words.some((word) => /[<>]/.test(word) && !word.includes(' ')))) return [REDIRECT_REASON];

  const operation = OPERATIONS.find(({ steps }) => steps.every((step, i) => cloud.words[i + 1] === step));
  if (operation === undefined) return ['載せてよい操作の一覧にない操作です（確認なしで通る操作は、載せなくても使えます）'];
  const problems = flagProblems(cloud.words.slice(operation.steps.length + 1), operation);
  if (kind === 'register' && !operation.isRead) problems.push('登録できるのは、見るだけの操作だけです');
  if (program === undefined) {
    if (files !== undefined) problems.push('files は、結果をプログラムに渡す形のときだけ書けます');
    return problems;
  }
  if (kind === 'register') return [...problems, '結果をプログラムに渡す形は、登録できません（作業ごとの許可だけ）'];
  if (!operation.isRead) problems.push('結果をプログラムに渡せるのは、見るだけの操作だけです');
  return [...problems, ...programProblems(program.words.slice(1), files)];
}

// 操作の後ろの語（指定と位置引数）を調べる。
function flagProblems(words, { flags, needs, isRead, isFilter }) {
  const problems = [];
  const names = new Set();
  const targets = [];
  let isKnown = true; // すべて一覧にある指定か
  for (let i = 0; i < words.length; i++) {
    const word = words[i];
    if (!word.startsWith('-')) {
      targets.push(word);
      continue;
    }
    const eq = word.indexOf('=');
    const name = eq < 0 ? word : word.slice(0, eq);
    if (!Object.hasOwn(flags, name)) {
      problems.push('この操作に載せてよい指定の一覧にない指定です: ' + name);
      isKnown = false;
      continue;
    }
    if (names.has(name)) problems.push('同じ指定が2つあります: ' + name);
    names.add(name);
    if (flags[name] === null) {
      if (eq >= 0) problems.push('値を付けられない指定です: ' + name);
      continue;
    }
    const value = eq < 0 ? words[++i] : word.slice(eq + 1);
    if (value === undefined || !flags[name].test(value)) problems.push('指定の値が、載せてよい形ではありません: ' + name);
  }
  for (const name of [...(isRead ? [] : ['--project']), ...needs]) if (!names.has(name)) problems.push('この操作に必ず要る指定がありません: ' + name);
  // 一覧にない指定は、次の語が値かどうか分からないので、位置引数の数は数えない。
  if (isKnown && (targets.length > 1 || (targets.length === 0 && !isFilter))) problems.push('ものの名前は、1個だけ書いてください');
  if (isKnown && !isFilter && targets.some((target) => !NAME.test(target))) problems.push('ものの名前の形が違います');
  return problems;
}

// ---------------------------------------------------------------
// 結果をプログラムに渡す形
// ---------------------------------------------------------------

const ALLOWED_REQUIRE = /\brequire\s*\(\s*(['"])(?:fs|path)\1\s*\)/g;
// スクリプトにあれば断る言葉。注釈や文字列の中にあるだけでも断る（止める側に倒す）。
//   (?<![\w$]) と (?![\w$]) は、「前と後ろに、名前の続きの文字がない」の意味。
const FORBIDDEN_WORDS = new RegExp('(?<![\\w$])(?:' + [
  // ほかの部品の読み込み、文字をプログラムとして動かすもの、別のプログラムの起動
  'require', 'import', 'module', 'eval', 'Function', 'constructor', 'Worker', 'WebAssembly', 'child_process',
  'global', 'globalThis', 'binding', '_linkedBinding', 'dlopen', 'getBuiltinModule', 'kill', 'execve',
  // 通信
  'fetch', 'WebSocket', 'WebSocketStream', 'EventSource', 'XMLHttpRequest', 'navigator',
  // fs の、書く操作と消す操作（Sync の付く名前も）。open は、書くために開けるので入れる
  '(?:(?:append|copy|write)File|createWriteStream|writev|writeSync|rm|rmdir|unlink|rename|cp|mkdir|mkdtemp|mkdtempDisposable'
    + '|f?truncate|symlink|link|[fl]?chmod|[fl]?chown|[fl]?utimes|open)(?:Sync)?',
  'fs\\s*\\.\\s*write',
  // ファイルに書く部品（作るだけで、書くためにファイルを開く）と、process の、ファイルに書く操作
  'WriteStream', 'FileWriteStream', 'Utf8Stream', 'writeReport',
].join('|') + ')(?![\\w$])', 'g');

// スクリプトの中身を調べる。
function scriptProblems(text) {
  const found = new Set([...text.replace(ALLOWED_REQUIRE, ' ').matchAll(FORBIDDEN_WORDS)].map(([word]) => word));
  if (/\\u/.test(text)) found.add('\\u'); // 文字の番号で名前を書く形。上の言葉を見落とすため
  return [...found].map((word) => 'スクリプトに、使えない言葉があります: ' + word + '（読み込めるのは fs と path だけで、書く操作と通信はできません）');
}

// ファイルの中身。ふつうのファイルとして読めなければ null。
function readFile(file) {
  try {
    return fs.statSync(file).isFile() ? fs.readFileSync(file) : null;
  } catch (e) {
    return null;
  }
}

// 書かれたままで、どのシェルでも同じ場所を指す絶対パスか（Windows では C:/… の形だけ）。
function isPlainPath(file) {
  return process.platform === 'win32' ? /^[A-Za-z]:\/[^/]/.test(file) && !hasWindowsSpecialForm(file) : file.startsWith('/');
}

// node の後ろの語（スクリプトと、それが読むファイル）と、中身を固定するファイルの一覧（files）を調べる。
function programProblems(places, files) {
  const isEntry = (one) => one !== null && typeof one === 'object' && typeof one.file === 'string' && /^[0-9a-f]{64}$/.test(one.hash);
  if (!Array.isArray(files) || !files.every(isEntry)) {
    return ['files に、スクリプトと、それが読むファイルを、{ "file": 絶対パス, "hash": 指紋（SHA-256。小文字） } の並びで書いてください'];
  }
  const problems = [];
  for (const place of places) {
    if (place.startsWith('-')) problems.push('node の指定は使えません: ' + place);
    else if (!files.some(({ file }) => file === place)) problems.push('files の一覧にない引数です: ' + place);
  }
  const [script] = places;
  if (!/\.c?js$/.test(script)) problems.push('node の次の語は、スクリプト（.js か .cjs）にしてください');
  for (const { file, hash } of files) {
    const raw = isPlainPath(file) ? readFile(file) : null;
    if (raw === null) problems.push('ファイルを、絶対パス（Windows では C:/… の形）で読めません: ' + file);
    else if (fingerprint(raw) !== hash) problems.push('ファイルの中身が、一覧の指紋と違います: ' + file);
    else if (file === script) problems.push(...scriptProblems(raw.toString('utf8')));
  }
  return problems;
}

// ---------------------------------------------------------------
// 一覧の1件と、一覧の全体
// ---------------------------------------------------------------

const ITEM_NAMES = ['tool', 'command', 'note', 'uses', 'files'];

// 画面に出したときに、別の行や別の文に見せかけられない、1行の文か。
//   \p{Cc}、\p{Cf} は、見えない制御の文字と、文字の向きを変えるなどの書式の文字。\p{Zl}、\p{Zp} は、行と段落の区切りの文字。
function isLine(text) {
  return typeof text === 'string' && text.trim() !== '' && !/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]/u.test(text);
}

// 1件を載せてよいかを調べて、だめな理由を並びで返す。作るときと、照らし合わせるときの両方で使う
// （記録に直接入れられたものや、あとで一覧から外した操作も、通さないため）。
function problemsOf(item, kind) {
  if (item === null || typeof item !== 'object') return ['1件の形が違います'];
  const problems = Object.keys(item).filter((name) => !ITEM_NAMES.includes(name)).map((name) => '知らない項目があります: ' + JSON.stringify(name));
  if (!['Bash', 'PowerShell'].includes(item.tool)) problems.push('tool（道具）は、Bash か PowerShell です');
  if (!isLine(item.note)) problems.push('note（何をする操作か）を、1行で書いてください');
  if (kind === 'register') {
    if (item.uses !== undefined) problems.push('登録には、uses（回数）を書けません');
  } else if (!Number.isInteger(item.uses) || item.uses < 1 || item.uses > MAX_USES) {
    problems.push('uses（回数）は、1〜' + MAX_USES + 'の整数です');
  }
  return [...problems, ...commandProblems(item, kind)];
}

// 作業の名前。Issue の番号か、英字を含む、半角の英数字とハイフンの短い名前（088 のような、番号と紛らわしいものは断る）。
const WORK_NAME = /^(?:[1-9]\d{0,8}|(?=[\d-]*[A-Za-z])[A-Za-z0-9][A-Za-z0-9-]{0,39})$/;

// 一覧のファイルを読んで、全部を載せてよいかを調べる。戻り値は { items, problems: だめな理由の並び }。
//   1つでも理由があれば、呼ぶ側が一覧の全体を断る。file は絶対パス、hash は、コマンドの引数に書かれた一覧のファイルの指紋。
function readList(kind, { work, file, hash }) {
  const refuse = (reason) => ({ items: [], problems: [reason] });
  if (kind === 'permit' && !WORK_NAME.test(work || '')) return refuse('作業の名前は、Issue の番号か、英字を含む半角の英数字とハイフンの短い名前（40文字まで）にしてください');
  if (!/^[0-9a-f]{64}$/.test(hash || '')) return refuse('引数の終わりに、一覧のファイルの指紋（SHA-256。小文字で64文字）を付けてください');
  const raw = readFile(file);
  if (raw === null) return refuse('一覧のファイルを読めません');
  // 確かめた中身と、使う中身が別にならないように、1回だけ読んだものを両方に使う。
  if (fingerprint(raw) !== hash) return refuse('一覧のファイルの中身が、引数の指紋と違います');
  let items = null;
  let current;
  try {
    items = JSON.parse(raw.toString('utf8'));
  } catch (e) {
    // 下で、形が違うものとして断る。
  }
  if (!Array.isArray(items) || items.length === 0) return refuse('一覧のファイルが、1件以上の JSON の並びではありません');
  try {
    current = currentItems();
  } catch (e) {
    return refuse(e.message + '。すべて取り消す（revoke all）と、空から作り直せます');
  }
  const problems = items.flatMap((item, n) => {
    const found = problemsOf(item, kind);
    const isSame = (other) => other !== null && typeof other === 'object' && other.tool === item.tool && other.command === item.command;
    if (found.length === 0 && items.slice(0, n).some(isSame)) found.push('同じコマンドが、一覧に2件あります');
    if (found.length === 0 && current.some((one) => one.kind === kind && one.isUsable && isSame(one.item))) found.push('同じコマンドの、まだ使える許可か登録があります');
    return found.map((reason) => (n + 1) + '件目: ' + reason);
  });
  return { items, problems };
}

// 1件を、画面に出す文にする。
function itemText({ tool, command, uses, note, files = [] }) {
  return ['[' + tool + '] ' + (uses === undefined ? '' : uses + '回まで: ') + command, '   何をするか: ' + note,
    ...files.map(({ file, hash }) => '   中身を固定するファイル: ' + file + '（指紋 ' + hash + '）')].join('\n');
}

// ---------------------------------------------------------------
// 記録
// ---------------------------------------------------------------

// 今の許可と登録の置き場所。
function permitDir() {
  return path.join(permitRoot(), 'now');
}

// 作った時刻（at）から見て、now が期限の中か。期限ちょうどは、切れたものとする。時刻を読めないときと、作る前の時刻のときも、中とみなさない。
function isInTime(at, now) {
  const age = now - Date.parse(at);
  return age >= 0 && age < TIME_LIMIT;
}

// 取り消していない許可と登録を、1件ずつにして返す。記録が壊れていれば、例外を投げる。
//   ref: その1件の番号。left: 残りの回数。until: 期限（登録では、left と until は意味を持たない）。isUsable: 期限と回数が残っているか。
function currentItems(now = Date.now()) {
  const dir = permitDir();
  if (!fs.existsSync(dir)) return [];
  const records = loadBook(dir, '許可');
  const revokes = records.filter(({ name }) => name.startsWith('revokes/'));
  const uses = path.join(dir, 'uses');
  const marks = fs.existsSync(uses) ? fs.readdirSync(uses) : [];
  return records.flatMap(({ name, pos, data }) => {
    const found = /^(permit|register)\/([0-9a-f]{16})\.json$/.exec(name);
    if (found === null) return [];
    const [, kind, id] = found;
    return data.items.map((item, n) => {
      const ref = id + '-' + (n + 1);
      const left = item.uses - marks.filter((mark) => mark.startsWith(ref + '-')).length;
      return {
        kind, ref, item, left, work: data.work, until: Date.parse(data.at) + TIME_LIMIT,
        isUsable: kind === 'register' || (isInTime(data.at, now) && left > 0),
      };
    }).filter((one) => !revokes.some((r) => r.pos > pos && isTarget(one, r.data)));
  });
}

// 取り消す相手（{ work: 作業の名前 } か { item: 登録の番号 }）に、この1件が当たるか。
function isTarget({ kind, ref, work }, target) {
  return kind === 'permit' ? target.work !== undefined && work === target.work : ref === target.item;
}

// 許可か登録を1つ書く。確かめ（readList）は、呼ぶ側が済ませておく。
function addPermit(kind, items, work) {
  const dir = permitDir();
  // 一覧を先に用意する（書いている途中で落ちたときに、「一覧がなくなった」と取り違えないため）。空の文字を足すだけなので、もうある一覧は変わらない。
  fs.mkdirSync(dir, { recursive: true });
  fs.appendFileSync(path.join(dir, INDEX), '');
  addRecord(dir, kind + '/' + randomName() + '.json', { work, at: new Date().toISOString(), items });
}

// 許可か登録を取り消して、取り消した件数を返す。target は isTarget と同じ形。
function revoke(target) {
  const count = currentItems().filter((one) => isTarget(one, target)).length;
  if (count > 0) addRecord(permitDir(), 'revokes/' + randomName() + '.json', target);
  return count;
}

// 許可と登録を、すべて取り消す。記録を読まずに置き場所ごと移すので、壊れていても動く。取り消すものがあったかを返す。
function revokeAll() {
  if (!fs.existsSync(permitDir())) return false;
  const place = path.join(permitRoot(), 'old', randomName());
  fs.mkdirSync(path.dirname(place), { recursive: true });
  fs.renameSync(permitDir(), place);
  return true;
}

// ---------------------------------------------------------------
// 照らし合わせ
// ---------------------------------------------------------------

// 使った印を1つ置く。置けたら true。もう全部の回数を使っていたら false。
//   flag: 'wx' は、同じ名前のファイルがもうあれば失敗する書き方。同時に来ても、1つの印を置けるのは1つだけになる。
function takeUse({ ref, item }) {
  const dir = path.join(permitDir(), 'uses');
  fs.mkdirSync(dir, { recursive: true });
  for (let n = 1; n <= item.uses; n++) {
    try {
      fs.writeFileSync(path.join(dir, ref + '-' + n), '', { flag: 'wx' });
      return true;
    } catch (e) {
      if (e.code !== 'EEXIST') throw e;
    }
  }
  return false;
}

// 道具とコマンドの全文が同じ、今使える許可か登録があるか。許可なら、1回分を使う。
//   ここで異常が起きたら例外を投げ、呼ぶ側が確認の画面を出す。
function usePermit(tool, command) {
  const found = currentItems().filter(({ kind, item, isUsable }) => (
    isUsable && item.tool === tool && item.command === command && problemsOf(item, kind).length === 0));
  // 登録があれば、許可の回数は使わない。
  return found.some(({ kind }) => kind === 'register') || found.some(takeUse);
}

module.exports = { TIME_LIMIT, isInTime, problemsOf, readList, itemText, permitDir, currentItems, addPermit, revoke, revokeAll, usePermit };
