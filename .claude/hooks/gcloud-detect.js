// Google Cloud の道具（gcloud、bq、gsutil）に関する見分けをまとめた部品。
// 存在理由: 実行役の hook、確かめる役の hook、会話全体の hook（gcloud-guard.js）が、
// 同じ見分け方を使うため。1か所にまとめると、直し漏れで守りに差ができない。
// ここは見分けるだけで、コマンドを実行しない。止めるかどうかは、呼ぶ側の hook が決める。
//
// この守りは、工程の最低限の守りと、うっかりの事故を防ぐためのものである。
// 変数に名前を入れる、node などの中から呼ぶ、といった、わざと書き方を変える形は対象にしない。

'use strict';

// 対象の道具の名前。
const TOOLS = new Set(['gcloud', 'bq', 'gsutil']);

// 前に置くと、後ろの語を別のコマンドとして動かすもの。後ろのどの語が道具でも、呼び出しとみなす。
const WRAPPERS = new Set([
  'env', 'xargs', 'sudo', 'nohup', 'timeout', 'nice', 'stdbuf', 'setsid', 'winpty', 'watch',
  'command', 'exec', 'builtin', 'call', 'start', 'start-process', 'saps', 'source', '.',
]);

// 文字列をコマンドとして受け取れるもの。引数の文字列の中も、コマンドとして調べる。
const SHELLS = new Set([
  'bash', 'sh', 'zsh', 'dash', 'ksh', 'cmd', 'powershell', 'pwsh', 'wsl', 'eval', 'iex', 'invoke-expression',
]);

// コマンドの前に置けて、次の語がコマンドになる語。
const KEYWORDS = new Set(['if', 'then', 'else', 'elif', 'do', 'while', 'until', '!', 'time', '--']);

// 入れ子をたどる深さの上限。超えたら、安全な側（呼び出しがある）とみなす。
const MAX_DEPTH = 10;

// パスや拡張子を取り除いた、道具の名前を返す（C:\...\gcloud.cmd は gcloud）。
// 正規表現の [\\/] は「\ か /」の意味。
function baseName(word) {
  return word.split(/[\\/]/).pop().toLowerCase().replace(/\.(cmd|ps1|exe|bat)$/, '');
}

// 引用符つきのヒアドキュメント（<<'EOF'）の本文は、ただの文章なので取り除く
// （コミットの文面に道具の名前があるだけで、呼び出しとみなさないため）。
// ただし、本文をシェルに読ませる行（bash <<'EOF' など）では、取り除かない。
function stripQuotedHeredocs(command) {
  const lines = command.split('\n');
  const kept = [];
  for (let i = 0; i < lines.length; i++) {
    kept.push(lines[i]);
    const m = lines[i].match(/<<-?\s*(['"])([A-Za-z_]\w*)\1/);
    if (!m || /\b(bash|sh|zsh|pwsh|powershell|cmd|source)\b/i.test(lines[i])) continue;
    // 終わりの行が見つかるときだけ、そこまでを飛ばす。
    const end = lines.findIndex((line, j) => j > i && line.trim() === m[2]);
    if (end > i) i = end;
  }
  return kept.join('\n');
}

// コマンドの文面を、区切り（; & | 改行 ( ) { } `）で「区間」に分け、区間ごとの語の並びにする。
// 引用符の中では分けない。ただし、二重引用符の中の $(…) と `…` は実行されるので、
// その中身を subs（あとで調べる文字列の一覧）に入れる。
function splitSegments(command) {
  const segments = [];
  const subs = [];
  let words = [];
  let word = null; // 読んでいる途中の語。語の途中でなければ null。
  let quote = null; // いま中にいる引用符。外なら null。

  const endWord = () => {
    if (word !== null) words.push(word);
    word = null;
  };
  const endSegment = () => {
    endWord();
    if (words.length > 0) segments.push(words);
    words = [];
  };

  for (let i = 0; i < command.length; i++) {
    const c = command[i];
    if (quote === "'") {
      if (c === "'") quote = null;
      else word += c;
    } else if (quote === '"') {
      if (c === '\\' && command[i + 1] === '"') {
        word += '"';
        i++;
      } else if (c === '"') {
        quote = null;
      } else {
        if (c === '$' && command[i + 1] === '(') {
          // 対になる ) を、かっこの深さを数えて探す。
          let depth = 1;
          let j = i + 2;
          for (; j < command.length; j++) {
            if (command[j] === '(') depth++;
            if (command[j] === ')' && --depth === 0) break;
          }
          subs.push(command.slice(i + 2, j));
        } else if (c === '`') {
          const j = command.indexOf('`', i + 1);
          if (j > i) subs.push(command.slice(i + 1, j));
        }
        word += c;
      }
    } else if (c === '"' || c === "'") {
      quote = c;
      if (word === null) word = '';
    } else if (/[;&|\n\r(){}`]/.test(c)) {
      endSegment();
    } else if (/[\s<>]/.test(c)) {
      endWord();
    } else {
      word = (word === null ? '' : word) + c;
    }
  }
  endSegment();

  // 引用符が閉じていないときは、引用符を無視した分け方でも調べる（見落とさないため）。
  if (quote !== null) {
    for (const part of command.split(/["';&|\n\r(){}`]/)) {
      const rest = part.trim();
      if (rest !== '') segments.push(rest.split(/\s+/));
    }
  }
  return { segments, subs };
}

// 1区間の語の並びが、道具の呼び出しかを調べる。
function isCallSegment(words, depth) {
  if (depth > MAX_DEPTH) return true;

  // 先頭の、変数の代入（X=1）、PowerShell の代入（$x = …）、if などの語を読み飛ばす。
  let i = 0;
  while (i < words.length) {
    if (/^[A-Za-z_]\w*\+?=/.test(words[i]) || KEYWORDS.has(words[i])) i += 1;
    else if (words[i].startsWith('$') && words[i + 1] === '=') i += 2;
    else if (/^\$[\w:]+=/.test(words[i])) {
      // $x=gcloud のように詰めて書いた形は、= の右側をコマンドとして見る。
      return isCallSegment([words[i].slice(words[i].indexOf('=') + 1), ...words.slice(i + 1)], depth + 1);
    } else break;
  }
  if (i >= words.length) return false;

  const name = baseName(words[i]);
  const rest = words.slice(i + 1);
  if (TOOLS.has(name)) return true;

  // command -v gcloud は、場所を調べるだけで、呼び出さない。
  if (name === 'command' && /^-[vV]$/.test(rest[0] || '')) return false;

  if (WRAPPERS.has(name)) {
    return rest.some((_, j) => isCallSegment(rest.slice(j), depth + 1));
  }
  if (name === 'find') {
    const at = rest.findIndex((w) => /^-(exec|execdir|ok|okdir)$/.test(w));
    return at >= 0 && isCallSegment(rest.slice(at + 1), depth + 1);
  }
  if (SHELLS.has(name)) {
    // -c、/c、-Command などの後ろは、引用符なしでも1つのコマンドになる（cmd /c gcloud projects list）。
    const at = rest.findIndex((w) => /^(-[a-z]*c|\/\/?[ck]|-command)$/i.test(w));
    const joined = rest.slice(at + 1).join(' ');
    return [joined, ...rest].some((text) => findCloudCall(text, depth + 1));
  }
  return false;
}

// コマンドの文面に、道具の呼び出しがあるか。名前が文章やパスに出てくるだけでは、当たらない。
function findCloudCall(command, depth = 0) {
  if (depth > MAX_DEPTH) return true;
  const { segments, subs } = splitSegments(stripQuotedHeredocs(command));
  return segments.some((words) => isCallSegment(words, depth))
    || subs.some((text) => findCloudCall(text, depth + 1));
}

// gcloud がログインの情報を保存するフォルダのパスが、文字列に含まれるか。
//   Windows: %APPDATA%\gcloud（$APPDATA、$env:APPDATA、C:\Users\…\AppData\Roaming\gcloud などの書き方）
//   WSL、Linux、macOS: ~/.config/gcloud
//   置き場所を変える環境変数 CLOUDSDK_CONFIG を使った形
// 引用符を取り除き、\ を / にそろえてから調べる。
// (?![\w.-]) は「後ろに名前の続きの文字がない」の意味（gcloud-guard のような別の名前に当てないため）。
function mentionsCredentialFolder(text) {
  const s = text.replace(/["'`]/g, '').replace(/\\/g, '/').replace(/\/{2,}/g, '/').toLowerCase();
  return [
    /appdata[%}]?\/(roaming\/)?gcloud(?![\w.-])/,
    /appdata[%}]?\s+(-childpath\s+)?gcloud(?![\w.-])/, // Join-Path $env:APPDATA gcloud の形
    /\.config\/gcloud(?![\w.-])/,
    /(\$|\$env:|\$\{|\$\{env:|%)cloudsdk_config[%}]?/,
  ].some((pattern) => pattern.test(s));
}

module.exports = { findCloudCall, mentionsCredentialFolder };
