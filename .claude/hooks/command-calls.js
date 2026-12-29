// コマンドの文面を分けて、その中の道具の呼び出しを探す、共通の部品。
// 存在理由: 守りの hook が、区切り、引用符、前に付く言葉、シェルに渡す文字列、置き換えて実行されるところを、
// 同じ読み方で扱うため。1か所にまとめると、直し漏れで守りに差ができない。
// ここは見分けるだけで、コマンドを実行しない。止めるかどうかは、呼ぶ側の hook が決める。
//
// 読み方は、shell の値で2つに分かれる。
//   null（渡さない）: クラウドの道具（gcloud-detect.js）の読み方。前からの判定を変えないため、前の読み方のまま。
//   'bash' か 'powershell': Git と gh の読み方。後ろの指定（--force など）を読み落とすと判定が変わるので、
//     エスケープの文字、注釈、書き出し（>）、引用符の外の置き換えも読む。
//
// この守りは、工程の最低限の守りと、うっかりの事故を防ぐためのものである。
// 変数に名前を入れる、node などの中から呼ぶ、といった、わざと書き方を変える形は対象にしない。

'use strict';

// 前に置くと、後ろの語を別のコマンドとして動かすもの。後ろのどの語が道具でも、呼び出しとみなす。
const WRAPPERS = new Set([
  'env', 'xargs', 'sudo', 'nohup', 'timeout', 'nice', 'stdbuf', 'setsid', 'winpty', 'watch',
  'command', 'exec', 'builtin', 'call', 'start', 'start-process', 'saps', 'source', '.',
]);

// 文字列をコマンドとして受け取れるもの。引数の文字列の中も、コマンドとして調べる。
const SHELLS = new Set([
  'bash', 'sh', 'zsh', 'dash', 'ksh', 'cmd', 'powershell', 'pwsh', 'wsl', 'eval', 'iex', 'invoke-expression',
]);

// 上のシェルのうち、渡した文字列の読み方が決まっているもの。ここにないもの（eval）は、外側と同じ読み方にする。
// cmd は、\ をエスケープの文字にしない点が同じなので、powershell の読み方に入れる。
const SHELL_KINDS = new Map([
  ...['bash', 'sh', 'zsh', 'dash', 'ksh', 'wsl'].map((name) => [name, 'bash']),
  ...['cmd', 'powershell', 'pwsh', 'iex', 'invoke-expression'].map((name) => [name, 'powershell']),
]);

// コマンドの前に置けて、次の語がコマンドになる語。
const KEYWORDS = new Set(['if', 'then', 'else', 'elif', 'do', 'while', 'until', '!', 'time', '--']);

// 受け取った文字を、命令として動かさないと分かっている命令。
// echo などの結果をパイプ（|）で渡す先が、これだけなら、渡した文字は文章のまま扱う。
const TEXT_FILTERS = new Set([
  'cat', 'tee', 'grep', 'rg', 'head', 'tail', 'wc', 'sort', 'uniq', 'cut', 'tr', 'diff',
]);

// 引用符の中を文章とみなす命令（役の操作の広い見方で使う）。
const PRINTERS = new Set(['echo', 'printf']);
const SEARCHERS = new Set(['grep', 'rg']);

// 入れ子をたどる深さの上限。超えたら、安全な側（呼び出しがある）とみなす。
const MAX_DEPTH = 10;

// 入れ子が深すぎて読めなかったことを表す、呼び出しの代わりの印（tool が null）。
const UNREADABLE = { tool: null, args: [] };

// パスや拡張子を取り除いた、道具の名前を返す（C:\...\gcloud.cmd は gcloud）。
// 正規表現の [\\/] は「\ か /」の意味。
function baseName(word) {
  return word.split(/[\\/]/).pop().toLowerCase().replace(/\.(cmd|ps1|exe|bat)$/, '');
}

// text の i 文字目から始まる部分が pattern に当たれば、その部分を返す。当たらなければ空の文字列。
// pattern には、決めた位置からだけ調べる指定（y）を付けておく。
function matchAt(pattern, text, i) {
  pattern.lastIndex = i;
  const m = pattern.exec(text);
  return m === null ? '' : m[0];
}

// ---------------------------------------------------------------
// 文面を分ける
// ---------------------------------------------------------------

// ヒアドキュメント（<<EOF）の始まり。前の読み方では、引用符つき（<<'EOF'）だけを見る。
// (?<quote>…) は、当たった部分に名前を付ける書き方。\k<quote> は、その部分と同じ文字。
// (?<!<) と (?!<) は、<<<（文字列を1つ渡す別の書き方）に当てないための「前後が < でない」の意味。
const QUOTED_HEREDOC = /<<-?\s*(?<quote>['"])(?<name>[A-Za-z_]\w*)\k<quote>/;
const ANY_HEREDOC = /(?<!<)<<(?!<)-?\s*(?<quote>['"\\]?)(?<name>[A-Za-z_]\w*)/;

// ヒアドキュメントの本文を、コマンドの文面から取り出す。戻り値は { text: 残りの文面, bodies: 本文の一覧 }。
//   引用符つきの本文は、ただの文章である（コミットの文面に道具の名前があるだけで、呼び出しとみなさないため）。
//   本文の扱いは、quoted（引用符つきか）と toShell（本文をシェルに読ませる行か）を見て、呼ぶ側が決める。
//   前の読み方（shell が null）では、文章だと分かる本文だけを取り出し、ほかは文面に残す。
//   PowerShell にはヒアドキュメントがないので、代わりの書き方（@' … '@）を、1つの引用符の文字列に直す。
function takeHeredocs(command, shell) {
  if (shell === 'powershell') {
    const text = command.replace(/@(['"])[ \t]*\r?\n([\s\S]*?)\r?\n\1@/g,
      (_, quote, body) => quote + body.split(quote).join('') + quote);
    return { text, bodies: [] };
  }
  const lines = command.split('\n');
  const kept = [];
  const bodies = [];
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    kept.push(line);
    const found = (shell === null ? QUOTED_HEREDOC : ANY_HEREDOC).exec(line);
    if (!found) continue;
    const toShell = shell === null
      ? /\b(bash|sh|zsh|pwsh|powershell|cmd|source)\b/i.test(line)
      : splitSegments(line, shell).segments.some(({ words }) => (
        words.some((w) => SHELLS.has(baseName(w)) || w === 'source')));
    if (shell === null && toShell) continue;
    // 終わりの行が見つかるときだけ、そこまでを取り出す。
    const end = lines.findIndex((other, j) => j > i && other.trim() === found.groups.name);
    if (end < 0) continue;
    bodies.push({
      text: lines.slice(i + 1, end).join('\n'), quoted: found.groups.quote !== '', toShell, line, at: found.index,
    });
    i = end;
  }
  return { text: kept.join('\n'), bodies };
}

// 始まりのかっこの次（from）から、対になる ) の位置を、かっこの深さを数えて探す。なければ文面の長さを返す。
//   細かい読み方では、引用符の中とエスケープした ) を数えない。
function closingParen(command, from, shell) {
  const escape = shell === 'powershell' ? '`' : '\\';
  let depth = 1;
  let quote = null;
  for (let j = from; j < command.length; j++) {
    const c = command[j];
    if (shell !== null) {
      if (quote === "'") {
        if (c === "'") quote = null;
        continue;
      }
      if (c === escape) {
        j++;
        continue;
      }
      if (quote === '"') {
        if (c === '"') quote = null;
        else if (c === '$' && command[j + 1] === '(') j = closingParen(command, j + 2, shell);
        continue;
      }
      if (c === '"' || c === "'") {
        quote = c;
        continue;
      }
    }
    if (c === '(') depth++;
    if (c === ')' && --depth === 0) return j;
  }
  return command.length;
}

// 引用符を無視して、区切りと空白だけで分ける。引用符の中も、引用符が閉じていない文面も、見落とさずに調べるために使う。
function looseSegments(text) {
  return text.replace(/\\\r?\n/g, ' ').replace(/["']/g, '').split(/[;&|\n\r()`]+/)
    .map((part) => part.split(/\s+/).filter((w) => w !== ''))
    .filter((words) => words.length > 0);
}

// 書き出し（> など）の記号と、1つの語として読む波かっこ（${x}、{}、{a,b}、stash@{0} の {0}）。
const REDIRECT = /&>>?|>>|>\||>&|>/y;
const BRACES = /\$\{[^}]*\}|\{[^\s{}]*\}/y;

// コマンドの文面を、区切り（; & | 改行 ( ) { } `）で「区間」に分ける。
// 引用符の中では分けない。ただし、二重引用符の中の $(…) と `…` は実行されるので、
// その中身を subs（あとで調べる文字列の一覧）に入れる。
// 戻り値は { segments, subs, broken }。broken は、引用符かかっこが閉じていないこと（細かい読み方だけ）。
// 区間は、次の形。
//   words: 語の並び
//   spans: それぞれの語が、文面のどこにあるか（[始まり, 終わり]）
//   targets: 書き出し先（> の後ろの語）。細かい読み方では、words に混ぜない
//   piped: 前の命令の結果を、パイプ（|）で受け取る区間か
function splitSegments(command, shell = null) {
  const detail = shell !== null;
  const powershell = shell === 'powershell';
  const escape = powershell ? '`' : '\\';
  const segments = [];
  const subs = [];
  let words = [];
  let spans = [];
  let targets = [];
  let word = null; // 読んでいる途中の語。語の途中でなければ null。
  let start = 0; // その語の始まりの位置。
  let quote = null; // いま中にいる引用符。外なら null。"$'" は、Bash の $'…'。
  let piped = false;
  let toFile = false; // 次の語が、書き出し先か。
  let broken = false;

  const add = (text, at) => {
    if (word === null) {
      word = '';
      start = at;
    }
    word += text;
  };
  const endWord = (at) => {
    if (word === null) return;
    if (toFile) {
      targets.push(word);
    } else {
      words.push(word);
      spans.push([start, at]);
    }
    toFile = false;
    word = null;
  };
  const endSegment = (at) => {
    endWord(at);
    toFile = false;
    if (words.length > 0 || targets.length > 0) {
      segments.push({ words, spans, targets, piped });
      piped = false;
    }
    words = [];
    spans = [];
    targets = [];
  };
  // 置き換えて実行されるところの中身を subs に入れ、その終わりの位置を返す。
  const takeParen = (from) => {
    const end = closingParen(command, from, shell);
    subs.push(command.slice(from, end));
    if (end >= command.length) broken = true;
    return Math.min(end, command.length - 1);
  };
  const takeBacktick = (i) => {
    const end = command.indexOf('`', i + 1);
    if (end < 0) {
      broken = true;
      return i;
    }
    subs.push(command.slice(i + 1, end));
    return end;
  };

  // 細かい読み方だけで見る、引用符の外の書き方。読んだところの終わりの位置を返す。当たらなければ -1。
  const readDetail = (i) => {
    const c = command[i];
    const next = command[i + 1];
    if (c === escape && next !== undefined) {
      // 行の終わりのエスケープは、次の行に続く印。
      const newline = matchAt(/\r?\n/y, command, i + 1);
      if (newline !== '') {
        if (powershell) endWord(i);
        return i + newline.length;
      }
      // Bash の \ は、特別な文字の前だけで取り除く。ほかは、Windows のパスの区切りとして残す。
      if (powershell || /[\s'"\\$`;&|(){}<>#*?]/.test(next)) {
        add(next, i);
        return i + 1;
      }
      return -1;
    }
    if (c === '#' && word === null && command[i - 1] !== '<') {
      // 注釈は、行の終わりまで読み飛ばす（<# は、PowerShell の別の書き方なので除く）。
      const end = command.indexOf('\n', i);
      return (end < 0 ? command.length : end) - 1;
    }
    if (c === '$' && !powershell && (next === "'" || next === '"')) {
      quote = next === "'" ? "$'" : '"';
      add('', i);
      return i + 1;
    }
    // 引用符の外の置き換えは、語の一部として読む（後ろの指定を、別の区間に分けてしまわないため）。
    // PowerShell では、命令の後ろのただのかっこも、値に置き換わる。
    let end = -1;
    if ('$<>'.includes(c) && next === '(') end = takeParen(i + 2);
    else if (powershell && c === '(' && (word !== null || words.length > 0)) end = takeParen(i + 1);
    else if (!powershell && c === '`') end = takeBacktick(i);
    else if (c === '$' || c === '{') {
      const braces = matchAt(BRACES, command, i);
      if (braces !== '') end = i + braces.length - 1;
      // ${x:-$(…)} のように、中に置き換えがあるものは、中身もあとで調べる。
      if (/\$\(|`/.test(braces)) subs.push(braces.slice(2, -1));
    }
    if (end >= 0) {
      add(command.slice(i, end + 1), i);
      return end;
    }
    if (c === '>' || (c === '&' && next === '>')) {
      // 2> の 2 のような、書き出す流れの番号（PowerShell では、すべてを指す * も）は、語に数えない。
      if (word !== null && (powershell ? /^[\d*]$/ : /^\d$/).test(word)) word = null;
      endWord(i);
      toFile = true;
      return i + matchAt(REDIRECT, command, i).length - 1;
    }
    return -1;
  };

  for (let i = 0; i < command.length; i++) {
    const c = command[i];
    const next = command[i + 1];
    if (quote === "'") {
      if (c === "'") quote = null;
      else word += c;
    } else if (quote === "$'") {
      if (c === '\\' && next !== undefined) {
        word += next === 'n' ? '\n' : next;
        i++;
      } else if (c === "'") {
        quote = null;
      } else {
        word += c;
      }
    } else if (quote === '"') {
      if (c === escape && next === '"') {
        word += '"';
        i++;
      } else if (c === '"') {
        quote = null;
      } else if (detail && c === escape && next !== undefined) {
        // \$ と \` は、ただの文字。中を、置き換えとして読まない。
        word += /[$`\\]/.test(next) ? next : c + next;
        i++;
      } else {
        let end = i;
        if (c === '$' && next === '(') end = takeParen(i + 2);
        else if (c === '`' && !powershell) end = takeBacktick(i);
        // 前の読み方では、中身を subs に入れたうえで、1文字ずつ読み進める。
        if (!detail) end = i;
        word += command.slice(i, end + 1);
        i = end;
      }
    } else if (c === '"' || c === "'") {
      quote = c;
      add('', i);
    } else {
      const end = detail ? readDetail(i) : -1;
      if (end >= 0) {
        i = end;
      } else if (/[;&|\n\r(){}`]/.test(c)) {
        endSegment(i);
        // || と、パイプでない区切りでは、結果を受け取らない。|& は、パイプの別の書き方。
        // 改行とかっこは、| の後ろに続けて書けるので、印を変えない。
        if (c === '|') piped = next !== '|' && command[i - 1] !== '|';
        else if (c === ';' || (c === '&' && command[i - 1] !== '|')) piped = false;
      } else if (/[\s<>]/.test(c)) {
        endWord(i);
      } else {
        add(c, i);
      }
    }
  }
  endSegment(command.length);

  // 引用符などが閉じていないときは、引用符を無視した分け方でも調べる（見落とさないため）。
  const plain = (list) => ({ words: list, spans: [], targets: [], piped: false });
  if (detail) {
    broken = broken || quote !== null;
    if (broken) segments.push(...looseSegments(command).map(plain));
    return { segments, subs, broken };
  }
  if (quote !== null) {
    for (const part of command.split(/["';&|\n\r(){}`]/)) {
      const rest = part.trim();
      if (rest !== '') segments.push(plain(rest.split(/\s+/)));
    }
  }
  return { segments, subs, broken: false };
}

// ---------------------------------------------------------------
// 呼び出しを探す
// ---------------------------------------------------------------

// 1区間の語の並びの中の、道具（tools にある名前）の呼び出しを、{ tool: 名前, args: 後ろの語 } の形で1つずつ渡す。
//   function* と yield は、答えを一度に作らず、求められるたびに1つずつ渡す書き方。
//   yield* は、別の同じ形の関数が渡すものを、そのまま順に渡す書き方。
//   「あるかどうか」だけを知りたい呼ぶ側は、1つ目が見つかったところで調べるのをやめられる。
function* callsInSegment(words, tools, shell, depth) {
  if (depth > MAX_DEPTH) {
    yield UNREADABLE;
    return;
  }

  // 先頭の、変数の代入（X=1）、PowerShell の代入（$x = …）、if などの語を読み飛ばす。
  let i = 0;
  while (i < words.length) {
    if (/^[A-Za-z_]\w*\+?=/.test(words[i]) || KEYWORDS.has(words[i])) i += 1;
    else if (words[i].startsWith('$') && words[i + 1] === '=') i += 2;
    else if (/^\$[\w:]+=/.test(words[i])) {
      // $x=gcloud のように詰めて書いた形は、= の右側をコマンドとして見る。
      const right = words[i].slice(words[i].indexOf('=') + 1);
      yield* callsInSegment([right, ...words.slice(i + 1)], tools, shell, depth + 1);
      return;
    } else break;
  }
  if (i >= words.length) return;

  const name = baseName(words[i]);
  const rest = words.slice(i + 1);
  if (tools.has(name)) {
    yield { tool: name, args: rest };
    return;
  }

  // command -v gcloud は、場所を調べるだけで、呼び出さない。
  if (name === 'command' && /^-[vV]$/.test(rest[0] || '')) return;

  if (WRAPPERS.has(name)) {
    for (let j = 0; j < rest.length; j++) yield* callsInSegment(rest.slice(j), tools, shell, depth + 1);
    return;
  }
  if (name === 'find') {
    // flatMap は、語ごとに作った並びを、1つの並びにつなぐ書き方。ここでは、-exec などの次の位置を集める。
    const starts = rest.flatMap((w, j) => (/^-(exec|execdir|ok|okdir)$/.test(w) ? [j + 1] : []));
    // 前の読み方では、1つ目だけを見る。
    for (const at of shell === null ? starts.slice(0, 1) : starts) {
      yield* callsInSegment(rest.slice(at), tools, shell, depth + 1);
    }
    return;
  }
  if (SHELLS.has(name)) {
    // -c、/c、-Command などの後ろは、引用符なしでも1つのコマンドになる（cmd /c gcloud projects list）。
    const at = rest.findIndex((w) => /^(-[a-z]*c|\/\/?[ck]|-command)$/i.test(w));
    const joined = rest.slice(at + 1).join(' ');
    // 細かい読み方では、1つの語だけの引数は見ない（道具の名前だけを、引数のない呼び出しと取り違えないため）。
    const texts = shell === null ? rest : rest.filter((w) => /\s/.test(w));
    const inner = shell === null ? null : SHELL_KINDS.get(name) || shell;
    for (const text of [joined, ...texts]) yield* findCalls(text, tools, inner, depth + 1);
  }
}

// コマンドの文面の中の、道具の呼び出しを1つずつ渡す。名前が文章やパスに出てくるだけでは、当たらない。
//   細かい読み方で、引用符などが閉じていない文面から見つけたものには、broken の印を付ける。
function* findCalls(command, tools, shell = null, depth = 0) {
  if (depth > MAX_DEPTH) {
    yield UNREADABLE;
    return;
  }
  const { text, bodies } = takeHeredocs(command, shell);
  const { segments, subs, broken } = splitSegments(text, shell);
  const nested = [...subs];
  // 引用符のない本文は、中の置き換えが実行されるので、コマンドとして調べる（止める側に倒す）。
  if (shell !== null) nested.push(...bodies.filter((b) => !b.quoted || b.toShell).map((b) => b.text));
  // { ...call, broken: true } は、call の中身を写して、broken を足した新しいものを作る書き方。
  const mark = (call) => (broken ? { ...call, broken: true } : call);
  for (const { words } of segments) {
    for (const call of callsInSegment(words, tools, shell, depth)) yield mark(call);
  }
  for (const inner of nested) {
    for (const call of findCalls(inner, tools, shell, depth + 1)) yield mark(call);
  }
}

// 語の並びの中の、どこにある道具の名前も、呼び出しとして渡す。
function* everyCall(words, tools) {
  for (let i = 0; i < words.length; i++) {
    const tool = baseName(words[i]);
    if (tools.has(tool)) yield { tool, args: words.slice(i + 1) };
  }
}

// 役の操作だけで使う、広い見方。止める側に倒し、次の2つで探す。
//   1. 引用符の外では、区間のどこに道具の名前があっても、その後ろを命令として調べる（知らない命令の後ろに付く形のため）。
//   2. 引用符の中とヒアドキュメントの本文も、引用符を無視して調べる。文章だと分かるもの（findProse）だけは除く。
//      除いたものの中でも、置き換えて実行されるところ（subs）は、除くものなしで調べる。
function* findCallsAnywhere(command, tools, shell, depth = 0) {
  if (depth > MAX_DEPTH) {
    yield UNREADABLE;
    return;
  }
  const { text, bodies } = takeHeredocs(command, shell);
  const split = splitSegments(text, shell);
  for (const { words } of split.segments) yield* everyCall(words, tools);

  let visible = text;
  let shownBodies = bodies;
  if (depth === 0 && !split.broken) {
    const prose = findProse(text, split.segments);
    visible = maskSpans(text, prose.spans);
    shownBodies = bodies.filter((body) => !isProseBody(body, prose));
  }
  for (const shown of [visible, ...shownBodies.map((body) => body.text)]) {
    for (const words of looseSegments(shown)) yield* everyCall(words, tools);
  }
  for (const inner of split.subs) yield* findCallsAnywhere(inner, tools, shell, depth + 1);
}

// ---------------------------------------------------------------
// 文章だと分かるところ
// ---------------------------------------------------------------

// 区間の命令の名前（前に付く代入と if などを除いた、初めの語）。
function commandOf(words) {
  const first = words.find((w) => !/^[A-Za-z_]\w*\+?=/.test(w) && !KEYWORDS.has(w));
  return first === undefined ? '' : baseName(first);
}

// 引用符の中のうち、文章だと分かるところを探す。戻り値は次の3つ。
//   spans: 文章だと分かる語の、文面での場所
//   message: git commit の文面を、文章とみなしてよいか（結果を、知らない命令に渡していない）
//   output: 検索の言葉、echo・printf の文字列、書き出す本文を、文章とみなしてよいか（加えて、シェルを使っていない）
function findProse(text, segments) {
  const intoCommand = /[<>]\(/.test(text)
    || segments.some((s) => s.piped && !TEXT_FILTERS.has(commandOf(s.words)));
  const usesShell = segments.some(({ words }) => {
    const name = commandOf(words);
    if (name === 'source' || name === '.') return true;
    if (PRINTERS.has(name) || SEARCHERS.has(name) || name === 'git') return false;
    return words.some((w) => SHELLS.has(baseName(w)));
  });
  const message = !intoCommand;
  const output = message && !usesShell;
  const spans = segments.flatMap((segment) => {
    const name = commandOf(segment.words);
    const messages = commitMessageIndexes(segment.words);
    return segment.spans.filter(([from, to], n) => {
      if (!/["']/.test(text.slice(from, to))) return false; // 引用符の外の語
      if (messages.has(n)) return message;
      if (!output) return false;
      // rg の --pre は、値を命令として動かすので、検索の言葉に数えない。
      if (SEARCHERS.has(name)) return !segment.words[n].startsWith('--pre') && segment.words[n - 1] !== '--pre';
      return PRINTERS.has(name);
    });
  });
  return { spans, message, output };
}

// 文面の spans の場所を、意味のない1文字に置き換える。
function maskSpans(text, spans) {
  let masked = '';
  let from = 0;
  for (const [start, end] of spans) {
    masked += text.slice(from, start) + 'x';
    from = end;
  }
  return masked + text.slice(from);
}

// git commit -m "$(cat <<'EOF' … EOF)" の、ヒアドキュメントの前までの形（本文が、そのままコミットの文面になる）。
const COMMIT_MESSAGE_HEAD = /\bgit\b[^;&|]*\scommit\b[^;&|]*\s(?:-[aeinopqsvz]*m|--message)[\s=]*"?\$\(\s*cat\s*$/;

// ヒアドキュメントの本文が、文章だと分かるものか。
//   引用符つきで、cat か tee でファイルに書き出すものか、コミットの文面になるもの。
function isProseBody(body, prose) {
  if (!body.quoted) return false;
  const before = body.line.slice(0, body.at);
  const after = body.line.slice(body.at);
  const own = before.split(/[;&|(]/).pop().trim(); // 本文を受け取る命令の、<< の前まで
  const name = baseName(own.split(/\s+/)[0]);
  if (name === 'tee') return prose.output;
  if (name !== 'cat') return false;
  if (COMMIT_MESSAGE_HEAD.test(before)) return prose.message;
  return prose.output && (own.includes('>') || /^[^;&|]*(?:>|\|\s*tee\b)/.test(after));
}

// ---------------------------------------------------------------
// すべての区間を順に見る
// ---------------------------------------------------------------

// 文面の中のすべての区間を、シェルに渡す文字列の中と、置き換えて実行されるところも含めて、1つずつ渡す（細かい読み方）。
//   存在理由: 命令の名前にかかわらず、コマンドに出てくるパスを調べる守り（block-publish.js）のため。
//   引用符のないヒアドキュメントの本文は、文章なので、置き換えて実行されるところだけを見る。
function* everySegment(command, shell, depth = 0) {
  if (depth > MAX_DEPTH) throw new Error('コマンドの入れ子が深すぎて、読み取れません');
  const { text, bodies } = takeHeredocs(command, shell);
  const { segments, subs } = splitSegments(text, shell);
  for (const segment of segments) {
    yield segment;
    const at = segment.words.findIndex((w) => SHELLS.has(baseName(w)));
    if (at < 0) continue;
    const inner = SHELL_KINDS.get(baseName(segment.words[at])) || shell;
    for (const word of segment.words.slice(at + 1)) {
      if (/\s/.test(word)) yield* everySegment(word, inner, depth + 1);
    }
  }
  for (const body of bodies) {
    if (body.toShell) yield* everySegment(body.text, shell, depth + 1);
    // 本文を1つの二重引用符の文字列とみなすと、置き換えて実行されるところだけを取り出せる。
    else if (!body.quoted) subs.push(...splitSegments('"' + body.text.replace(/"/g, '') + '"', shell).subs);
  }
  for (const sub of subs) yield* everySegment(sub, shell, depth + 1);
}

// ---------------------------------------------------------------
// Git の呼び出しの読み方
// ---------------------------------------------------------------

// git と操作の間の指定のうち、後ろの語を値に取るもの。= でつなぐ形は1つの語なので、読み飛ばすだけでよい。
//   -C、-c、--git-dir、--work-tree、--namespace、--config-env、--attr-source は、Git の説明書（git の OPTIONS）にあるもの。
//   --exec-path と --super-prefix は、前からの守り（block-publish.js）が値を取るものとして読んでいたので、同じに読む。
const GIT_VALUE_FLAGS = new Set([
  '-C', '-c', '--git-dir', '--work-tree', '--namespace', '--config-env', '--attr-source',
  '--exec-path', '--super-prefix',
]);

// git の後ろの語を、操作の名前（sub）と、その後ろの語（args）に分ける。at は、args が始まる位置。操作がなければ null。
//   語の中の \ は取り除いて比べる（re\set のような形のため）。
function readGitCall(callArgs) {
  const words = callArgs.map((w) => w.replace(/\\/g, ''));
  let i = 0;
  while (i < words.length && words[i].startsWith('-')) i += GIT_VALUE_FLAGS.has(words[i]) ? 2 : 1;
  if (i >= words.length) return null;
  return { sub: words[i].toLowerCase(), args: words.slice(i + 1), at: i + 1 };
}

// 操作の後ろの語を、短い指定の文字（shorts）、長い指定の名前（longs）、それ以外の語（rest）に分ける。
//   -df のようにまとめた短い指定は、1文字ずつに分ける。
//   値を取る指定（valueShorts の文字、valueLongs の名前）の値は、指定と取り違えないように読み飛ばす。
//   -- の後ろは、指定として読まない。
function readOptions(args, valueShorts = '', valueLongs = []) {
  const shorts = new Set();
  const longs = [];
  const rest = [];
  for (let i = 0; i < args.length; i++) {
    const w = args[i];
    if (w === '--') {
      rest.push(...args.slice(i + 1));
      break;
    }
    if (w.startsWith('--')) {
      const name = w.split('=')[0];
      longs.push(name);
      if (name === w && valueLongs.includes(name)) i++;
    } else if (/^-./.test(w)) {
      for (let j = 1; j < w.length; j++) {
        shorts.add(w[j]);
        if (!valueShorts.includes(w[j])) continue;
        if (j === w.length - 1) i++; // 値は次の語
        break; // 後ろの文字は値
      }
    } else {
      rest.push(w);
    }
  }
  return { shorts, longs, rest };
}

// 長い指定 name が、full か、その略記か（Git は、先頭の何文字かだけでも受け付ける）。
function isLongOption(name, full) {
  return name.length > 2 && full.startsWith(name);
}

// 語の並びの中の、git commit の文面（-m と --message の値）の位置を集める。-am のようにまとめた形、続けた形、= でつないだ形も読む。
//   -m の前にまとめられるのは、値を取らない指定だけ（-Fm の m は、-F の値なので当てない）。
function commitMessageIndexes(words) {
  const found = new Set();
  words.forEach((word, i) => {
    if (baseName(word) !== 'git') return;
    const git = readGitCall(words.slice(i + 1));
    if (git === null || git.sub !== 'commit') return;
    const base = i + 1 + git.at;
    for (let k = 0; k < git.args.length && git.args[k] !== '--'; k++) {
      const arg = git.args[k];
      if (/^-[aeinopqsvz]*m$/.test(arg) || isLongOption(arg, '--message')) {
        k += 1;
        found.add(base + k);
      } else if (/^-[aeinopqsvz]*m/.test(arg) || (arg.includes('=') && isLongOption(arg.split('=')[0], '--message'))) {
        found.add(base + k);
      }
    }
  });
  return found;
}

module.exports = {
  findCalls, findCallsAnywhere, everyCall, everySegment, commandOf,
  readGitCall, readOptions, isLongOption, commitMessageIndexes,
};
