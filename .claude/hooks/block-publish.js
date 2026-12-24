// 実行役（executor）の道具の呼び出しのうち、次の4種類を止める hook のスクリプト。
//   1. 外に出す操作（git push、gh）
//   2. 作業やコミットを消す git の操作（git clean、git reset --hard など）
//   3. 守りの仕組みのファイル（権限の設定、hook のスクリプト、各役の定義）と、その上のフォルダ、
//      Git が無視するファイル（公開しないファイル）の書き込みや参照
//      （外に出す前の検査や権限の設定、実行役自身を止める仕組みを、作業の途中で弱めないため。
//       hook のスクリプトと各役の定義は、相談役が直す）
//   4. Google Cloud の道具（gcloud、bq、gsutil）の呼び出しと、そのログインの情報のフォルダの参照
// この hook は、工程として必ず通す最低限の守りと、うっかりの事故を防ぐためのものである。
// わざと書き方を変えてすり抜ける形（変数でパスを組む、リンクや短い名前を使うなど）までは防がない。
// Claude Code は、Bash・Edit・Write を実行する前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON が渡される。
//   Bash:        tool_input.command にコマンドの文面がある。
//   Edit・Write: tool_input.file_path に書き込み先のパスがある。
// 終了コード 2 で終わると、その操作は実行されず、標準エラーの文が理由として伝わる。
// 終了コード 0 で終わると、何も決めず、通常の権限の流れに任せる。
// このスクリプトは判定だけを行い、渡されたコマンドを実行することはない
// （実行するのは、ファイルが無視されるかを調べる git check-ignore だけ）。

const path = require('path');
const { spawnSync } = require('child_process');

// 捕まえていない例外や、処理されなかった Promise の失敗で、止める側に倒すための受け皿。
// Claude Code は、終了コードが 2 のときだけ操作を止める。
// 想定外の例外で node が落ちると終了コードは 1 になり、操作が止まらずに通ってしまう。
// そこで、どんな異常でも、理由を出して終了コード 2 で終わるようにする。
function failClosed(error) {
  const message = error && error.message ? error.message : String(error);
  console.error('hook の中で想定外の異常が起きたため、止めました: ' + message);
  process.exit(2);
}
process.on('uncaughtException', failClosed);
process.on('unhandledRejection', failClosed);

// Google Cloud の道具の見分け方。読み込みに失敗しても止まるように、上の受け皿のあとで読み込む。
const { findCloudCall, mentionsCredentialFolder } = require('./gcloud-detect.js');

// リポジトリの一番上。このスクリプトの場所（.claude/hooks/）から2つ上。
const REPO_ROOT = path.resolve(__dirname, '..', '..');

// 止めると決めたときに、理由を出して終了コード 2 で終わる。
function block(reason) {
  console.error('止めました: ' + reason);
  process.exit(2);
}

// ---------------------------------------------------------------
// コマンドの文面を、区間と語に分ける
// ---------------------------------------------------------------
// 区間の区切り（; & | 改行 ( ) `）で分け、区間ごとに、空白で分けた語の並びにして返す。
// respectQuotes が true のときは、引用符の中の区切りと空白では分けない（-C "a b" のため）。
// どちらの場合も、引用符そのものは語から取り除く（re''set が reset になる）。
// \ は Windows のパスの区切りなので、ここでは残す。
function splitCommand(command, respectQuotes) {
  const segments = [];
  let words = [];
  let cur = '';
  let inWord = false; // 引用符だけの空の語（''）も、語として数えるための印
  let quote = null;

  const flushWord = () => {
    if (inWord || cur !== '') words.push(cur);
    cur = '';
    inWord = false;
  };
  const flushSegment = () => {
    flushWord();
    if (words.length > 0) segments.push(words);
    words = [];
  };

  for (const ch of command) {
    if (respectQuotes && quote) {
      if (ch === quote) quote = null;
      else cur += ch;
    } else if (ch === '"' || ch === "'") {
      if (respectQuotes) quote = ch;
      inWord = true; // 引用符は取り除く
    } else if (/[;&|\n()`]/.test(ch)) {
      flushSegment();
    } else if (/\s/.test(ch)) {
      flushWord();
    } else {
      cur += ch;
    }
  }
  flushSegment();
  return segments;
}

// ---------------------------------------------------------------
// 1. 外に出す操作（コマンドの文面のどこかに現れたら止める）
// ---------------------------------------------------------------
// \b は単語の区切り。gh は、読み取りも含めて、実行役には使わせない。
const publishRules = [
  // git と push の間に、-C フォルダ などの指定が入る形（git -C x push）も止める。
  // [^;&|]* は「コマンドの区切りを含まない、任意の文字の並び」。
  { pattern: /\bgit\b[^;&|]*\bpush\b/, reason: 'プッシュは、実行役では行いません' },
  { pattern: /(^|[\s;&|(])gh\s/, reason: 'GitHub の操作（gh）は、実行役では行いません' },
];

// ---------------------------------------------------------------
// 2. 作業やコミットを消す git の操作
// ---------------------------------------------------------------
const DESTRUCTIVE_REASON = '作業やコミットを消す操作は、実行役では行いません';

// 長いオプション（--force など）は、git では先頭の何文字かだけでも通る（--forc など）。
// token が full の先頭部分で、min 文字以上なら、そのオプションとみなす。
function isLong(token, full, min) {
  return token.length >= min && full.startsWith(token);
}

// 短いオプションの並び（-df のように1つにまとめた形も含む）に、文字 ch が入っているか。
// 「-」で始まり「--」で始まらない token だけを見る。
function hasShort(token, ch) {
  return /^-[^-]/.test(token) && token.includes(ch);
}

// 語が git の実行ファイルか。パス付き（/usr/bin/git、...\git.exe）でも、
// 最後の名前が git か git.exe なら当たる。
function isGitWord(word) {
  const base = word.split(/[\\/]/).pop().toLowerCase();
  return base === 'git' || base === 'git.exe';
}

// 1区間の語の並びから、git の呼び出しを探し、サブコマンドと、その後ろの引数に分けて返す。
// git でなければ null。
// git と サブコマンドの間の指定（-C フォルダ、-c 設定、--git-dir=… など）は読み飛ばす。
function parseGit(words) {
  const gi = words.findIndex(isGitWord);
  if (gi < 0) return null;
  // 語の中の \ は取り除いて比べる（re\set のような形のため）。
  const tokens = words.slice(gi + 1).map((t) => t.replace(/\\/g, ''));
  let i = 0;
  while (i < tokens.length && tokens[i].startsWith('-')) {
    // 値を次の token にとるオプション。--git-dir=x のように = でつなぐ形は1つの token なので読み飛ばすだけでよい。
    if (/^(-C|-c|--git-dir|--work-tree|--namespace|--exec-path|--super-prefix|--config-env)$/.test(tokens[i])) {
      i += 2;
    } else {
      i += 1;
    }
  }
  if (i >= tokens.length) return null;
  return { sub: tokens[i].toLowerCase(), args: tokens.slice(i + 1) };
}

// git のサブコマンドと引数から、作業やコミットを消す操作かを判定する。
function isDestructiveGit(sub, args) {
  switch (sub) {
    case 'clean':
      // 追跡していないファイルを消す。-n（試しのみ）でも、実行役には使わせない。
      return true;
    case 'reset':
      return args.some((a) => isLong(a, '--hard', 4));
    case 'update-ref':
      // 参照（ブランチなど）の削除。-d / --delete
      return args.some((a) => hasShort(a, 'd') || isLong(a, '--delete', 3));
    case 'reflog':
      return args.includes('expire');
    case 'gc':
      // --prune と --prune=… の両方。--no-prune は先頭が違うので当たらない。
      return args.some((a) => a.startsWith('--prune'));
    case 'branch': {
      const remove = args.some((a) => hasShort(a, 'd') || hasShort(a, 'D') || isLong(a, '--delete', 3));
      // -D は「-d --force」と同じ意味。
      const force = args.some((a) => hasShort(a, 'f') || hasShort(a, 'D') || isLong(a, '--force', 6));
      const forceDelete = args.some((a) => hasShort(a, 'D'));
      return forceDelete || (remove && force);
    }
    default:
      return false;
  }
}

function checkDestructiveGit(command) {
  // 引用符を守る見方と、守らない見方の両方で見る。
  // 守る見方は -C "a b" のような空白入りの指定のため、守らない見方は "…$(git clean)…" のような
  // 引用符の中に入った呼び出しのため。
  for (const respectQuotes of [true, false]) {
    for (const words of splitCommand(command, respectQuotes)) {
      const g = parseGit(words);
      if (g && isDestructiveGit(g.sub, g.args)) block(DESTRUCTIVE_REASON);
    }
  }
}

// ---------------------------------------------------------------
// 3. 守りの仕組みのファイルと、Git が無視するファイル（公開しないファイル）
// ---------------------------------------------------------------
const PROTECTED_REASON = '守りの仕組みのファイルと、公開しないファイルは、実行役では変えません';

// Git が無視しないが、守る対象のファイルの名前（権限の設定、hook のスクリプト、各役の定義）。
// 区切りは \ でも / でもよい。/i は大文字小文字を区別しない指定。[\\/]+ は「\ か / が1つ以上」。
// hooks と agents はフォルダなので、その中のファイルも、フォルダの名前そのものも当たる。
const PROTECTED_NAME_TEXT = /\.claude[\\/]+(settings\.json|hooks|agents)/i;

// 区切りをそろえたパス（normalizeName の結果）が、hook のスクリプトか各役の定義のフォルダ、
// またはその中のファイルか。(^|\/) は「先頭か / のあと」、(\/|$) は「/ が続くか、終わり」。
const GUARD_FOLDER_PATH = /(^|\/)\.claude\/(hooks|agents)(\/|$)/;

// 区切りをそろえたパスが、上のフォルダ .claude そのものか、その直下をまとめて指す形（.claude/* や .claude/{hooks,agents} など）か。
// 上のフォルダを消す・移す・上書きすると、中の守りのファイルもまとめて変わるため。
// まとめて指す語の後ろに、さらにパスが続く形（.claude/{hooks,agents}/x.js など）も当てる。
const GUARD_PARENT_PATH = /(^|\/)\.claude(\/[^/]*[*?[{][^/]*(\/.*)?)?$/;

// パスの文字列を、区切りを / にそろえ、小文字にし、. や .. を整える。
// Windows は末尾の . や空白を無視するので、それも落とす。
function normalizeName(filePath) {
  let p = filePath.replace(/\\/g, '/').toLowerCase();
  p = path.posix.normalize(p);
  return p.replace(/[. ]+$/, '');
}

// Edit・Write の書き込み先が、名前で守るファイルか。
function isProtectedName(filePath) {
  const p = normalizeName(filePath);
  return p.endsWith('.claude/settings.json') || GUARD_FOLDER_PATH.test(p) || GUARD_PARENT_PATH.test(p);
}

// コマンドの中の語が、守りのフォルダ（hooks・agents と、その上の .claude）を指すか。
// 末尾の区切り（.claude/ や .claude\）は落としてから比べる。
function isGuardWord(word) {
  const p = normalizeName(word).replace(/\/+$/, '');
  return GUARD_FOLDER_PATH.test(p) || GUARD_PARENT_PATH.test(p);
}

// パスを、リポジトリの一番上からの相対パス（区切りは /）にする。
// リポジトリの外、またはリポジトリの一番上そのものなら null。
function toRepoRelative(filePath) {
  // Git Bash の /c/... の形を C:/... に直す。
  const p = filePath.replace(/^\/([a-zA-Z])(?=\/|$)/, '$1:');
  const abs = path.resolve(REPO_ROOT, p); // 相対パスは、リポジトリの一番上を基準にする
  const rel = path.relative(REPO_ROOT, abs);
  if (rel === '' || path.isAbsolute(rel) || /^\.\.(?:[\\/]|$)/.test(rel)) return null;
  return rel.replace(/\\/g, '/');
}

// パスが、Git が無視するファイルか。
// git check-ignore -q は、無視されるなら終了コード 0、無視されないなら 1、失敗なら 128 などを返す。
// 戻り値: 'ignored'（無視される）、'tracked'（無視されない、またはリポジトリの外）、'error'（調べられない）。
function ignoreStatus(filePath) {
  const rel = toRepoRelative(filePath);
  if (rel === null) return 'tracked';
  const r = spawnSync('git', ['check-ignore', '-q', '--', rel], {
    cwd: REPO_ROOT,
    timeout: 10000,
    windowsHide: true,
  });
  if (r.error || r.status === null) return 'error';
  if (r.status === 0) return 'ignored';
  if (r.status === 1) return 'tracked';
  return 'error';
}

// Edit・Write の書き込み先を調べる。止めるべきなら block する。
function checkProtectedFile(filePath) {
  if (isProtectedName(filePath)) block(PROTECTED_REASON);
  // 調べられないときは、安全側に倒して止める。
  if (ignoreStatus(filePath) !== 'tracked') block(PROTECTED_REASON);
}

// 語が、パスらしいか。次のどれかに当たれば、パスらしいとみなす。
//   ・/ か \ を含む
//   ・. で始まる
//   ・語の途中に . を含む（リポジトリの一番上のファイルを、名前だけで書いた形。例: foo.md）。
//     ただし、- で始まる語（オプション）は対象にしない。
function looksLikePath(word) {
  if (/[\\/]/.test(word) || word.startsWith('.')) return true;
  return !word.startsWith('-') && word.includes('.');
}

// Bash のコマンドに、守るファイルが出てこないかを調べる（読むだけでも止める）。
function checkProtectedInCommand(command) {
  if (PROTECTED_NAME_TEXT.test(command)) block(PROTECTED_REASON);
  const seen = new Set();
  for (const words of splitCommand(command, true)) {
    for (const word of words) {
      // --opt=パス や リダイレクト（>パス）の形も見るため、= < > でも分ける。
      for (const part of word.split(/[=<>]/)) {
        if (part === '' || !looksLikePath(part) || seen.has(part)) continue;
        seen.add(part);
        if (isGuardWord(part)) block(PROTECTED_REASON);
        if (ignoreStatus(part) !== 'tracked') block(PROTECTED_REASON);
      }
    }
  }
}

// ---------------------------------------------------------------
// 入口
// ---------------------------------------------------------------
let input = '';
process.stdin.on('data', (chunk) => { input += chunk; });
process.stdin.on('end', () => {
  let toolName;
  let toolInput;
  try {
    const parsed = JSON.parse(input);
    toolName = parsed.tool_name;
    toolInput = parsed.tool_input;
    if (typeof toolName !== 'string') throw new Error('tool_name がありません');
  } catch (e) {
    // 入力を読めないときは、安全側に倒して止める
    block('hook の入力を読めませんでした');
  }

  if (toolName === 'Edit' || toolName === 'Write') {
    const filePath = toolInput && toolInput.file_path;
    if (typeof filePath !== 'string') block('hook の入力を読めませんでした');
    checkProtectedFile(filePath);
    process.exit(0);
  }

  if (toolName === 'Bash') {
    const command = toolInput && toolInput.command;
    if (typeof command !== 'string') block('hook の入力を読めませんでした');

    // 引用符と \ を取り除いた形でも、外に出す操作を探す（pu''sh のような形のため）。
    const stripped = command.replace(/["'\\]/g, '');
    for (const rule of publishRules) {
      if (rule.pattern.test(command) || rule.pattern.test(stripped)) block(rule.reason);
    }
    checkDestructiveGit(command);
    checkProtectedInCommand(command);
    // 4. Google Cloud の道具（見るだけの操作も含む）と、ログインの情報のフォルダ。
    //    道具は呼び出しだけを止める（ブランチ名やコミットの文面に名前があるだけでは止めない）。
    if (mentionsCredentialFolder(command)) block('gcloud がログインの情報を保存するフォルダは、実行役では読みません');
    if (findCloudCall(command)) block('Google Cloud の道具（gcloud、bq、gsutil）は、実行役では使いません');
    process.exit(0);
  }

  // Bash・Edit・Write 以外は、このスクリプトの対象ではない
  process.exit(0);
});
