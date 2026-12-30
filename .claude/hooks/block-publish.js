// 実行役（executor）と守りの実装役（guard-editor）の道具の呼び出しのうち、次の3種類を止める hook のスクリプト。
//   1. 外に出す操作（git push、gh）
//   2. 守りの仕組みのファイル（権限の設定、hook のスクリプト、各役の定義、役を順番に動かす手順のプログラム）と、
//      その上のフォルダ、Git が無視するファイル（公開しないファイル）の書き込みや参照
//      （外に出す前の検査や権限の設定、役自身を止める仕組みを、作業の途中で弱めないため）
//   3. 実行役だけ: Git の記録と設定（.git の中、利用者ごとの Git の設定）を直接書き換える操作と、
//      記録に入れないものの一覧（.gitignore）から、行を減らしたり守りを外したりする書き換え
//      （Git の hook や設定から、外のプログラムを動かしたり、公開しないファイルを記録に入れたりしないため）
// ここで見ないもの: 次の2つは、会話全体に掛けた守りが、どの役の操作でも止める（同じ見分けを2か所に置かないため）。
//   作業やコミットを消す Git の操作（git clean、枝の強制削除など）: destructive-guard.js
//   Google Cloud の道具の呼び出しと、そのログインの情報のフォルダの参照: gcloud-guard.js
//   1 の「外に出す操作」は、destructive-guard.js も見るが、わざとここにも残す
//   （あちらが役に通す、見るだけの gh の操作も、この2つの役には使わせないため）。
// どの役かは、役の定義で hook を登録するときに、引数で渡す（executor か guard-editor）。渡されないときと、知らない値は止める。
//   守りの実装役は、エージェントの仕組みを直すときだけに使う役なので、2 の扱いが実行役と違う:
//   書けるのは、自分が動いている、分けた作業フォルダ（git worktree で作ったもの）の、守りの仕組みのファイルと、
//   エージェントの動き方を決めるほかのファイル（CLAUDE.md と、Issue とプルリクエストの雛形）だけで、
//   Bash は、通すと決めた形だけを通す。本来の作業フォルダの守りは、確かめる前の直しが全部の役に効くので、直させない。
//
// 止める形の一覧（細かい見分け方は、下のそれぞれの節にある）:
//   どちらの役も:
//     プッシュと、gh のすべての操作（見るだけのものも）
//     Git が無視するファイルの、書き込みと、コマンドでの参照（読むことも）
//   実行役:
//     守りの仕組みのファイル（.claude/settings.json、.claude/hooks、.claude/agents、.claude/workflows）の書き込みと、
//       コマンドで名前を出すこと（読むことも）。上のフォルダ .claude を、まとめて扱うことも止める
//     Git の記録と設定（.git の中、利用者ごとの .gitconfig と .config/git）の書き込みと、コマンドでの参照（読むことも）
//     git config と git remote は、見るだけ（設定やつなぎ先を変える形を止める）
//     .gitignore は、Edit か Write で行を足すことだけができる。行を減らすこと、無視を取り消す行（! で始まる行）を足すこと、
//       コマンドで名前を出すこと（git の diff や add など、決めた操作のほか）を止める
//     無視するファイルを、強制でコミットの候補に入れること（git add -f）
//   守りの実装役:
//     書けるのは、分けた作業フォルダの中の、.claude/hooks・.claude/agents・.claude/workflows・.github/ISSUE_TEMPLATE の下と、
//       .claude/settings.json・CLAUDE.md・.github/pull_request_template.md だけ
//     使えるコマンドは、次のものだけ: 読むだけのもの（1回に1つ。cd は使えない）、ブランチを切る（git switch -c）、
//       書けるファイルを名前で指定した git add・git rm・git restore --staged・git mv、git commit -m、node --check
//
// この hook は、工程として必ず通す最低限の守りと、うっかりの事故を防ぐためのものである。
// わざと書き方を変えてすり抜ける形（変数でパスを組む、リンクや短い名前を使うなど）までは防がない。
// Claude Code は、Bash・Edit・Write を実行する前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON が渡される。
//   Bash:        tool_input.command にコマンドの文面がある。
//   Edit・Write: tool_input.file_path に書き込み先のパスがある。
// 終了コード 2 で終わると、その操作は実行されず、標準エラーの文が理由として伝わる。
// 終了コード 0 で終わると、何も決めず、通常の権限の流れに任せる。
// このスクリプトは判定だけを行い、渡されたコマンドを実行することはない
// （実行するのは、作業フォルダとファイルの状態を調べる、読むだけの git と、読むだけの守り read-only-bash.js だけ）。

const path = require('path');
const fs = require('fs');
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

// 作業フォルダとパスの見分け方。壊す役の守りと同じものを使う。
// 部品は、読み込みに失敗しても止まるように、上の受け皿のあとで読み込む。
const guardPaths = require('./guard-paths.js');
// コマンドの文面の分け方と、Git の呼び出しの読み方。会話全体の守り（destructive-guard.js）と同じものを使う。
const {
  everySegment, everyCall, commandOf, writesFile, pathsInWord, mayMatchName,
  readGitCall, readOptions, isLongOption, commitMessageIndexes,
} = require('./command-calls.js');

// 登録で渡された役の名前と、止める理由の文に出す呼び名。
// Object.create(null) は、toString などの元からある名前を持たない入れ物（知らない値が、たまたま当たらないようにする）。
const ROLE = process.argv[2];
const ROLE_LABELS = Object.assign(Object.create(null), { executor: '実行役', 'guard-editor': '守りの実装役' });
const ROLE_LABEL = ROLE_LABELS[ROLE];
const IS_GUARD_EDITOR = ROLE === 'guard-editor';

// 止めると決めたときに、理由を出して終了コード 2 で終わる。
function block(reason) {
  console.error('止めました: ' + reason);
  process.exit(2);
}

// ---------------------------------------------------------------
// コマンドの文面を、区間と語に分ける
// ---------------------------------------------------------------
// 区間の区切り（; & | 改行 ( ) `）で分け、区間ごとに、空白で分けた語の並びにして返す。
// 引用符の中の区切りと空白では分けない（"a b/c" のような、空白のあるパスのため）。引用符そのものは語から取り除く。
// \ は Windows のパスの区切りなので、ここでは残す。
// 使うのは「2. 守りの仕組みのファイル」の判定だけ。前からの判定を変えないため、共通の部品（command-calls.js）の
// 分け方には替えていない。
function splitCommand(command) {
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
    if (quote) {
      if (ch === quote) quote = null;
      else cur += ch;
    } else if (ch === '"' || ch === "'") {
      quote = ch;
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
// \b は単語の区切り。gh は、読み取りも含めて使わせない。
const publishRules = [
  // git と push の間に、-C フォルダ などの指定が入る形（git -C x push）も止める。
  // [^;&|]* は「コマンドの区切りを含まない、任意の文字の並び」。
  { pattern: /\bgit\b[^;&|]*\bpush\b/, reason: 'プッシュは、' + ROLE_LABEL + 'では行いません' },
  { pattern: /(^|[\s;&|(])gh\s/, reason: 'GitHub の操作（gh）は、' + ROLE_LABEL + 'では行いません' },
];

// ---------------------------------------------------------------
// 2. 守りの仕組みのファイルと、Git が無視するファイル（公開しないファイル）
// ---------------------------------------------------------------
const PROTECTED_REASON = '守りの仕組みのファイルと、公開しないファイルは、実行役では変えません';
const IGNORED_REASON = '公開しないファイルは、守りの実装役では扱いません';

// Git が無視しないが、守る対象のファイルの名前（権限の設定、hook のスクリプト、各役の定義、役を順番に動かす手順のプログラム）。
// 区切りは \ でも / でもよい。/i は大文字小文字を区別しない指定。[\\/]+ は「\ か / が1つ以上」。
// hooks と agents と workflows はフォルダなので、その中のファイルも、フォルダの名前そのものも当たる。
const PROTECTED_NAME_TEXT = /\.claude[\\/]+(settings\.json|hooks|agents|workflows)/i;

// 区切りをそろえたパス（normalizeName の結果）が、hook のスクリプトか各役の定義か手順のプログラムのフォルダ、
// またはその中のファイルか。(^|\/) は「先頭か / のあと」、(\/|$) は「/ が続くか、終わり」。
const GUARD_FOLDER_PATH = /(^|\/)\.claude\/(hooks|agents|workflows)(\/|$)/;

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

// コマンドの中の語が、守りのフォルダ（hooks・agents・workflows と、その上の .claude）を指すか。
// 末尾の区切り（.claude/ や .claude\）は落としてから比べる。
function isGuardWord(word) {
  const p = normalizeName(word).replace(/\/+$/, '');
  return GUARD_FOLDER_PATH.test(p) || GUARD_PARENT_PATH.test(p);
}

// 役が動いているフォルダと、それが入っている作業フォルダ（どの作業フォルダにも入っていなければ null）。入口で決める。
let roleCwd = null;
let roleFolder = null;

// パスが、Git が無視するファイル（公開しないファイル）か、または調べられないか。
//   書き先が入っている、いちばん内側の作業フォルダを基準に判定する（guard-paths.js の ignoreStatus）。
//   どの作業フォルダにも入っていないパスは、対象にしない。
//   相対の書き方は、役が動いているフォルダと、その作業フォルダの一番上（なければ本来の作業フォルダ）の、両方を基準に読む
//   （コマンドの中の移動は追わないので、どちらかで当たれば止める）。
function isIgnoredOrUnknown(filePath) {
  const bases = [roleCwd, roleFolder === null ? guardPaths.mainWorkFolder() : roleFolder];
  const targets = new Set(bases.map((base) => guardPaths.toAbsolute(base, filePath)));
  return [...targets].some((target) => guardPaths.ignoreStatus(target) !== 'tracked');
}

// 実行役の Edit・Write の書き込み先を調べる。止めるべきなら block する。
function checkProtectedFile(filePath) {
  if (isProtectedName(filePath)) block(PROTECTED_REASON);
  // 調べられないときは、安全側に倒して止める。
  if (isIgnoredOrUnknown(filePath)) block(PROTECTED_REASON);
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
//   守りの実装役は、守りの仕組みのファイルを直す役なので、名前では止めず、Git が無視するファイルだけを見る。
function checkProtectedInCommand(command) {
  if (!IS_GUARD_EDITOR && PROTECTED_NAME_TEXT.test(command)) block(PROTECTED_REASON);
  const seen = new Set();
  for (const words of splitCommand(command)) {
    for (const word of words) {
      // --opt=パス や リダイレクト（>パス）の形も見るため、= < > でも分ける。
      for (const part of word.split(/[=<>]/)) {
        if (part === '' || !looksLikePath(part) || seen.has(part)) continue;
        seen.add(part);
        if (!IS_GUARD_EDITOR && isGuardWord(part)) block(PROTECTED_REASON);
        if (isIgnoredOrUnknown(part)) block(IS_GUARD_EDITOR ? IGNORED_REASON : PROTECTED_REASON);
      }
    }
  }
}

// ---------------------------------------------------------------
// 3. 実行役だけの決まり: Git の記録と設定、記録に入れないものの一覧
// ---------------------------------------------------------------
const GIT_RECORD_REASON = 'Git の記録と設定（.git の中、利用者ごとの Git の設定）は、実行役では直接扱いません';
const GIT_CONFIG_REASON = 'Git の設定と、つなぎ先（git config、git remote）は、実行役では読むだけです';
const GIT_PLACE_REASON = 'Git の記録の場所を、ほかの命令に渡す形（git rev-parse --git-dir などの結果を、そのまま使うか、ファイルに残す形）は、実行役では使えません';
const GIT_ADD_REASON = '記録に入れないファイルを、強制でコミットの候補に入れる操作（git add -f）は、実行役では行いません';
const IGNORE_LIST_REASON = '記録に入れないものの一覧（.gitignore）は、実行役では、Edit か Write で行を足すことだけができます';

// .gitignore の名前が出てきてもよい Git の操作（読むだけのものと、コミットの候補に入れるもの）。
const IGNORE_LIST_GIT = new Set([
  'diff', 'log', 'show', 'status', 'ls-files', 'rev-parse', 'blame', 'grep', 'check-ignore', 'ls-tree', 'cat-file',
  'add', 'stage',
]);

// パスを、区切った名前の並びにする。小文字にし、Windows が無視する終わりの . と空白、: の後ろ（別のデータの流れ）を落とす。
function pathNames(p) {
  return p.replace(/\\/g, '/').toLowerCase().split('/')
    .map((name) => name.split(':')[0].replace(/[. ]+$/, ''))
    .filter((name) => name !== '');
}

// パスを、書かれたままの名前の並びと、つなぎをたどった本当の場所の名前の並びにして返す。
//   相対の書き方は、役が動いているフォルダを基準に読む。
function writtenAndReal(p) {
  return [pathNames(p), pathNames(guardPaths.resolveRealPath(guardPaths.toAbsolute(roleCwd, p)))];
}

// 名前の比べ方。下の2つの判定に渡す。
//   isSameName: 書かれたとおりの名前で比べる。
//   mayExpandTo: シェルが * ? [ ] を名前に展開したときに、当たりうるかを見る。
//     Bash は、. で始まる名前には、書き方も . で始まるときだけ展開する（*.java などを、.git に当てない）。
const isSameName = (name, target) => name === target;
const mayExpandTo = (name, target) => (name.startsWith('.') || !target.startsWith('.')) && mayMatchName(name, target);

// Git の記録か、利用者ごとの Git の設定か。
//   .git という名前のもの（フォルダでも、分けた作業フォルダにあるファイルでも）とその中、.gitconfig、.config/git とその中。
//   名前の全体で比べるので、.gitignore、.gitattributes、.github には当たらない。
function isGitRecord(p, matches = isSameName) {
  return writtenAndReal(p).some((names) => names.some((name, i) => matches(name, '.git') || matches(name, '.gitconfig')
    || (i > 0 && matches(name, 'git') && matches(names[i - 1], '.config'))));
}

// 記録に入れないものの一覧か（最後の名前が .gitignore）。
function isIgnoreList(p, matches = isSameName) {
  return writtenAndReal(p).some((names) => names.length > 0 && matches(names[names.length - 1], '.gitignore'));
}

// 語の、文面に書かれたままの形（source）から、シェルが名前に展開するところだけを残す。
//   引用符の中と、\ の後ろの記号は展開されないので、_ に置き換える（grep ".*" のような、検索の言葉に当てないため）。
function shellPattern(source) {
  return source.replace(/"((?:\\[\s\S]|[^"\\])*)"|'([^']*)'|\\([\s\S])/g,
    (_, double = '', single = '', escaped = '') => (double + single + escaped).replace(/[*?[\]{},]/g, '_'));
}

// 文面を行に分ける。空の行は意味を持たないので除く。改行の書き方の違いは、そろえてから比べる。
function meaningfulLines(text) {
  return text.replace(/\r\n/g, '\n').split('\n').filter((line) => line.trim() !== '');
}

// .gitignore への Edit・Write が、行を足すだけかを確かめる。ちがうときと、比べられないときは block する。
//   ! で始まる行は、無視する決まりを取り消す行なので、増やさせない。
function checkIgnoreListEdit(toolName, toolInput, filePath) {
  const place = guardPaths.resolveRealPath(guardPaths.toAbsolute(roleCwd, filePath));
  // 読めないときの例外は、受け皿が止める側に倒す。
  const before = fs.existsSync(place) ? fs.readFileSync(place, 'utf8').replace(/\r\n/g, '\n') : '';
  let after = null; // 書いたあとの中身。求められなければ null。
  if (toolName === 'Write' && typeof toolInput.content === 'string') after = toolInput.content;
  if (toolName === 'Edit' && typeof toolInput.old_string === 'string' && typeof toolInput.new_string === 'string') {
    const oldText = toolInput.old_string.replace(/\r\n/g, '\n');
    const newText = toolInput.new_string.replace(/\r\n/g, '\n');
    const pieces = oldText === '' ? [] : before.split(oldText);
    if (oldText === '' && before === '') after = newText; // 新しく作る形
    // 置き換える文字が1か所だけか、すべて置き換える指定があるとき。
    else if (pieces.length === 2 || (pieces.length > 2 && toolInput.replace_all === true)) after = pieces.join(newText);
  }
  if (after === null) block(IGNORE_LIST_REASON + '。書いたあとの中身を求められませんでした');

  const beforeLines = meaningfulLines(before);
  const afterLines = meaningfulLines(after);
  // 前の行が、すべて同じ順番で残っているか。後ろの行を順に見て、前の行と同じなら、次の前の行に進む。
  let kept = 0;
  for (const line of afterLines) if (line === beforeLines[kept]) kept++;
  const negations = (lines) => lines.filter((line) => line.startsWith('!')).length;
  if (kept < beforeLines.length || negations(afterLines) > negations(beforeLines)) block(IGNORE_LIST_REASON);
}

// git config が、読むだけの形か。
//   get と list は、操作のすぐ後ろにあるときだけ、読む形とみなす（ほかの場所では、設定の名前や値かもしれないため）。
function isConfigRead(args) {
  const { shorts, longs } = readOptions(args, 'f', ['--file', '--blob', '--type', '--default', '--comment', '--value', '--url']);
  if (longs.some((name) => /^--(?:add|unset|replace|rename|remove|edit)/.test(name)) || shorts.has('e')) return false;
  return args[0] === 'get' || args[0] === 'list' || shorts.has('l')
    || longs.some((name) => ['--get', '--get-all', '--get-regexp', '--list'].includes(name));
}

// git remote が、読むだけの形か（一覧、-v、show、get-url）。
function isRemoteRead(args) {
  const { shorts, longs, rest } = readOptions(args);
  if (rest.length > 0) return rest[0] === 'show' || rest[0] === 'get-url';
  return [...shorts].every((letter) => letter === 'v') && longs.every((name) => name === '--verbose');
}

// 1区間の語に .gitignore が出るとき、その区間が、出てきてもよい Git の操作か。
//   --output（結果をファイルに書き出す指定）が付いた形は、読むだけではない。
function mayMentionIgnoreList(words) {
  if (commandOf(words) !== 'git') return false;
  const [call] = everyCall(words, new Set(['git']));
  const git = readGitCall(call.args);
  return git !== null && IGNORE_LIST_GIT.has(git.sub) && !git.args.some((arg) => arg.startsWith('--out'));
}

// 実行役の Bash のコマンドに、Git の記録と設定を直接扱う形がないかを調べる（読むだけでも止める）。
//   シェルに渡す文字列の中と、置き換えて実行されるところも、同じに見る。
function checkGitRecordsInCommand(command) {
  for (const { words, spans, targets, sources, text, handedOver } of everySegment(command, 'bash')) {
    // 結果が、置き換え（$( … ) など）かパイプで、ほかの命令に渡るか、ファイルに残るか。
    const isUsed = handedOver || writesFile({ words, targets });
    for (const call of everyCall(words, new Set(['git']))) {
      const git = readGitCall(call.args);
      if (git === null) continue;
      // 記録の場所を Git に言わせて、その結果を使う形。単独で場所を見る形と、文字を通すだけの命令に渡す形は通す。
      if (isUsed && git.sub === 'rev-parse'
        && git.args.some((arg) => /^--(?:git-dir|absolute-git-dir|git-common-dir|git-path)(?:=|$)/.test(arg))) block(GIT_PLACE_REASON);
      if (git.sub === 'config' && !isConfigRead(git.args)) block(GIT_CONFIG_REASON);
      if (git.sub === 'remote' && !isRemoteRead(git.args)) block(GIT_CONFIG_REASON);
      if (git.sub === 'add' || git.sub === 'stage') {
        const { shorts, longs } = readOptions(git.args, '', ['--chmod', '--pathspec-from-file']);
        if (shorts.has('f') || longs.some((name) => isLongOption(name, '--force'))) block(GIT_ADD_REASON);
      }
    }
    // コミットの文面は、名前が出るだけで止めないように、見ない。
    const messages = commitMessageIndexes(words);
    // --opt=パス や、文字列の中の書き出し（>パス）の形も見るため、= < > で分け、それぞれの全体を1つのパスとして読む。
    const partsOf = (list) => list.flatMap((word) => word.split(/[=<>]/)).filter((part) => part !== '');
    const seen = words.filter((_, n) => !messages.has(n));
    // 文字列の中の書き出しは、記号の後ろの空白を除いた、初めの語も1つのパスとして読む（su -c '… > パス' のような形のため）。
    //   matchAll は、当たったところをすべて順に渡す。[, name] は、初めのかっこに当たった部分だけを取り出す書き方。
    const inText = seen.flatMap((word) => [...word.matchAll(/>[|&]?\s*["']?([^\s<>;&|()"'`]+)/g)].map(([, name]) => name));
    const read = [...partsOf([...seen, ...sources]), ...inText];
    const written = partsOf(targets);
    // シェルが名前に展開する形（.git* や {a,b}）は、展開したあとに当たりうるかで見る。引用符などが閉じていない文面では、語をそのまま使う。
    const expanded = (list) => partsOf(list.filter((source) => /[*?[{,]/.test(source)).flatMap(pathsInWord));
    const readPatterns = expanded([...sources, ...words
      .map((word, n) => (spans[n] === undefined ? word : shellPattern(text.slice(...spans[n]))))
      .filter((_, n) => !messages.has(n))]);
    const writtenPatterns = expanded(targets);

    if ([...read, ...written].some((p) => isGitRecord(p))
      || [...readPatterns, ...writtenPatterns].some((p) => isGitRecord(p, mayExpandTo))) block(GIT_RECORD_REASON);
    const readsList = read.some((p) => isIgnoreList(p)) || readPatterns.some((p) => isIgnoreList(p, mayExpandTo));
    const writesList = written.some((p) => isIgnoreList(p)) || writtenPatterns.some((p) => isIgnoreList(p, mayExpandTo));
    if (writesList || (readsList && !mayMentionIgnoreList(words))) block(IGNORE_LIST_REASON);
  }
}

// ---------------------------------------------------------------
// 守りの実装役だけの決まり
// ---------------------------------------------------------------
// 書ける場所。作業フォルダの一番上から見た位置で決める（途中に同じ名前を含むだけのパスは当たらない）。
//   記録に入れないものの一覧（.gitignore）と、CI の設定（.github/workflows）は、書かせない。
//   比べやすい形にそろえておくのは、Windows では、比べる相手のパスも小文字にそろうため。
const WRITABLE_FOLDERS = ['.claude/hooks/', '.claude/agents/', '.claude/workflows/', '.github/ISSUE_TEMPLATE/']
  .map(guardPaths.normalizeForCompare);
const WRITABLE_FILES = ['.claude/settings.json', 'CLAUDE.md', '.github/pull_request_template.md']
  .map(guardPaths.normalizeForCompare);
const SCOPE_TEXT = '分けた作業フォルダの .claude/hooks、.claude/agents、.claude/workflows、.github/ISSUE_TEMPLATE の下と、'
  + '.claude/settings.json、CLAUDE.md、.github/pull_request_template.md ';

// 絶対パスの場所が、書ける場所か。
function isInGuardEditorScope(place) {
  const rel = guardPaths.normalizeForCompare(path.relative(roleFolder, place));
  // 名前に .git を含む場所には書かせない（書ける場所の中に、Git の記録の形をしたフォルダを作らせないため）。
  if (rel.split('/').includes('.git')) return false;
  return WRITABLE_FILES.includes(rel)
    || WRITABLE_FOLDERS.some((folder) => rel.startsWith(folder) && rel.length > folder.length);
}

// 守りの実装役が、そのファイルを書いてよいか。だめなら block する。よければ、本当の場所を返す。
function checkGuardEditorTarget(filePath) {
  if (filePath === '' || filePath.includes('\0') || guardPaths.hasWindowsSpecialForm(filePath)) {
    block('この書き方のパスには書けません（' + filePath + '）');
  }
  // 書かれたままの場所と、つなぎをたどった本当の場所の、両方を見る。
  //   本当の場所だけだと、範囲の外にあるつなぎそのものを、git の操作で記録に足したり消したりできるため。
  const written = guardPaths.toAbsolute(roleCwd, filePath);
  const target = guardPaths.resolveRealPath(written);
  if (guardPaths.findWorkFolder(target) !== roleFolder) {
    block('守りの実装役が書けるのは、自分が動いている作業フォルダの中だけです（' + filePath + '）');
  }
  if (!isInGuardEditorScope(written) || !isInGuardEditorScope(target)) {
    block('守りの実装役が書けるのは、' + SCOPE_TEXT + 'だけです（' + filePath + '）');
  }
  if (guardPaths.ignoreStatus(written) !== 'tracked') block(IGNORED_REASON);
  if (fs.existsSync(target) && !fs.statSync(target).isFile()) block('ファイルを1つずつ、名前で指定してください（' + filePath + '）');
  return target;
}

// 守りの実装役の Bash で、読むだけのコマンドのほかに通す形。文面の全体がこの形に当たるものだけを通す（^ と $ は先頭と末尾）。
// ファイルの名前に使える文字を限るのは、シェルの特別な文字や空白を入れさせないため。
// 先頭の (?:[A-Za-z]:/)? は、絶対パスのドライブの指定（C:/）で、あってもなくてもよい。
const PLAIN_PATH = '(?:[A-Za-z]:/)?[A-Za-z0-9._/-]+';
//   ブランチを切る: git switch -c 種別/内容。今のブランチか origin/main から始める。
const SWITCH_FORM = /^git switch(?: --no-track)? -c (?:docs|feat|fix|refactor|chore)\/[a-z0-9-]+(?: origin\/main)?$/;
//   範囲のファイルを、名前で指定して、コミットの候補に入れる（git add）、候補から外す（git restore --staged）、消す（git rm）
const NAMES_FORM = new RegExp('^git (?:add|rm|restore --staged)(?: --)?((?: ' + PLAIN_PATH + ')+)$');
//   範囲のファイルの名前を変える: git mv 元 先
const MOVE_FORM = new RegExp('^git mv(?: --)?((?: ' + PLAIN_PATH + '){2})$');
//   読むだけの Git の操作のうち、読むだけの守りの一覧にないもの: 今のブランチの名前、作業フォルダの一覧、2つの枝の分かれた元
//   (?!-) は「次の文字が - でない」の意味で、名前のところに指定（-- で始まる語など）を入れさせない。
const GIT_READ_FORM = /^git (?:branch --show-current|worktree list(?: --porcelain)?|merge-base(?: (?!-)[A-Za-z0-9._\/-]+){2})$/;
//   コミット: git commit -m '…' を1つ以上。文は引用符で囲む。二重引用符の中では、シェルが展開する $ と ` と \ を使わせない。
const COMMIT_FORM = /^git commit(?: -m (?:'[^']*'|"[^"$`\\]*"))+$/;
//   スクリプトの構文の確かめ: node --check 名前（プログラムは実行されない）
const SYNTAX_FORM = new RegExp('^node --check (' + PLAIN_PATH + '\\.js)$');

//   読むだけのコマンド: 先頭が、読むだけのコマンドの名前そのもので、; と & と || を含まない（引用符の中にあっても止める）。
//   \|(?!\|) は「後ろに | が続かない |」の意味で、結果を次のコマンドに渡す1つの | だけを通す。
//   中身の確かめは、読むだけの守り（read-only-bash.js）で行う。
const READ_ONLY_FORM = /^(?:git|grep|ls|cat|head|tail|wc|cut|diff)(?: (?:[^;&|]|\|(?!\|))*)?$/;
const GUARD_EDITOR_BASH_TEXT = '守りの実装役の Bash で使えるのは、読むだけのもの（1回に1つ。cd は使えません）、ブランチを切る、'
  + '範囲のファイルの git add・git mv・git rm・git restore --staged、git commit -m、node --check だけです。';

// 守りの実装役の Bash を確かめる。通すときは、終了コード 0 で終わる。
function checkGuardEditorCommand(rawInput, command) {
  if (SWITCH_FORM.test(command) || COMMIT_FORM.test(command) || GIT_READ_FORM.test(command)) process.exit(0);
  const moved = MOVE_FORM.exec(command);
  const named = moved || NAMES_FORM.exec(command);
  if (named) {
    const names = named[1].trim().split(' ');
    if (names.some((name) => name.startsWith('-'))) block('この git の操作には、ファイルの名前だけを渡してください');
    const targets = names.map(checkGuardEditorTarget);
    // 名前を変えるときは、先に同じ名前のものがあれば止める（上書きさせないため）。
    if (moved && fs.existsSync(targets[1])) block('git mv の先に、同じ名前のファイルがあります（' + names[1] + '）');
    process.exit(0);
  }
  const syntax = SYNTAX_FORM.exec(command);
  if (syntax && !syntax[1].startsWith('-')) {
    checkGuardEditorTarget(syntax[1]);
    process.exit(0);
  }
  // 読むだけのコマンドも、1回に1つだけにし、別のフォルダへ移る形（cd）は通さない。
  //   存在理由: この役はファイルを作れるので、Git の記録の形をしたフォルダを作り、そこへ移って Git を動かすと、
  //   そのフォルダの Git の設定で、外のプログラムを動かせるため。別の作業フォルダへ移ってから動く形も、ここで防ぐ。
  if (!READ_ONLY_FORM.test(command)) block(GUARD_EDITOR_BASH_TEXT);
  // それ以外は、検証役と同じ読むだけの守りに同じ入力を渡し、その判定に従う（同じ決まりを2か所に書かないため）。
  const readOnly = spawnSync(process.execPath, [path.join(__dirname, 'read-only-bash.js')], {
    input: rawInput, encoding: 'utf8', timeout: 10000, windowsHide: true,
  });
  if (readOnly.error || readOnly.status === null) block('読むだけの守りを動かせませんでした');
  if (readOnly.status === 0) process.exit(0);
  // 読むだけの守りが止めた理由を、そのまま伝える。0 と 2 のほかの終わり方も止める側に倒す。
  block(GUARD_EDITOR_BASH_TEXT + (readOnly.stderr || '').trim());
}

// ---------------------------------------------------------------
// 入口
// ---------------------------------------------------------------
let input = '';
process.stdin.on('data', (chunk) => { input += chunk; });
process.stdin.on('end', () => {
  if (ROLE_LABEL === undefined) block('どの役の守りかが、登録で渡されていません');
  let toolName;
  let toolInput;
  let cwd;
  try {
    const parsed = JSON.parse(input);
    toolName = parsed.tool_name;
    toolInput = parsed.tool_input;
    cwd = parsed.cwd;
    if (typeof toolName !== 'string') throw new Error('tool_name がありません');
  } catch (e) {
    // 入力を読めないときは、安全側に倒して止める
    block('hook の入力を読めませんでした');
  }

  if (typeof cwd !== 'string' || !path.isAbsolute(cwd)) block('役が動いているフォルダが分かりませんでした');
  roleCwd = cwd;
  roleFolder = guardPaths.findWorkFolder(cwd);
  // 守りの実装役は、本来の作業フォルダでは動かさない。
  if (IS_GUARD_EDITOR && (roleFolder === null || roleFolder === guardPaths.mainWorkFolder())) {
    block('守りの実装役は、分けた作業フォルダの中だけで動きます');
  }

  if (toolName === 'Edit' || toolName === 'Write') {
    const filePath = toolInput && toolInput.file_path;
    if (typeof filePath !== 'string') block('hook の入力を読めませんでした');
    if (IS_GUARD_EDITOR) checkGuardEditorTarget(filePath);
    else {
      checkProtectedFile(filePath);
      if (isGitRecord(filePath)) block(GIT_RECORD_REASON);
      if (isIgnoreList(filePath)) checkIgnoreListEdit(toolName, toolInput, filePath);
    }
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
    checkProtectedInCommand(command);
    if (!IS_GUARD_EDITOR) checkGitRecordsInCommand(command);
    if (IS_GUARD_EDITOR) checkGuardEditorCommand(input, command);
    process.exit(0);
  }

  // 登録の matcher は Bash|Edit|Write なので、ほかの道具はここに来ない。
  // 守りの実装役は、想定していない道具を止める。実行役は、前からの扱い（対象にしない）を変えない。
  if (IS_GUARD_EDITOR) block('想定していない道具です（' + toolName + '）');
  process.exit(0);
});
