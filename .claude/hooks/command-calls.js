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

// PowerShell だけの、後ろの語がコマンドになる語（細かい読み方だけで使う）。
const POWERSHELL_KEYWORDS = new Set(['return', 'throw', 'exit']);

// 受け取った文字を、命令として動かさないと分かっている命令。
// echo などの結果をパイプ（|）で渡す先が、これだけなら、渡した文字は文章のまま扱う。
const TEXT_FILTERS = new Set([
  'cat', 'tee', 'grep', 'rg', 'head', 'tail', 'wc', 'sort', 'uniq', 'cut', 'tr', 'diff',
]);

// 引用符の中を文章とみなす命令（役の操作の広い見方で使う）。
const PRINTERS = new Set(['echo', 'printf']);
const SEARCHERS = new Set(['grep', 'rg']);

// ファイルの中身を、命令として動かさないと分かっている命令。
// ファイルに書き出す文面で、ほかの命令がこれだけなら、書き出した文字は文章のまま扱う。
// ここにないもの（書き出したファイルそのもの、node、npm、make など）が1つでもあれば、書き出した文字も命令として調べる。
const INERT_COMMANDS = new Set([
  ...TEXT_FILTERS, ...PRINTERS,
  'ls', 'cd', 'pwd', 'mkdir', 'touch', 'cp', 'mv', 'rm', 'chmod', 'stat', 'file', 'cmp', 'du', 'date', 'sleep',
  'basename', 'dirname', 'sha256sum', 'md5sum', 'test', '[', '[[', 'true', 'false', ':',
  'for', 'done', 'fi', 'read', 'set', 'export', 'exit',
  'write-output', 'write-host', 'get-content', 'select-string', 'get-childitem', 'set-location', 'test-path',
]);
// 上と同じ扱いにする Git の操作。ほかの命令を動かす指定を持つもの（rebase、bisect など）は入れない。
const INERT_GIT = new Set([
  'add', 'commit', 'status', 'diff', 'log', 'show', 'mv', 'rm', 'ls-files', 'rev-parse', 'branch', 'switch',
  'check-ignore', 'blame', 'grep',
]);
// コミットの文面を、結果に出せる Git の操作。
const MESSAGE_READERS = new Set(['log', 'show', 'cat-file', 'rev-list', 'for-each-ref', 'branch', 'tag', 'reflog']);
// ほかのプログラムの場所を決める環境の変数の代入。後ろの命令の名前だけでは、何が動くか分からなくなる。
const PROGRAM_VARIABLE = /^(?:GIT_\w*|\w*PAGER|\w*EDITOR|VISUAL|LESSOPEN|LESSCLOSE|PATH|ENV|BASH_ENV|LD_\w+)\+?=/;
// git -c の値のうち、ほかのプログラムを動かさないと分かっている形（名前だけか、値が、はい・いいえ・数など）。
const PLAIN_SETTING = /^[\w.-]+(?:=(?:true|false|never|always|auto|\d+)?)?$/i;

// 命令のまとまりを始める語と、終える語（かっこのほかの形）。
const GROUP_OPENERS = new Set(['for', 'while', 'until', 'select', 'if', 'case']);
const GROUP_CLOSERS = new Set(['done', 'fi', 'esac']);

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
// 読み込み（<）の記号。<<（ヒアドキュメント）の後ろの語は、本文の終わりの印。<<< は、文字列を1つ渡す書き方。
const READ_FROM = /<<<|<<-?|<&|<>|</y;
const BRACES = /\$\{[^}]*\}|\{[^\s{}]*\}/y;

// コマンドの文面を、区切り（; & | 改行 ( ) { } `）で「区間」に分ける。
// 引用符の中では分けない。ただし、二重引用符の中の $(…) と `…` は実行されるので、
// その中身を subs（あとで調べる文字列の一覧）に入れる。
// 戻り値は { segments, subs, broken }。broken は、引用符かかっこが閉じていないこと（細かい読み方だけ）。
// 区間は、次の形。
//   words: 語の並び
//   spans: それぞれの語が、文面のどこにあるか（[始まり, 終わり]）
//   targets: 書き出し先（> の後ろの語）。細かい読み方では、words に混ぜない
//   sources: 読み込み元（< の後ろの語）。targets と同じ。<<< の後ろの文字列は、シェルに渡すと命令になるので、words に残す
//   piped: 前の命令の結果を、パイプ（|）で受け取る区間か
//   from: 受け取る相手が、命令のまとまり（{ … }、( … )、for … done など）のとき、その初めの区間の番号。ほかは null
//   handedOver: 結果が、文字を通すだけの命令のほかに、パイプで渡る区間か（細かい読み方だけ）
function splitSegments(command, shell = null) {
  const detail = shell !== null;
  const powershell = shell === 'powershell';
  const escape = powershell ? '`' : '\\';
  const segments = [];
  const subs = [];
  let words = [];
  let spans = [];
  let targets = [];
  let sources = [];
  let word = null; // 読んでいる途中の語。語の途中でなければ null。
  let start = 0; // その語の始まりの位置。
  let quote = null; // いま中にいる引用符。外なら null。"$'" は、Bash の $'…'。
  let piped = false;
  let from = null; // 次の区間が受け取る相手がまとまりなら、その初めの区間の番号
  const groups = []; // 開いているまとまりの、初めの区間の番号（内側ほど後ろ）
  let closed = null; // 直前に閉じたまとまりの、初めの区間の番号。後ろに別の命令が来たら null に戻す
  let fileFor = null; // 次の語が、書き出し先なら '>'、読み込み元なら '<'。どちらでもなければ null。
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
    if (fileFor === '>') {
      targets.push(word);
    } else if (fileFor === '<') {
      sources.push(word);
    } else {
      words.push(word);
      spans.push([start, at]);
    }
    fileFor = null;
    word = null;
  };
  // まとまりを閉じる。始まりが見つからないときは、文面の初めからとみなす（止める側に倒す）。
  const closeGroup = () => {
    closed = groups.length > 0 ? groups.pop() : 0;
  };
  const endSegment = (at) => {
    endWord(at);
    fileFor = null;
    if (words.length > 0 || targets.length > 0 || sources.length > 0) {
      segments.push({ words, spans, targets, sources, piped, from, handedOver: false });
      piped = false;
      from = null;
      // まとまりの後ろの書き出し（} 2>&1 など）は、語のない区間になる。まとまりの続きなので、印を残す。
      if (words.length > 0) closed = null;
      for (const w of words) {
        if (GROUP_OPENERS.has(w)) groups.push(segments.length - 1);
        if (!KEYWORDS.has(w)) break;
      }
      if (GROUP_CLOSERS.has(words[0])) closeGroup();
    }
    words = [];
    spans = [];
    targets = [];
    sources = [];
  };
  // 2> の 2 のような、流れの番号（PowerShell では、すべてを指す * も）は、語に数えない。
  const dropStreamNumber = () => {
    if (word !== null && (powershell ? /^[\d*]$/ : /^\d$/).test(word)) word = null;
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
      dropStreamNumber();
      endWord(i);
      fileFor = '>';
      return i + matchAt(REDIRECT, command, i).length - 1;
    }
    if (c === '<' && !powershell) {
      dropStreamNumber();
      endWord(i);
      const sign = matchAt(READ_FROM, command, i);
      if (sign === '<>') fileFor = '>'; // 読み書きの両方で開く形は、書き出し先とみなす
      else if (sign !== '<<<') fileFor = '<';
      return i + sign.length - 1;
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
        if (c === '(' || c === '{') groups.push(segments.length);
        else if (c === ')' || c === '}') closeGroup();
        // || と、パイプでない区切りでは、結果を受け取らない。|& は、パイプの別の書き方。
        // 改行とかっこは、| の後ろに続けて書けるので、印を変えない。
        if (c === '|') {
          piped = next !== '|' && command[i - 1] !== '|';
          from = piped ? closed : null;
          closed = null;
        } else if (c === ';' || (c === '&' && command[i - 1] !== '|')) {
          piped = false;
          from = null;
        }
      } else if (/[\s<>]/.test(c)) {
        endWord(i);
      } else {
        add(c, i);
      }
    }
  }
  endSegment(command.length);

  // 引用符などが閉じていないときは、引用符を無視した分け方でも調べる（見落とさないため）。
  const plain = (list) => ({
    words: list, spans: [], targets: [], sources: [], piped: false, from: null, handedOver: false,
  });
  if (detail) {
    markHandedOver(segments);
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

// n 番目の区間が、パイプで受け取る相手の、初めの区間の番号（相手がまとまりでなければ、1つ前）。
//   空のまとまりのときに、自分より前へ必ず進むように、1つ前までに抑える。
function feederStart(segments, n) {
  const { from } = segments[n];
  return from === null ? n - 1 : Math.min(from, n - 1);
}

// n 番目の区間に、パイプで文字を渡す区間を、後ろから順に1つずつ渡す。パイプの続く限り、さかのぼる。
function* feeders(segments, n) {
  for (let at = n; at > 0 && segments[at].piped;) {
    const first = feederStart(segments, at);
    for (let j = at - 1; j >= first; j--) yield segments[j];
    at = first;
  }
}

// 結果が、文字を通すだけの命令のほかに渡る区間に、印を付ける。
//   後ろの区間から見るので、受け取った命令が、さらに別の命令へ渡す形も分かる。
function markHandedOver(segments) {
  for (let n = segments.length - 1; n > 0; n--) {
    const receiver = segments[n];
    if (!receiver.piped) continue;
    const passesText = TEXT_FILTERS.has(commandOf(receiver.words)) && isInert(receiver.words) && !writesFile(receiver);
    if (passesText && !receiver.handedOver) continue;
    for (let j = feederStart(segments, n); j < n; j++) segments[j].handedOver = true;
  }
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

  const powershell = shell === 'powershell';
  // 細かい読み方では、time は、指定（-p など）を付けられるので、if などの仲間ではなく、前に置くもの（WRAPPERS）として扱う。
  const isTime = (word) => shell !== null && baseName(word) === 'time';

  // 先頭の、変数の代入（X=1）、PowerShell の代入（$x = …）、if などの語を読み飛ばす。
  let i = 0;
  while (i < words.length) {
    const assigned = powershell ? powershellAssignment(words, i) : null;
    if (assigned !== null) {
      if (assigned.right !== '') {
        yield* callsInSegment([assigned.right, ...words.slice(assigned.next)], tools, shell, depth + 1);
        return;
      }
      i = assigned.next;
    } else if (/^[A-Za-z_]\w*\+?=/.test(words[i]) || (KEYWORDS.has(words[i]) && !isTime(words[i]))) i += 1;
    else if (powershell && POWERSHELL_KEYWORDS.has(words[i].toLowerCase())) i += 1;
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

  if (WRAPPERS.has(name) || isTime(name)) {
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

// PowerShell の代入の左側（$x、[string]$x、$a, $b など）を読み飛ばす。代入でなければ null。
//   = のほかに、+= なども見る。戻り値の next は右側が始まる位置、right は = に詰めて書いた右側の初めの語（なければ空）。
function powershellAssignment(words, from) {
  for (let j = from; j < words.length; j++) {
    if (/^(?:[-+*/%]|\?\?)?=$/.test(words[j])) return { right: '', next: j + 1 };
    if (!/^[$[,]/.test(words[j])) return null;
    const at = words[j].indexOf('=');
    if (at >= 0) return { right: words[j].slice(at + 1), next: j + 1 };
  }
  return null;
}

// 区間が、パイプで受け取った文字を命令として動かすシェルなら、そのシェルの名前を返す。ちがえば null。
function shellReceiver({ words, piped }) {
  if (!piped) return null;
  const first = commandOf(words);
  if (SHELLS.has(first)) return first;
  return (WRAPPERS.has(first) && words.map(baseName).find((name) => SHELLS.has(name))) || null;
}

// n 番目の区間が、パイプで受け取った文字を命令として動かすシェルなら、渡される文字列を { text, inner } の形で1つずつ渡す。
//   inner は、その文字列の読み方。パイプでつながった前の区間を、さかのぼって見る（間に cat や tee が入る形のため）。
//   前がまとまりなら、その中のすべての区間を見る。
//   中身が文面に書かれていないもの（cat a.sh | bash など）は、分からないので対象にしない。
function* textsIntoShell(segments, n, shell) {
  const receiver = shellReceiver(segments[n]);
  if (receiver === null) return;
  const inner = SHELL_KINDS.get(receiver) || shell;
  for (const { words } of feeders(segments, n)) {
    // 命令の名前と指定（echo -n など）の後ろをつないだ形と、空白を含む1つの語（引用符で囲んだ文字列）。
    // 命令の前に do や代入が付く形のため、文面の初めの語から数えた形と、命令の位置から数えた形の両方を見る。
    const starts = [0, commandIndex(words)].map((from) => words.findIndex((w, k) => k > from && !w.startsWith('-')));
    const joined = starts.filter((at) => at >= 0).map((at) => words.slice(at).join(' '));
    const texts = new Set([...joined, ...words.filter((w) => /\s/.test(w))]);
    for (const text of texts) {
      yield { text, inner };
      // printf などが改行にする \n は、改行に直した形でも見る。
      if (/\\[nr]/.test(text)) yield { text: text.replace(/\\[nr]/g, '\n'), inner };
    }
  }
}

// コマンドの文面の中の、道具の呼び出しを1つずつ渡す。名前が文章やパスに出てくるだけでは、当たらない。
//   細かい読み方では、シェルにパイプで渡す文字列も、命令として調べる。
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
  // まとまりの出力をシェルに渡す文面では、どの本文がまとまりの中かを見分けずに、すべて調べる。
  if (shell !== null) {
    const groupToShell = segments.some((segment) => segment.from !== null && shellReceiver(segment) !== null);
    nested.push(...bodies.filter((b) => !b.quoted || b.toShell || groupToShell).map((b) => b.text));
  }
  // { ...call, broken: true } は、call の中身を写して、broken を足した新しいものを作る書き方。
  const mark = (call) => (broken ? { ...call, broken: true } : call);
  for (let n = 0; n < segments.length; n++) {
    for (const call of callsInSegment(segments[n].words, tools, shell, depth)) yield mark(call);
    if (shell === null) continue;
    for (const { text: given, inner } of textsIntoShell(segments, n, shell)) {
      for (const call of findCalls(given, tools, inner, depth + 1)) yield mark(call);
    }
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
    const prose = findProse(text, split.segments, () => runsOnlyInert(command, shell), () => readsMessageBack(command, shell));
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

// 区間の命令の位置（前に付く代入と if などを除いた、初めの語）。なければ -1。
function commandIndex(words) {
  return words.findIndex((w) => !/^[A-Za-z_]\w*\+?=/.test(w) && !KEYWORDS.has(w));
}

// 区間の命令の名前。なければ空の文字列。
function commandOf(words) {
  const at = commandIndex(words);
  return at < 0 ? '' : baseName(words[at]);
}

// 区間の命令が、ファイルの中身を動かさないと分かっているものか。
//   ./cat のように場所を付けて呼ぶものは、書き出したファイルかもしれないので、元からある場所のほかは当てない。
//   ほかのプログラムの場所を決める環境の変数や、Git の一時の設定が付くものも、当てない。
function isInert(words) {
  const at = commandIndex(words);
  const before = at < 0 ? words : words.slice(0, at);
  if (before.some((w) => PROGRAM_VARIABLE.test(w))) return false;
  if (at < 0) return true;
  if (/[\\/]/.test(words[at]) && !/^\/(?:usr\/)?bin\/[^\\/]+$/.test(words[at])) return false;
  const name = baseName(words[at]);
  if (name === 'export') return !words.some((w) => PROGRAM_VARIABLE.test(w));
  if (name !== 'git') return INERT_COMMANDS.has(name);
  const args = words.slice(at + 1);
  const git = readGitCall(args);
  if (git === null) return true;
  // git と操作の間の指定。-c は次の語が値。--config-env と --exec-path は、= でつなぐ形もある。
  const settings = args.slice(0, git.at - 1);
  if (settings.some((w, k) => /^--(?:config-env|exec-path)/.test(w)
    || (settings[k - 1] === '-c' && !PLAIN_SETTING.test(w)))) return false;
  return INERT_GIT.has(git.sub);
}

// 文面のすべての区間（置き換えて実行されるところも含む）が、ファイルの中身を動かさないと分かっているものか。
function runsOnlyInert(command, shell) {
  for (const { words } of everySegment(command, shell)) if (!isInert(words)) return false;
  return true;
}

// 区間が、ファイルに書き出すか。2>&1 の 1 や、捨て先（/dev/null など）は数えない。
//   書き出し先を引数で受け取る命令は、tee と、-o（--output）の付いた sort と、2つ目の名前のある uniq。
function writesFile({ words, targets }) {
  return targets.some((target) => !/^(?:\d|-|\/dev\/null|\$null|nul)$/i.test(target))
    || words.some((w, i) => {
      const name = baseName(w);
      if (name === 'sort') return words.slice(i + 1).some((arg) => /^-(?!-).*o|^--o/.test(arg));
      // - だけの語（標準入力）は、名前として数える。指定の値も数えるが、止める側に寄るだけである。
      if (name === 'uniq') return words.slice(i + 1).filter((arg) => !/^-./.test(arg)).length > 1;
      return name === 'tee';
    });
}

// Git に結果を言わせて、それをファイルに書き出すか、ほかの命令に渡す形があるか（コミットの文面を読み戻す形のため）。
//   まとまりの書き出し（{ … } > ファイル）は別の区間になるので、中身を動かさない命令の書き出しがどこかにあれば、当たりとする。
function readsMessageBack(command, shell) {
  const segments = [...everySegment(command, shell)];
  const writes = segments.some((segment) => writesFile(segment) && isInert(segment.words));
  return segments.some(({ words, handedOver }) => [...everyCall(words, new Set(['git']))].some(({ args }) => {
    const git = readGitCall(args);
    return git !== null && MESSAGE_READERS.has(git.sub)
      && (writes || handedOver || git.args.some((arg) => arg.startsWith('--out')));
  }));
}

// 引用符の中のうち、文章だと分かるところを探す。戻り値は次の3つ。
//   spans: 文章だと分かる語の、文面での場所
//   message: git commit の文面を、文章とみなしてよいか（結果を、知らない命令に渡していない。
//     加えて、文面を読み戻す形があるなら、ほかの命令も、中身を動かさないものだけ）
//   output: 検索の言葉、echo・printf の文字列、書き出す本文を、文章とみなしてよいか
//     （加えて、シェルを使っていない。ファイルに書き出すなら、ほかの命令も、中身を動かさないものだけ。
//     書き出したものを、同じ文面の中で動かす形を見落とさないため）
// onlyInert は、ほかの命令が中身を動かさないものだけかを、readsBack は、コミットの文面を読み戻す形があるかを調べる関数。
// どちらも、要るときだけ呼ぶ。
function findProse(text, segments, onlyInert, readsBack) {
  const intoCommand = /[<>]\(/.test(text)
    || segments.some((s) => s.piped && !TEXT_FILTERS.has(commandOf(s.words)));
  const usesShell = segments.some(({ words }) => {
    const name = commandOf(words);
    if (name === 'source' || name === '.') return true;
    if (PRINTERS.has(name) || SEARCHERS.has(name) || name === 'git') return false;
    return words.some((w) => SHELLS.has(baseName(w)));
  });
  const message = !intoCommand && (onlyInert() || !readsBack());
  const output = !intoCommand && !usesShell && (!segments.some(writesFile) || onlyInert());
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
//   区間には、次のものを足して渡す（handedOver は、意味を広げて渡す）。
//     text: spans の位置が指す文面。shell: その区間の読み方。
//     handedOver: 結果が、ほかの命令の語に置き換わるところか、文字を通すだけの命令のほかにパイプで渡るところか。
//     feeders: パイプで文字を渡してくる区間を、1つずつ渡す関数（要るときだけ呼ぶ）。
function* everySegment(command, shell, depth = 0, outerHandedOver = false) {
  if (depth > MAX_DEPTH) throw new Error('コマンドの入れ子が深すぎて、読み取れません');
  const { text, bodies } = takeHeredocs(command, shell);
  const { segments, subs } = splitSegments(text, shell);
  for (const [n, segment] of segments.entries()) {
    const handedOver = outerHandedOver || segment.handedOver;
    yield { ...segment, text, shell, handedOver, feeders: () => feeders(segments, n) };
    const at = segment.words.findIndex((w) => SHELLS.has(baseName(w)));
    if (at < 0) continue;
    const inner = SHELL_KINDS.get(baseName(segment.words[at])) || shell;
    for (const word of segment.words.slice(at + 1)) {
      if (/\s/.test(word)) yield* everySegment(word, inner, depth + 1, handedOver);
    }
  }
  for (const body of bodies) {
    if (body.toShell) yield* everySegment(body.text, shell, depth + 1, outerHandedOver);
    // 本文を1つの二重引用符の文字列とみなすと、置き換えて実行されるところだけを取り出せる。
    else if (!body.quoted) subs.push(...splitSegments('"' + body.text.replace(/"/g, '') + '"', shell).subs);
  }
  for (const sub of subs) yield* everySegment(sub, shell, depth + 1, true);
}

// ---------------------------------------------------------------
// 名前をまとめて指す書き方
// ---------------------------------------------------------------

// 1つの語が指す場所を、1つずつに分ける。a{b,c}d は abd と acd に、PowerShell の並び（a,b）は a と b にする。
//   語の端の波かっこが取り除かれていること（destructive-guard.js の分け方）もあるので、足りない分を補ってから分ける。
//   組み合わせが多すぎるときは、例外にして止める側に倒す。
function pathsInWord(word) {
  const lacking = word.split('{').length - word.split('}').length;
  const list = ['{'.repeat(Math.max(0, -lacking)) + word + '}'.repeat(Math.max(0, lacking))];
  for (let i = 0; i < list.length;) {
    // 中に波かっこがなく、, のある波かっこを1つ探す。
    const found = /^([\s\S]*)\{([^{}]*,[^{}]*)\}([\s\S]*)$/.exec(list[i]);
    if (found === null) {
      i++;
      continue;
    }
    list.splice(i, 1, ...found[2].split(',').map((middle) => found[1] + middle + found[3]));
    if (list.length > 1000) throw new Error('まとめて指す名前の組み合わせが多すぎて、読み取れません');
  }
  // 引用符と、PowerShell の並びのかっこ（@( … )）は、名前に含めない。
  return list.flatMap((text) => text.split(','))
    .map((text) => text.replace(/["'`]/g, '').replace(/^@?\(+|\)+$/g, ''))
    .filter((text) => text !== '');
}

// 名前の書き方（pattern。* ? [ ] を含んでよい）が、name に当たりうるか。記号がなければ、同じ名前かを見るのと同じ。
//   [ ] は、中を読まずに、どの1文字にも当たるとみなす（止める側に倒す）。
//   * だけの書き方は当てない（扱いは、呼ぶ側が決める）。
//   reached は、name の何文字目までを読み終えられるかの一覧。書き方を1つ読むごとに進める。
function mayMatchName(pattern, name) {
  if (/^\*+$/.test(pattern)) return false;
  let reached = new Set([0]);
  for (const [token] of pattern.matchAll(/\*+|\[[^\]]+\]|[\s\S]/g)) {
    const next = new Set();
    for (const at of reached) {
      if (token[0] === '*') for (let k = at; k <= name.length; k++) next.add(k);
      else if (at < name.length && (token === '?' || token.length > 1 || token === name[at])) next.add(at + 1);
    }
    reached = next;
  }
  return reached.has(name.length);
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
  findCalls, findCallsAnywhere, everyCall, everySegment, looseSegments, commandOf, writesFile,
  pathsInWord, mayMatchName,
  readGitCall, readOptions, isLongOption, commitMessageIndexes,
};
