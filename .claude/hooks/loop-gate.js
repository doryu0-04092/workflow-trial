// 役の確かめを順番に回す仕組みの、道具を使う前の hook（PreToolUse）。
// 存在理由: 決めた順番と条件を、役への頼み方ではなく、機械で守らせるため。見るのは、次の5つ。
//   1. 記録の置き場所（agent-loop/）への直接の書き込みを、だれの操作でも止める。
//   2. この仕組みのスクリプトを、決めた形のほかで動かすことと、本来の作業フォルダの一番上のほかで動かすことを止める。
//      役には、決めた形でも動かさせない。責任者の許可が要る操作では、確認の画面を出す。まとめて取る許可と登録では、
//      画面を出す前に一覧を確かめ、載せられないものがあれば、画面を出さずに止める（載せてよいものは loop-permit.js）。
//   3. 役が依頼票を読んだときに、役と依頼票を結び付ける（入口）。確かめる役は、要る結果がそろうまで待たせるか、止める。
//   4. 依頼票を読んでいない役が、依頼票のある作業フォルダと枝に書くことと、回数の上限に達したあとに作る役が書くことを止める。
//   5. 相談役が外に出す前（プッシュとプルリクエストの作成）に、合格の記録がそろっているかを確かめる。
//      送り先が origin でないものは、合格の記録があっても、依頼票が1つもなくても止める。
//      守りの仕組みのファイル、CLAUDE.md、GitHub の CI の設定のどれかが変わる変更は、合格の記録があっても、確認の画面を出す。
//
// 標準入力に JSON（tool_name、tool_input、cwd、役の中なら agent_id と agent_type）が渡される。返し方は次のとおり。
//   終了コード 2: 止める（理由は標準エラー）
//   標準出力の JSON の "ask": 確認の画面を出す
//   何も出さず終了コード 0: 何も決めない（ほかの守りの判定に任せる）
// 異常が起きたとき、記録が読めないとき、Git が動かないときは、止める側に倒す。
//   依頼票が1つもないときは、ふつうの操作では Git も記録も見ないので、止まらない。
// わざと書き方を変えてすり抜ける形と、役が動かすプログラムの中身は見ない（ほかの守りと同じ考え方）。

'use strict';

const path = require('path');

// 止める理由を標準エラーに書いて、終了コード 2 で終わる。
function block(reason) {
  console.error('止めました: ' + reason);
  process.exit(2);
}

// どんな異常でも、理由を書いて終了コード 2 で終わるようにする。ほかの部品の読み込みに失敗したときも効くように、先に置く。
function failClosed(error) {
  block('確かめの順番の守りの中で想定外の異常が起きました: ' + (error && error.message ? error.message : String(error)));
}
process.on('uncaughtException', failClosed);
process.on('unhandledRejection', failClosed);

const fs = require('fs');
const { spawnSync } = require('child_process');
const { everySegment, findCalls, readGitCall, isLongOption, commitMessageIndexes, mayMatchName } = require('./command-calls.js');
const { normalizeForCompare, isInside, resolveRealPath, toAbsolute, findWorkFolder } = require('./guard-paths.js');
const { commonDir, runGit, git, splitNul, resolveCommit, headOf, leftoverTests, factsOf } = require('./loop-diff.js');
const {
  RUN_TEXT, ROLE_TEXT, sleep, storeDir, loadShared, branchList, openBinding, bind, abandonedBreakers, roleOf, addToIssue, loadIssue,
  isFresh, usableReports, waitingSerious, openMismatches, cleanBreakerReport, latestStart, runResult, lackingForRelease, writeNow,
} = require('./loop-store.js');
const { takeSnapshot, compareSnapshot } = require('./loop-snapshot.js');
const { startRun } = require('./loop-ci.js');

// 入口で、手元の CI と検索の終わりを待つ時間の上限（ミリ秒）。
const WAIT_LIMIT = 7 * 60 * 1000;

const COMMAND_TOOLS = new Set(['Bash', 'PowerShell', 'Monitor']);
const WRITE_TOOLS = new Set(['Edit', 'Write', 'MultiEdit', 'NotebookEdit']);

// "ask" を返す。標準出力には、この JSON だけを出す。
function ask(permissionDecisionReason) {
  process.stdout.write(JSON.stringify({
    hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: 'ask', permissionDecisionReason },
  }));
}

// ---------------------------------------------------------------
// コマンドの文面を読む
// ---------------------------------------------------------------

// コマンドの文面を、判定に使う形にまとめる。
//   segments: 区間の並び（読めなければ null）。words: コミットの文面を除いた語と、書き出し先・読み込み元の並び。
//   isReadOnly: 読むだけのコマンドか（要るときだけ調べる）。
function readCommand(tool, command) {
  let segments = null;
  try {
    segments = [...everySegment(command, tool === 'PowerShell' ? 'powershell' : 'bash')];
  } catch (e) {
    // 入れ子が深すぎるなど。下の words は、空白で分けただけのものにする。
  }
  const words = segments === null ? command.split(/\s+/) : segments.flatMap((segment) => {
    const messages = commitMessageIndexes(segment.words);
    return [...segment.words.filter((w, i) => !messages.has(i)), ...segment.targets, ...segment.sources];
  });
  // ヒアドキュメントの本文は、区間に入らないことがある。本文を読むプログラムが動くかもしれないので、文面の全体も見る。
  if (command.includes('<<')) words.push(command);
  let readOnly = null;
  const isReadOnly = () => {
    if (readOnly === null) readOnly = tool === 'PowerShell' ? isReadOnlyPowerShell(command, segments) : isReadOnlyBash(command);
    return readOnly;
  };
  return { tool, command, segments, words, isReadOnly };
}

// 読むだけのコマンドか（Bash）。検証役と同じ、読むだけの守りの判定を使う。
function isReadOnlyBash(command) {
  const result = spawnSync(process.execPath, [path.join(__dirname, 'read-only-bash.js')], {
    input: JSON.stringify({ tool_input: { command } }), encoding: 'utf8', timeout: 10000, windowsHide: true,
  });
  if (result.error || result.status === null) throw new Error('読むだけの守りを動かせません');
  return result.status === 0;
}

// 読むだけのコマンドか（PowerShell）。決めた命令だけで、書き出し、変数、まとまりのないもの。
//   命令は、書かれたままの名前で比べる。場所や拡張子の付いたもの（./cat.ps1 など）は、同じ名前の別のプログラムなので、読むだけとみなさない。
const POWERSHELL_READERS = new Set([
  'get-content', 'gc', 'cat', 'type', 'get-childitem', 'gci', 'ls', 'dir', 'select-string', 'test-path',
  'get-item', 'select-object', 'measure-object', 'sort-object', 'format-list', 'format-table', 'convertfrom-json',
]);
function isReadOnlyPowerShell(command, segments) {
  return segments !== null && !/[{}$&>()`]/.test(command) && segments.every(({ words }) => POWERSHELL_READERS.has((words[0] || '').toLowerCase()));
}

// ---------------------------------------------------------------
// 1. 記録の置き場所
// ---------------------------------------------------------------

// 語の中に、記録の置き場所の名前があるか。名前の全体が同じときだけ当てる（枝の名前などの一部に当てないため）。
//   .git の下を、* などでまとめて指す形も当てる（inGit: 文面のどこかに .git の名前があるか、今いるフォルダが .git の中か）。
function namesStore(word, inGit) {
  return nameParts(word).some((part) => part === 'agent-loop' || (inGit && (/^\*+$/.test(part) || mayMatchName(part, 'agent-loop'))));
}
function nameParts(word) {
  return word.toLowerCase().split(/[\\/\s"'`=,:;(){}<>|&]+/);
}

function checkStoreCommand(call, cwd) {
  const here = resolveRealPath(cwd);
  // .git の中にいるときは、文面に .git の名前が出ない。相対の書き方で、.git の全体を指す形（. や ..）も、記録を含むので当てる。
  const isHereInGit = isInside(commonDir(), here);
  const pointsAtGit = (word) => word !== '' && normalizeForCompare(toAbsolute(here, word)) === normalizeForCompare(commonDir());
  const inGit = isHereInGit || call.words.some((word) => nameParts(word).includes('.git'));
  const isNamed = call.words.some((word) => namesStore(word, inGit) || (isHereInGit && pointsAtGit(word)));
  if (!isNamed && !isInside(storeDir(), here)) return;
  if (!call.isReadOnly()) block('確かめの記録の置き場所（agent-loop）は、読むだけにしてください。書くのは、決めた仕組みだけです');
}

function checkStoreFile(file) {
  // Windows では、名前の終わりの . や空白、: の後ろが無視されるので、名前の頭が同じものも、記録の置き場所とみなす。
  const real = normalizeForCompare(resolveRealPath(file));
  const store = normalizeForCompare(storeDir());
  if (real === store || (real.startsWith(store) && /^[/. :]/.test(real.slice(store.length)))) {
    block('確かめの記録の置き場所（agent-loop）には、だれも直接書けません。書くのは、決めた仕組みだけです');
  }
}

// ---------------------------------------------------------------
// 2. この仕組みのスクリプト
// ---------------------------------------------------------------

// この仕組みの部品の名前。node は、動かすファイルと読み込むファイルの拡張子を省けるので、.js のない形も当てる。
//   .js のない形は、名前の全体が同じときだけ当てる。(?<!…) と (?!…) は、「前に…がない」「後ろに…がない」の意味。
//   当てないもの: 試験のファイル（loop-permit.test.js）、名前の一部が同じもの（90-loop-gate）、種別のすぐ後ろに書いた枝の名前（fix/loop-gate）。
const LOOP_PART = 'loop-(?:cli|ci|store|diff|snapshot|gate|finish|permit)';
const LOOP_SCRIPT = new RegExp(LOOP_PART + '\\.js|(?<![\\w-]|\\b(?:docs|feat|fix|refactor|chore)/)' + LOOP_PART + '(?![\\w.-])', 'i');
// 相談役が使う、単独の決まった形。引数は、つなぎ、変数、置き換え、引用符を含まない語だけ。
const CLI_FORM = /^node \.claude\/hooks\/loop-cli\.js((?: [\w./:@+-]+)+)$/;
// スクリプトのファイルを、動かさずに扱う Git の操作。
const FILE_GIT = new Set(['add', 'commit', 'mv', 'rm', 'restore', 'diff', 'show', 'log', 'status', 'ls-files', 'blame', 'grep']);

const ACCEPT_TEXT = {
  security: 'セキュリティ確認役の「問題あり」か「要確認」を、直さずに通すこと',
  search: '公開してはいけないものの検索で見つかり、責任者に聞くとされたものを、そのまま通すこと',
  breaker: '壊す役が決めた場所のほかを変えたものを元に戻したとして、壊す役を動かし直すこと',
};

// 「重大な欠陥」を通す許可の説明。どの役の、何回目の報告のものかを、記録から読んで入れる（何を許すのかが、画面で分かるように）。
//   許可を待っているものがなければ、許すものがないので止める。
function seriousText(issue) {
  const state = loadIssue(issue);
  const waiting = waitingSerious(state, headOf(state.ticket.folder).commit);
  if (waiting.length === 0) block('今のコミットには、許可を待っている「重大な欠陥」の報告がありません');
  const names = new Set(waiting.map((r) => ROLE_TEXT[r.data.role] + '（' + r.data.round + '回目）'));
  return [...names].join('、') + 'が報告した「重大な欠陥」を、直さずに通すこと';
}

// まとめて取る許可か登録の一覧を、画面に出す文にする。載せられないものがあれば、画面を出さずに止める。
//   部品をここで初めて読み込むのは、許可の部品が壊れても、ほかの判定を止めないため。
function listText(kind, { work, file, hash }, cwd) {
  const { readList, itemText } = require('./loop-permit.js');
  const { items, problems } = readList(kind, { work, hash, file: toAbsolute(cwd, file || '') });
  if (problems.length > 0) block('この一覧は、全体が許可できません（確認の画面は出していません）。理由:\n' + problems.join('\n'));
  return '見るだけの操作の結果（アプリの設定や記録の中身）は、確認なしで会話に出ます。\n'
    + items.map((item, n) => (n + 1) + '. ' + itemText(item)).join('\n')
    + '\n許すのは、上の ' + items.length + ' 件と一字一句同じコマンドだけで、使えるのは相談役だけです';
}

// 確認の画面を出す操作と、何を許すことになるかの説明。ほかの操作（取り消しなど）は、何も決めない。
const CONFIRM_TEXT = {
  permit: ([work, file, hash], cwd) => '作業「' + work + '」のために、下の操作を、それぞれ決めた回数まで、確認の画面を出さずに行うことを許します。'
    + '24時間たつか、作業の記録を片付けるか、取り消すと、使えなくなります。' + listText('permit', { work, file, hash }, cwd),
  register: ([file, hash], cwd) => '下の見るだけの操作を、このプロジェクトに登録し、取り消すまで、作業をまたいで何回でも、確認の画面を出さずに行うことを許します。'
    + listText('register', { file, hash }, cwd),
  change: ([issue]) => '#' + issue + ' の依頼の内容（完了条件や、直してよいファイルなど）を、作業の途中で変えることを許します。変える前の結果と合格は使えなくなり、回数は引き継ぎます',
  extend: ([issue]) => '#' + issue + ' の、合格にならなかった回数の上限を1つ延ばし、AI にもう1周直させることを許します',
  accept: ([issue, what]) => '#' + issue + ' で、' + (what === 'serious' ? seriousText(issue)
    : ACCEPT_TEXT[what] || '決めていない種類のもの（' + what + '）を通すこと') + 'を許します。' + (what === 'breaker'
    ? '効くのは、これまでに見つかった食い違いのすべてです（今のコミットのものに限りません。このあとに見つかるものには効きません）'
    : '効くのは、今のコミットと今の依頼の内容だけです'),
  repair: ([issue]) => (issue === 'shared' ? '作業をまたぐ' : '#' + issue + ' の') + '壊れた記録を別の場所に残して、作り直すことを許します。結果と合格は引き継がず、'
    + (issue === 'shared' ? 'まとめて取った許可と登録もすべて' : 'この作業でまとめて取った許可も') + '取り消し、読めない記録があれば、回数は上限に達したものとして扱います',
  close: ([issue, number]) => '#' + issue + ' の確かめの記録を、終わった作業として片付けることを許します。動くのは、プルリクエスト（' + number
    + '）がマージ済みで、枝とコミットが合格したものと同じときだけです。片付けると、結果、合格、回数は引き継がれず、この作業の枝に関わる止め方と、この作業でまとめて取った許可もなくなります',
  'search-program': ([program, ...files]) => '公開してはいけないものを探すプログラムとして ' + program + (files.length > 0 ? '（一緒に読むファイル: ' + files.join('、') + '）' : '') + ' を登録し、これからの確かめで動かすことを許します',
};

// 決めた形で動くのが、本来の作業フォルダの一番上の loop-cli.js か。
//   決めた形は相対の書き方なので、どの写しが動くかは、今いるフォルダ（cwd）で変わる。記録は作業フォルダどうしで共有するので、
//   確かめの済んだ、本来の作業フォルダのものだけに書かせる。場所を求められないときは false（止める側に倒す）。
function isMainScript(cwd) {
  const name = path.join('.claude', 'hooks', 'loop-cli.js');
  const script = path.join(cwd, name);
  if (!path.isAbsolute(cwd) || !fs.existsSync(script)) return false;
  // 共有の Git の記録（.git）があるフォルダが、本来の作業フォルダの一番上。
  const wanted = path.join(path.dirname(commonDir()), name);
  return normalizeForCompare(resolveRealPath(script)) === normalizeForCompare(resolveRealPath(wanted));
}

// この仕組みのスクリプトの名前がある文面を調べる。決めた形なら true（ほかの確かめは要らない）。
function checkLoopScript(call, cwd, isAgent) {
  if (!call.words.some((word) => LOOP_SCRIPT.test(word))) return false;
  const form = call.tool === 'Monitor' ? null : CLI_FORM.exec(call.command);
  if (form !== null) {
    if (isAgent) block('確かめの記録を動かすコマンド（loop-cli.js）は、相談役だけが使えます');
    if (!isMainScript(cwd)) block('loop-cli.js は、本来の作業フォルダの一番上でだけ動かせます。本来の作業フォルダの一番上に移ってから、もう一度打ってください');
    const [operation, ...args] = form[1].trim().split(' ');
    if (Object.hasOwn(CONFIRM_TEXT, operation)) ask(CONFIRM_TEXT[operation](args, cwd) + '。行ってよいか確認してください');
    return true;
  }
  if (call.isReadOnly() || handlesFileOnly(call)) return false;
  return block('確かめの仕組みのスクリプトを動かせるのは、相談役の「node .claude/hooks/loop-cli.js 操作 引数」の形だけです'
    + '（ほかのコマンドとつなぐ形、変数、置き換え、引用符は使えません）');
}

// スクリプトを動かさずに、ファイルとして扱うだけの文面か（Git に足すなどと、構文の確かめ）。1つの命令だけのとき。
function handlesFileOnly({ command, segments }) {
  if (segments === null || segments.length !== 1 || command.includes('<<') || segments[0].targets.length > 0) return false;
  const { words } = segments[0];
  if (words[0] === 'node') return words[1] === '--check' && words.length === 3;
  if (words[0] !== 'git') return false;
  const { sub, at } = readGitCall(words.slice(1)) || {};
  return at === 1 && FILE_GIT.has(sub);
}

// ---------------------------------------------------------------
// 3. 役の入口
// ---------------------------------------------------------------

// 役が Read で開くファイルが、依頼票なら、その Issue の番号を返す。ちがえば null。
function ticketIssue(file) {
  if (!/[\\/]ticket\.json$/i.test(file)) return null;
  const real = resolveRealPath(file);
  if (!isInside(storeDir(), real)) return null;
  const found = /^(\d+)[\\/]ticket\.json$/i.exec(path.relative(storeDir(), real));
  return found === null ? null : Number(found[1]);
}

// 手元の CI と検索のうち、kinds のものが終わるまで待って、いちばん新しい状態を返す。待っても終わらなければ止める。
function waitForRuns(issue, commit, kinds) {
  const deadline = Date.now() + WAIT_LIMIT;
  for (;;) {
    const state = loadIssue(issue);
    if (!kinds.some((kind) => runResult(state, commit, kind).status === 'running')) return state;
    if (Date.now() > deadline) block('手元の CI か検索が、待つ時間の上限までに終わりませんでした。相談役に返してください');
    sleep(1000);
  }
}

// 役が依頼票を読むときの確かめと、結び付け。
function enter({ role, agentId, agentType, issue, cwd }) {
  const shared = loadShared();
  let state = loadIssue(issue);
  const { ticket } = state;
  if (!branchList(shared).some((entry) => entry.issue === state.issue && entry.branch === ticket.branch)) block('依頼票と枝の対応の記録がありません。相談役に返してください');
  const open = openBinding(agentId, shared);
  if (open !== null && open.issue === state.issue) return; // 同じ依頼票の読み直し
  if (open !== null) block('1つの役が、2つの依頼票を同時に扱うことはできません');

  if (state.atLimit) block('合格にならなかった回数が、上限（' + state.limit + '回）に達しています。続けるには、責任者の許可が要ります。相談役に返してください');
  if (openMismatches(state).length > 0) block('壊す役が、決めた場所のほかを変えた記録が残っています。元に戻して、責任者の許可が出るまで、どの役も始められません。相談役に返してください');
  const facts = factsOf(ticket.folder, state.base);
  if (facts.branch !== ticket.branch) block('依頼票の作業フォルダが、依頼票の枝（' + ticket.branch + '）にいません。相談役に返してください');
  if (role === 'maker' && agentType !== ticket.maker) block('この作業の作る役は ' + ticket.maker + ' です');
  if (role === 'maker' || role === 'breaker') {
    const here = findWorkFolder(path.resolve(cwd));
    if (here === null || normalizeForCompare(here) !== normalizeForCompare(ticket.folder)) {
      block('動いているフォルダが、依頼票の作業フォルダと違います。会話の本体が作業フォルダに入ってから始めてください。相談役に返してください');
    }
  }
  if (role !== 'maker') state = checkResults(role, state, facts);
  if (role === 'breaker') checkBeforeBreaker(state, facts, shared);

  const snapshot = role === 'breaker' ? takeSnapshot(state, ticket.folder) : null;
  const binding = bind(agentId, {
    role, agentType, issue: state.issue, ticket: state.ticketId, base: state.base,
    folder: ticket.folder, branch: ticket.branch, commit: facts.commit, round: state.round,
  });
  if (snapshot !== null) addToIssue(state.issue, 'snapshots', { binding: binding.id, snapshot });
  writeNow(state, facts);
}

// 確かめる役が始まる前に、要る結果がそろっているかを見る。まだ始まっていない手元の CI と検索は、ここで始める。
//   戻り値は、待ったあとの、いちばん新しい状態。
function checkResults(role, before, facts) {
  if (facts.files.length === 0) block('比べる元からの差分が空なので、確かめるものがありません。相談役に返してください');
  if (role === 'breaker') return before;
  if (latestStart(before, facts.commit).number === 0) {
    const reason = startRun(before, facts);
    if (reason !== null) block(reason + '。相談役に返してください');
  }
  const state = waitForRuns(before.issue, facts.commit, role === 'verifier' ? ['ci', 'search'] : ['search']);
  const status = (kind) => runResult(state, facts.commit, kind).status;
  if (!['none', 'hits'].includes(status('search'))) {
    block('公開してはいけないものの検索が、結果を出せていません（' + RUN_TEXT[status('search')] + '）。相談役に返してください');
  }
  if (role !== 'verifier') return state;
  if (!['success', 'failure', 'timeout'].includes(status('ci'))) {
    block('手元の CI の結果がありません（' + RUN_TEXT[status('ci')] + '）。相談役に返してください');
  }
  if (!usableReports(state, facts.commit, 'security').some((r) => isFresh(state, facts.commit, r))) {
    block('セキュリティ確認役の、今の内容についての結果がまだありません。相談役に返してください');
  }
  if (facts.breaker.needed && !cleanBreakerReport(state, facts.commit)) {
    block('壊す役の、今の内容についての結果がまだありません。相談役に返してください');
  }
  return state;
}

// 壊す役が始まる前の確かめ。
function checkBeforeBreaker(state, facts, shared) {
  const { folder } = state.ticket;
  const left = leftoverTests(folder);
  if (left.length > 0) block('src/test/ の下に、記録に入っていないファイルが残っています: ' + left.slice(0, 10).join('、') + '。相談役に返してください');
  // 前の壊す役が、終わりの確かめを通らずに消えていたら、そのときの控えと今を比べる。
  // コミットが進んでいるときは、作る役の変更と見分けられないので比べない。
  for (const { data, finish } of abandonedBreakers(state, shared)) {
    const before = state.ofKind('snapshots').find((r) => r.data.binding === data.id);
    const mismatch = before !== undefined && data.commit === facts.commit ? compareSnapshot(state, folder, before.data.snapshot) : [];
    addToIssue(state.issue, 'reports', {
      role: 'breaker', agentType: data.agentType, round: data.round, commit: data.commit, ticket: data.ticket, base: data.base,
      usable: false, reason: '終わりの確かめを通らずに終わった', serious: false, mismatch, tests: [],
    });
    finish();
    if (mismatch.length > 0) block('前の壊す役が、決めた場所のほかを変えています: ' + mismatch.slice(0, 10).join('、') + '。相談役に返してください');
  }
}

// ---------------------------------------------------------------
// 4. 役の書き込み
// ---------------------------------------------------------------

// フォルダの、今の枝。フォルダがなければ null、読めなければ undefined。
function branchAt(folder) {
  if (!fs.existsSync(folder)) return null;
  try {
    return headOf(folder).branch;
  } catch (e) {
    return undefined;
  }
}

// 役の操作が触れる場所を集める。戻り値は { places: 絶対パスの並び, isClear: 文面から場所が決まるか }。
//   cd と -C の後ろは、ほかの相対の名前の基準にもなるので、両方の基準で見る。
function touchedPlaces(call, cwd) {
  const isMove = (word) => /^(?:cd|pushd|set-location|sl|-C)$/i.test(word || '');
  const bases = [cwd, ...call.words.filter((w, i) => isMove(call.words[i - 1])).map((w) => toAbsolute(cwd, w))];
  // 変数、置き換え、ホームの ~、フォルダの名前の * などは、文面からは場所が決まらない。
  const isClear = call.segments !== null && !call.words.some((w) => /[$`]|^~|%\w+%|[*?[][^\\/]*[\\/]/.test(w));
  const names = call.words.map((w) => w.replace(/^-{1,2}[\w-]+=/, '')).filter((w) => w !== '' && !w.startsWith('-') && !/[\n\0]/.test(w));
  return { places: [...bases, ...bases.flatMap((base) => names.map((name) => toAbsolute(base, name)))], isClear };
}

// 役の、書くかもしれない操作を確かめる。target は、{ file }（書き込みの道具）か { call }（コマンド）。
function checkRoleWrite({ agentId, role, cwd, file, call }) {
  const shared = loadShared();
  const entries = branchList(shared);
  if (entries.length === 0) return; // 依頼票が1つもない
  if (call !== undefined && call.isReadOnly()) return;
  const binding = openBinding(agentId, shared);
  const states = entries.map((entry) => loadIssue(entry.issue));

  const own = binding === null ? undefined : states.find((state) => state.issue === binding.issue);
  if (role === 'maker' && own !== undefined && own.atLimit) {
    block('合格にならなかった回数が、上限（' + own.limit + '回）に達しています。続けるには、責任者の許可が要ります。作業を止めて、相談役に返してください');
  }

  const { places, isClear } = call === undefined ? { places: [cwd, file], isClear: true } : touchedPlaces(call, cwd);
  const folders = [...new Set(places.map((place) => findWorkFolder(path.resolve(place))).filter((folder) => folder !== null))];
  const branches = folders.map(branchAt);
  // 文面の中に、作業フォルダのパスか枝の名前が、ほかの文字と一緒に出てくる形も見る（プログラムに渡す文字列など）。
  const text = call === undefined ? '' : call.words.map((w) => normalizeForCompare(w).replace(/^\/([a-z])\//, '$1:/')).join('\n');
  const isTouched = ({ ticket }) => {
    const current = branchAt(ticket.folder);
    const isUsed = current === undefined || current === ticket.branch; // 作業フォルダが、今も依頼票の枝で使われているか
    return branches.some((branch) => branch === ticket.branch || branch === undefined)
      // 依頼票の作業フォルダを Git が読めないときは、作業フォルダとして見つからないので、パスだけで見る。
      || (current === undefined && places.some((place) => isInside(ticket.folder, resolveRealPath(path.resolve(place)))))
      || (isUsed && text.includes(normalizeForCompare(ticket.folder) + '/'))
      || text.split(/[\s:+"']+/).some((word) => word.replace(/^refs\/heads\//, '') === normalizeForCompare(ticket.branch));
  };
  const touched = states.filter((state) => state !== own && isTouched(state));
  if (touched.length > 0) {
    block('ここは、#' + touched.map((state) => state.issue).join('、#') + ' の依頼票がある作業フォルダか枝です。'
      + (own === undefined ? '依頼票を Read で読んでいない役は、書く操作とコミットができません' : '読んだ依頼票とは別の作業なので、書けません'));
  }
  const isAnyUsed = () => states.some(({ ticket }) => [undefined, ticket.branch].includes(branchAt(ticket.folder)));
  if (own === undefined && !isClear && isAnyUsed()) {
    block('どの作業フォルダに書くかを、文面から見分けられません。依頼票を読んでいない役は、変数や置き換えを使わずに、場所をそのまま書いてください');
  }
}

// ---------------------------------------------------------------
// 5. 外に出す前の確かめ
// ---------------------------------------------------------------

// gh の呼び出しが、プルリクエストの作成なら、その後ろの語を返す。ちがえば null。
function pullRequestArgs(args) {
  const names = [];
  for (let i = 0; i < args.length; i++) {
    if (args[i] === '-R' || args[i] === '--repo') i++;
    else if (!args[i].startsWith('-')) names.push([args[i], i]);
    if (names.length === 2) break;
  }
  if (names.length < 2 || names[0][0] !== 'pr' || !['create', 'new'].includes(names[1][0])) return null;
  return args.slice(names[1][1] + 1);
}

// 送り先が origin かの確かめ。存在理由: 別の置き場所に送ると、合格の記録と、GitHub の自動の確認が見たものと違うところに出るため。
//   どの形の文面でも見る（ほかのコマンドとつないだ形や、読み切れない形でも、送り先が origin と分からなければ止める）。

const RELEASE_FORM = '。外に出せるのは origin だけです。「git push origin 枝」か「gh pr create --head 枝 --body-file ファイル」の形で、'
  + 'ほかのコマンドとつながずに、単独で打ってください（別のフォルダは git -C で指す）';
const UNREADABLE_REMOTE = '送り先が origin かを、文面と設定から見分けられません' + RELEASE_FORM;

// 今いるフォルダを変える命令と、フォルダを変える指定。
const MOVE_WORD = /^(?:cd|chdir|pushd|popd|set-location|push-location|pop-location|sl|-C)$/i;

// git push の指定のうち、次の語を値に取るもの（= でつなぐ形は1つの語なので、読み飛ばすだけでよい）。
const PUSH_VALUE_OPTIONS = ['--push-option', '--receive-pack', '--exec', '--recurse-submodules'];

// git push の文面に書かれた送り先（位置で書いたものと、--repo の値）を、すべて集める。書いてなければ、空の並び。
function writtenRemotes(args) {
  const found = [];
  let hasPlace = false; // 位置で書いた送り先を、もう見つけたか
  let isOnlyNames = false; // -- の後ろか
  for (let i = 0; i < args.length; i++) {
    const word = args[i];
    const name = word.split('=')[0];
    if (isOnlyNames || !/^-./.test(word)) {
      if (!hasPlace) found.push(word);
      hasPlace = true;
    } else if (word === '--') {
      isOnlyNames = true;
    } else if (isLongOption(name, '--repo')) {
      found.push(name === word ? args[++i] || '' : word.slice(name.length + 1));
    } else if (/^-(?!-)[^o]*o$/.test(word) || PUSH_VALUE_OPTIONS.some((full) => isLongOption(word, full))) {
      i++; // 次の語は値
    }
  }
  return found;
}

// 送り先を書かないプッシュの、送り先を決める設定の値の並び。読めないか、origin が決めてなければ null。
//   見るのは branch.<枝>.pushRemote、remote.pushDefault、branch.<枝>.remote（公式の資料: git-config）。どれもなければ origin になる。
//   どれが効くかには順番があるが、1つでも origin のほかを指していれば止めるので、すべてを返す。
function configuredRemotes(folder) {
  if (!fs.existsSync(folder) || resolveCommit(folder, 'HEAD') === null) return null;
  const { branch } = headOf(folder);
  const names = ['remote.pushDefault', ...(branch === null ? [] : ['branch.' + branch + '.pushRemote', 'branch.' + branch + '.remote'])];
  // git config --get-all は、値がなければ 1、異常なら 2 以上で終わる。
  const [origin, ...values] = ['remote.origin.url', ...names].map((name) => {
    const { status, stdout } = runGit(folder, ['config', '--get-all', '-z', name]);
    return status > 1 ? null : splitNul(stdout);
  });
  return origin === null || origin.length === 0 || values.includes(null) ? null : values.flat();
}

// 送り先が origin でないか、見分けられないときに、止める理由を返す。origin なら null。
//   送り先の名前や URL は、文に出さない（URL には、ログインの情報が入ることがあるため）。
function remoteProblem({ tool, args, before }, call, cwd, isSingle) {
  if (tool === null) return UNREADABLE_REMOTE;
  if (tool === 'gh') {
    // --repo は、pr の前にも後ろにも書ける。-R は、値をつなげた形と、値を取らない短い指定とまとめた形もある。
    if ([...before, ...args].some((word) => /^(?:-[defw]*R|--repo(?:=|$))/.test(word))) {
      return 'プルリクエストを作る先のリポジトリを、--repo（-R）で変えることはできません' + RELEASE_FORM;
    }
    return headNames(args).some((name) => name.includes(':'))
      ? 'プルリクエストの --head に、「持ち主:枝」の形は使えません' + RELEASE_FORM : null;
  }
  // git と push の間の指定のうち、-C のほか（その場で設定を変える -c など）は、送り先も変えられる。
  if (before.some((word, i) => i % 2 === 0 && word !== '-C')) return UNREADABLE_REMOTE;
  let remotes = writtenRemotes(args);
  if (remotes.length === 0) {
    const folder = pushFolder(before, cwd);
    if (folder === null || call.segments === null || (!isSingle && call.words.some((word) => MOVE_WORD.test(word)))) return UNREADABLE_REMOTE;
    remotes = configuredRemotes(path.resolve(folder));
    if (remotes === null) return UNREADABLE_REMOTE;
  }
  return remotes.every((remote) => remote === 'origin') ? null : 'プッシュの送り先が、origin ではありません（書いた送り先か、設定で決めた送り先）' + RELEASE_FORM;
}

// git と push の間の指定から、プッシュするフォルダを求める。-C フォルダ のほかがあるか、場所が文面から決まらなければ null。
function pushFolder(before, cwd) {
  let folder = cwd;
  for (let i = 0; i < before.length; i += 2) {
    if (before[i] !== '-C' || before[i + 1] === undefined || /[$`~*]/.test(before[i + 1])) return null;
    folder = toAbsolute(folder, before[i + 1]);
  }
  return folder;
}

// 出すコミットと枝を、文面から決める。決められなければ null。
//   戻り値の1つずつは { commit, source: 手元の枝（枝でなければ null）, branch: 送り先の枝 }。

// git push の、見分けられる指定。ほかの指定（すべての枝、印、強制など）は、見分けられないものとする。
const PLAIN_PUSH_FLAGS = new Set(['-u', '--set-upstream', '-q', '--quiet', '-v', '--verbose', '--progress', '--porcelain', '-n', '--dry-run']);

function pushedItems(args, folder) {
  if (args.some((w) => /[$`*]/.test(w) || (w.startsWith('-') && !PLAIN_PUSH_FLAGS.has(w)))) return null;
  const [, ...refspecs] = args.filter((w) => !w.startsWith('-'));
  const head = headOf(folder);
  if (refspecs.length === 0) {
    // 送るものを書かない形は、設定で送るものが変わる。設定がなければ、今の枝を同じ名前の枝に送る。
    const settings = runGit(folder, ['config', '--get-regexp', '^(push\\.default|remote\\..*\\.(push|mirror))$']);
    if (settings.status > 1) return null;
    if (settings.stdout.split('\n').some((line) => line !== '' && !/^push\.default (?:simple|current)$/.test(line))) return null;
    return head.branch === null ? null : [{ commit: head.commit, source: head.branch, branch: head.branch }];
  }
  const items = refspecs.map((refspec) => {
    const found = /^([^+:^][^:]*)(?::([^:]+))?$/.exec(refspec);
    const commit = found === null ? null : resolveCommit(folder, found[1]);
    if (commit === null) return null;
    const source = found[1] === 'HEAD' ? head.branch : found[1].replace(/^refs\/heads\//, '');
    const branch = found[2] === undefined ? source : found[2].replace(/^refs\/heads\//, '');
    return branch === null ? null : { commit, source, branch };
  });
  return items.includes(null) ? null : items;
}

// gh pr create の --head（-H）の値の並び。-d などの、値を取らない短い指定とまとめた形（-dH）も読む。
function headNames(args) {
  return args.flatMap((word, i) => {
    const found = /^(?:--head(?:=([\s\S]*))?|-[defw]*H([\s\S]*))$/.exec(word);
    return found === null ? [] : [found[1] || found[2] || args[i + 1] || ''];
  });
}

function pullRequestItems(args, folder) {
  if (args.some((word) => /^-[defw]+H/.test(word))) return null; // まとめた形は、見分けられないものとする
  const names = headNames(args);
  const branch = names.length > 0 ? names.pop() : headOf(folder).branch;
  const commit = !branch || /[$`]/.test(branch) ? null : resolveCommit(folder, 'refs/heads/' + branch);
  return commit === null ? null : [{ commit, source: branch, branch }];
}

// 出すコミットに、依頼票の枝だけで作られたコミットが入っているか。
function sharesCommits(folder, state, commit) {
  const tip = resolveCommit(folder, 'refs/heads/' + state.ticket.branch);
  if (tip === null) return false;
  const newOnes = (name) => git(folder, ['rev-list', name, '--not', state.base]).split('\n').filter(Boolean);
  const own = new Set(newOnes(tip));
  return newOnes(commit).some((id) => own.has(id));
}

// 外に出す前に、合格していても責任者の確認が要るファイル（守りの仕組みのファイル、開発の決まり、GitHub の CI の設定）。
//   CI の設定（.github/workflows/）を入れるのは、マージの前の自動の確認の中身を、この設定が決めるため。.github/ のほかのファイル（雛形など）は入れない。
//   差分の一覧（loop-diff.js の changedFiles）は、名前の変更を、消した名前と足した名前の2つに分けるので、元と先の両方が当たる。
//   大文字と小文字は区別しない（Windows では、同じファイルを指すため）。フォルダそのもの（.claude や .github も）が、つなぎなどに替わった形も当てる。
const CONFIRM_FILE = /^(?:\.claude|\.claude\/(?:hooks|agents|workflows)(?:\/.*)?|\.claude\/settings\.json|CLAUDE\.md|\.github|\.github\/workflows(?:\/.*)?)$/i;

function checkRelease(call, cwd) {
  if (!/push|\bpr\b/i.test(call.command)) return;
  const shell = call.tool === 'PowerShell' ? 'powershell' : 'bash';
  const calls = [...findCalls(call.command, new Set(['git', 'gh']), shell)];
  const releases = calls.flatMap(({ tool, args, broken }) => {
    if (tool === null) return [{ kind: 'unknown', tool }];
    const found = tool === 'git' ? readGitCall(args) : pullRequestArgs(args);
    if (found === null || (tool === 'git' && found.sub !== 'push')) return [];
    // before は、操作の名前（push か、pr create）の前までの語。gh では、操作の名前も含む。
    return [{
      kind: broken ? 'unknown' : tool, tool, args: tool === 'git' ? found.args : found,
      before: tool === 'git' ? args.slice(0, found.at - 1) : args.slice(0, args.length - found.length),
    }];
  });
  if (releases.length === 0) return;

  // 1つの命令だけの文面で、前に付く言葉や変数の代入も、書き出し（2>&1 の 1 は除く）もないものだけを見分ける。
  const [release] = releases;
  const isSingle = releases.length === 1 && call.segments !== null && call.segments.length === 1
    && call.segments[0].words[0] === release.kind && call.segments[0].targets.every((target) => /^\d$/.test(target));

  // 送り先は、依頼票や合格の記録があるかにかかわらず、すべての呼び出しで見る。
  for (const one of releases) {
    const problem = remoteProblem(one, call, cwd, isSingle);
    if (problem !== null) block(problem);
  }

  const entries = branchList();
  const smallFix = 'この変更は、順番の確かめ（合格の記録）を通していません。小さな修正として外に出してよいか確認してください';
  const unclear = () => (entries.length === 0 ? ask(smallFix) : block('どのコミットをどの枝に送るかを、文面から見分けられません。'
    + '「git push 送り先 枝」か「gh pr create --head 枝」を、ほかのコマンドとつながずに、単独で打ってください（別のフォルダは git -C で指す）'));

  if (!isSingle) return unclear();
  const folder = release.kind === 'git' ? pushFolder(release.before, cwd) : cwd;
  if (folder === null) return unclear();
  if (findWorkFolder(path.resolve(folder)) === null) {
    // 依頼票の作業フォルダなのに見つからないのは、Git が読めないとき。ほかは、別のリポジトリ。
    const real = resolveRealPath(path.resolve(folder));
    return entries.some((entry) => isInside(loadIssue(entry.issue).ticket.folder, real)) ? unclear() : ask(smallFix);
  }
  const items = release.kind === 'git' ? pushedItems(release.args, folder) : pullRequestItems(release.args, folder);
  if (items === null) return unclear();

  let isAllPassed = true;
  const confirmFiles = new Set(); // 出す差分で変わった、責任者の確認が要るファイル
  for (const item of items) {
    const related = entries.map((entry) => loadIssue(entry.issue)).filter((state) => (
      [item.source, item.branch].includes(state.ticket.branch) || sharesCommits(folder, state, item.commit)));
    if (related.length === 0) isAllPassed = false;
    for (const state of related) {
      const label = '#' + state.issue + ' の変更は、まだ外に出せません: ';
      if (item.branch !== state.ticket.branch) block(label + '送り先の枝が、依頼票の枝（' + state.ticket.branch + '）と違う');
      // 差分を読めなければ例外になり、受け皿が止める。
      const facts = factsOf(folder, state.base, { commit: item.commit, branch: state.ticket.branch });
      const lacking = lackingForRelease(state, facts);
      if (lacking.length > 0) block(label + lacking.join('。'));
      facts.files.filter((file) => CONFIRM_FILE.test(file)).forEach((file) => confirmFiles.add(file));
    }
  }
  const reasons = isAllPassed ? [] : [smallFix];
  if (confirmFiles.size > 0) {
    reasons.push('守りの仕組みのファイル、開発の決まり（CLAUDE.md）、GitHub の CI の設定（.github/workflows/）のどれかが変わる変更です。'
      + '合格の記録があっても、責任者の確認が要ります。外に出してよいか確認してください。変わったファイル: ' + [...confirmFiles].join('、'));
  }
  return reasons.length === 0 ? undefined : ask(reasons.join('\n'));
}

// ---------------------------------------------------------------
// 入口
// ---------------------------------------------------------------

function judge(input) {
  const { tool_name: tool, tool_input: given, cwd, agent_id: agentId, agent_type: agentType } = input;
  if (typeof tool !== 'string' || given === null || typeof given !== 'object' || typeof cwd !== 'string') block('hook の入力を読めませんでした');
  const role = agentId && agentType ? roleOf(agentType) : null;

  if (tool === 'Read') {
    if (role === null || typeof given.file_path !== 'string') return;
    const issue = ticketIssue(toAbsolute(cwd, given.file_path));
    if (issue !== null) enter({ role, agentId, agentType, issue, cwd });
    return;
  }
  if (WRITE_TOOLS.has(tool)) {
    const written = given.file_path || given.notebook_path;
    if (typeof written !== 'string') block('hook の入力を読めませんでした');
    const file = toAbsolute(cwd, written);
    checkStoreFile(file);
    if (agentId) checkRoleWrite({ agentId, role, cwd, file });
    return;
  }
  if (!COMMAND_TOOLS.has(tool)) return;
  if (typeof given.command !== 'string') block('hook の入力を読めませんでした');
  const call = readCommand(tool, given.command);
  if (checkLoopScript(call, cwd, Boolean(agentId))) return;
  checkStoreCommand(call, cwd);
  // 役のプッシュは、ほかの守りがすべて止める。
  if (agentId) checkRoleWrite({ agentId, role, cwd, call });
  else checkRelease(call, cwd);
}

let text = '';
process.stdin.on('error', failClosed);
process.stdin.on('data', (chunk) => { text += chunk; });
process.stdin.on('end', () => {
  try {
    judge(JSON.parse(text));
  } catch (e) {
    failClosed(e);
  }
});
