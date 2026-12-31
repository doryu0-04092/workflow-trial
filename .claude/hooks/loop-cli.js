// 役の確かめを順番に回す仕組みの、相談役が動かすコマンド。
// 存在理由: 依頼票を作る、回数の上限を延ばす、直さずに通す許可を残すなど、記録を変える操作の入口を1つにするため。
//   役が動かすことと、決めた形のほかで動かすことは、loop-gate.js が止める。
//   責任者の許可が要る操作（change、extend、accept、repair、close、search-program、permit、register）は、loop-gate.js が確認の画面を出す。
//
// 使い方（本来の作業フォルダの一番上で、単独で打つ）: node .claude/hooks/loop-cli.js 操作 引数
//   start 依頼票のファイル          依頼票を確かめて、記録を作る。同じ依頼票の記録があれば、続ける
//   change 番号 依頼票のファイル    依頼票を変える
//   sync 番号                       合わせる先の枝の新しい番号を、取り直して記録する
//   status [番号]                   今の回、欠けているもの、次にどこから始めるかを出す
//   ci 番号                         手元の CI と検索を、やり直す
//   github 番号 プルリクエスト番号  プルリクエストの CI の結果を読む
//   extend 番号                     回数の上限を1つ延ばす
//   accept 番号 security|serious|search|breaker   直さずに通すこと（breaker は、動かし直すこと）の許可を残す
//   repair 番号 [依頼票のファイル]  壊れた記録を別の場所に残して、作り直す。番号の代わりに shared で、作業をまたぐ記録を直す
//   close 番号 プルリクエスト番号   終わった作業の記録を片付ける。合格したコミットのプルリクエストが、マージ済みのときだけ動く
//   search-program プログラム [一緒に読むファイル …]   検索のプログラムを登録する
//   permit 作業の名前 一覧のファイル 指紋   Google Cloud の操作の、作業ごとの許可をまとめて作る（作業の名前は、Issue の番号か短い名前）
//   register 一覧のファイル 指紋    Google Cloud の見るだけの操作を、プロジェクトに登録する
//   permits                         今ある許可と登録の、中身、残りの回数、期限を出す
//   revoke work 作業の名前 | item 登録の番号 | all   許可か登録を取り消す。all は、記録が壊れていても動く
// 一覧のファイルの形と、載せてよい操作は、loop-permit.js にある。指紋は、一覧のファイルの SHA-256（sha256sum で求める）。
//
// 2つの hook が決めたとおりに設定に登録されていないか、hook をすべて止める指定があれば、status のほかは動かない
// （守りのないまま、回し始めないため）。

'use strict';

const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawnSync } = require('child_process');
const { normalizeForCompare, resolveRealPath, findWorkFolder, mainWorkFolder } = require('./guard-paths.js');
const { findTool, runGit, headOf, uncommittedFiles, leftoverTests, factsOf } = require('./loop-diff.js');
const {
  RUN_TEXT, INDEX, fingerprint, randomName, storeDir, issueDir, addRecord, loadShared, branchList, addBranch, closeBranch, searchProgram,
  openBindings, readTicket, ticketId, addToIssue, writeTicket, loadIssue, countFailures, isSame, isAccepted, isFresh, usableReports,
  waitingSerious, openMismatches, cleanBreakerReport, runResult, hasRunning, lackingForPass, lackingForClean, lackingForRelease, testsToRun, hasCommit,
} = require('./loop-store.js');
const { startRun } = require('./loop-ci.js');

// GitHub とつなぐ操作の、時間の上限（ミリ秒）。
const NETWORK_TIMEOUT = 120000;

// 使う人に示す理由を持って、操作をやめるための誤り。
class Stop extends Error {}
function stop(reason) {
  throw new Stop(reason);
}

function say(text) {
  console.log(text);
}

// ---------------------------------------------------------------
// 登録の確かめ
// ---------------------------------------------------------------

// loop-gate.js が掛かっていなければならない道具と、2つの登録のどちらにも要る、時間の上限（秒）。
const GATED_TOOLS = ['Read', 'Edit', 'Write', 'MultiEdit', 'NotebookEdit', 'Bash', 'PowerShell', 'Monitor'];
const HOOK_SECONDS = 600;

// 設定のファイルを読む。JSON のまとまりとして読めなければ null（読めない理由は、設定の中身が混ざることがあるので出さない）。
function readSettings(file) {
  try {
    const data = JSON.parse(fs.readFileSync(file, 'utf8'));
    return data !== null && typeof data === 'object' && !Array.isArray(data) ? data : null;
  } catch (e) {
    return null;
  }
}

// hook をすべて止める指定を書ける設定のファイルを、{ label: 画面に出す名前, file } の並びで返す。
//   本来の作業フォルダの .claude/ の、名前が settings で始まる .json のすべてと、利用者のフォルダの設定。
function settingFiles(folder) {
  const names = fs.existsSync(folder) ? fs.readdirSync(folder).filter((name) => /^settings.*\.json$/i.test(name)) : [];
  const files = names.map((name) => ({ label: '.claude/' + name, file: path.join(folder, name) }));
  const own = path.join(os.homedir(), '.claude', 'settings.json');
  return fs.existsSync(own) ? [...files, { label: '利用者のフォルダの .claude/settings.json', file: own }] : files;
}

// 本来の作業フォルダの設定に、2つの hook が決めたとおりに登録されていて、止められていないかを見て、欠けているものを並びで返す。
//   loop-gate.js は、この仕組みが見る道具のすべてに掛かっていなければならない。
//   どちらの登録にも、onFailure: "block" と、決めた時間の上限が要る（動かなかったときに、通さないため）。
function missingRegistrations() {
  const folder = path.join(mainWorkFolder(), '.claude');
  const missing = [];
  for (const { label, file } of settingFiles(folder)) {
    const settings = readSettings(file);
    if (settings === null) missing.push('設定のファイルを読めない（' + label + '）');
    else if (![undefined, false].includes(settings.disableAllHooks)) missing.push('すべての hook を止める指定がある（' + label + '）');
  }

  const { hooks } = readSettings(path.join(folder, 'settings.json')) || {};
  const isRegistered = (event, script, tool) => ((hooks || {})[event] || []).some((group) => {
    const matcher = group.matcher || '';
    const isForTool = tool === null || matcher === '' || matcher === '*' || new RegExp('^(?:' + matcher + ')$').test(tool);
    return isForTool && (group.hooks || []).some((hook) => hook.type === 'command' && String(hook.command).includes('/' + script)
      && hook.onFailure === 'block' && hook.timeout === HOOK_SECONDS);
  });
  const lacking = GATED_TOOLS.filter((tool) => !isRegistered('PreToolUse', 'loop-gate.js', tool)).map((tool) => 'loop-gate.js（PreToolUse の ' + tool + '）');
  if (!isRegistered('SubagentStop', 'loop-finish.js', null)) lacking.push('loop-finish.js（SubagentStop）');
  if (lacking.length > 0) missing.push(...lacking, 'どの登録にも、onFailure: "block" と timeout: ' + HOOK_SECONDS + ' が要る');
  return missing;
}

// ---------------------------------------------------------------
// 依頼票と、比べる元
// ---------------------------------------------------------------

// 依頼票のファイルを読んで、確かめる。作業フォルダは、このリポジトリの作業フォルダの一番上でなければならない。
function openTicket(file) {
  if (file === undefined) stop('依頼票のファイルを渡してください');
  let data;
  try {
    data = JSON.parse(fs.readFileSync(path.resolve(file), 'utf8'));
  } catch (e) {
    stop('依頼票のファイルを、JSON として読めません');
  }
  const ticket = readTicket(data);
  const folder = findWorkFolder(ticket.folder);
  if (folder === null || normalizeForCompare(folder) !== normalizeForCompare(resolveRealPath(ticket.folder))) {
    stop('依頼票の folder が、このリポジトリの作業フォルダの一番上ではありません');
  }
  if (headOf(folder).branch !== ticket.branch) stop('依頼票の作業フォルダが、依頼票の枝（' + ticket.branch + '）にいません');
  return { ...ticket, folder };
}

// 合わせる先の枝の番号を、GitHub から取り直す。手元の控え（origin/main など）は、役の操作で変わりうるので使わない。
function fetchBase({ folder, target }) {
  const at = target.indexOf('/');
  const [remote, ref] = [target.slice(0, at), 'refs/heads/' + target.slice(at + 1)];
  const listed = runGit(folder, ['ls-remote', '--exit-code', remote, ref], { timeout: NETWORK_TIMEOUT });
  const commit = listed.status === 0 ? listed.stdout.split(/\s/)[0] : '';
  if (!/^[0-9a-f]{40,64}$/.test(commit)) stop('合わせる先の枝の番号を、送り先から取れません。つながるようになってから、やり直してください');
  if (!hasCommit(folder, commit)) {
    runGit(folder, ['fetch', '--no-tags', '--quiet', remote, ref], { timeout: NETWORK_TIMEOUT });
    if (!hasCommit(folder, commit)) stop('合わせる先の枝の中身を、送り先から取れません。つながるようになってから、やり直してください');
  }
  return commit;
}

// 今ある、記録に入っていないファイル。
function untrackedFiles(folder) {
  return uncommittedFiles(folder).filter(({ code }) => code === '??').map(({ file }) => file);
}

// ---------------------------------------------------------------
// 操作
// ---------------------------------------------------------------

function start([file]) {
  const ticket = openTicket(file);
  const entries = branchList();
  const mapped = entries.find((entry) => entry.issue === ticket.issue);
  if (mapped !== undefined && mapped.branch !== ticket.branch) stop('#' + ticket.issue + ' は、別の枝（' + mapped.branch + '）で始めてあります');
  const clash = entries.find((entry) => entry.branch === ticket.branch && entry.issue !== ticket.issue);
  if (clash !== undefined) stop('この枝には、#' + clash.issue + ' の記録があります。1つの枝で、2つの作業は始められません');

  if (fs.existsSync(issueDir(ticket.issue))) {
    const state = loadIssue(ticket.issue);
    if (state.ticketId !== ticketId(ticket)) stop('#' + ticket.issue + ' は、別の中身の依頼票で始めてあります。変えるには change を使ってください');
    if (mapped === undefined) addBranch(ticket.branch, ticket.issue);
    say('前の記録を引き継いで、続けます。');
  } else {
    if (mapped !== undefined) stop('#' + ticket.issue + ' の記録がなくなっています。repair を使ってください');
    const base = fetchBase(ticket);
    // 作業をまたぐ記録の一覧を、先に用意する（作業ごとの記録だけがある間を、「一覧がなくなった」と取り違えないため）。
    // 空の文字を足すだけなので、もうある一覧は変わらない。壊れていないことは、上の branchList で確かめてある。
    fs.mkdirSync(storeDir(), { recursive: true });
    fs.appendFileSync(path.join(storeDir(), INDEX), '');
    addToIssue(ticket.issue, 'bases', { commit: base });
    addToIssue(ticket.issue, 'starts', { untracked: untrackedFiles(ticket.folder) });
    writeTicket(ticket);
    addBranch(ticket.branch, ticket.issue);
    say('記録を作りました。');
  }
  describe(ticket.issue);
}

function change([issue, file]) {
  const state = loadIssue(issue);
  const ticket = openTicket(file);
  if (ticket.issue !== state.issue || ticket.branch !== state.ticket.branch) stop('change では、Issue の番号と枝は変えられません');
  if (ticketId(ticket) === state.ticketId) stop('依頼票の中身は、今のものと同じです');
  writeTicket(ticket);
  say('依頼票を変えました。前の結果と合格は使えません。回数は引き継ぎます。');
  describe(issue);
}

function sync([issue]) {
  const state = loadIssue(issue);
  const base = fetchBase(state.ticket);
  if (base === state.base) {
    say('合わせる先の番号は、変わっていません。');
    return;
  }
  addToIssue(issue, 'bases', { commit: base });
  say('合わせる先の新しい番号を記録しました（' + base.slice(0, 12) + '）。前の合格は使えません。');
  describe(issue);
}

function rerun([issue]) {
  const state = loadIssue(issue);
  const reason = startRun(state, factsOf(state.ticket.folder, state.base), true);
  if (reason !== null) stop(reason);
  say('手元の CI と検索を始めました。結果は status で見られます。');
}

function extend([issue]) {
  loadIssue(issue);
  addToIssue(issue, 'extends', {});
  say('回数の上限を1つ延ばしました（' + loadIssue(issue).limit + '回）。');
}

function accept([issue, what]) {
  const state = loadIssue(issue);
  const { commit } = headOf(state.ticket.folder);
  // 許可するものがまだないときは、断る（これから見つかるものを、先に通さないため）。
  const isOpen = (r, kind) => !isAccepted(state, commit, kind, r);
  const targets = {
    security: () => usableReports(state, commit, 'security').some((r) => r.data.verdict !== '問題なし' && isOpen(r, 'security')),
    serious: () => waitingSerious(state, commit).length > 0,
    search: () => runResult(state, commit, 'search').status === 'hits' && isOpen(runResult(state, commit, 'search'), 'search'),
    breaker: () => openMismatches(state).length > 0,
  };
  if (!Object.hasOwn(targets, what || '')) stop('許可の種類は、' + Object.keys(targets).join('、') + ' のどれかです');
  // 壊す役の食い違いだけは、どのコミットのときのものも許可を待っている（loop-store.js の openMismatches）。
  const isBreaker = what === 'breaker';
  if (!targets[what]()) stop((isBreaker ? '' : '今のコミットには、') + 'この種類の、許可を待っているものがありません');
  addToIssue(issue, 'accepts', { what, commit, ticket: state.ticketId, base: state.base });
  say('責任者の許可を記録しました（' + what + '）。' + (isBreaker
    ? '効くのは、これまでに見つかった食い違いのすべてです（今のコミットのものに限りません）。'
    : '効くのは、今のコミット（' + commit.slice(0, 12) + '）と今の依頼票だけです。'));
  describe(issue);
}

// ---------------------------------------------------------------
// GitHub の CI の結果
// ---------------------------------------------------------------

// gh を動かして、出力を返す。words は、この中で決めた文字と、数だけ。
function gh(words, folder) {
  const tool = findTool(process.platform === 'win32' ? ['gh.exe', 'gh.cmd'] : ['gh']);
  const options = { cwd: folder, encoding: 'utf8', timeout: NETWORK_TIMEOUT, windowsHide: true };
  const shell = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'cmd.exe');
  const result = tool.endsWith('.cmd')
    ? spawnSync(shell, ['/d', '/s', '/c', '""' + tool + '" ' + words.join(' ') + '"'], { ...options, windowsVerbatimArguments: true })
    : spawnSync(tool, words, options);
  if (result.error || result.status !== 0) stop('GitHub から、プルリクエストの状態を読めません');
  return result.stdout;
}

// プルリクエストの確かめの1つずつの結果を、success、failure、pending（動いている途中）、
//   stopped（人か仕組みが途中でやめた。CANCELLED、STALE）のどれかにする。知らない値は失敗とする。
function checkResult(check) {
  const isRun = check.status !== undefined && check.status !== null; // Actions などの確かめ。ほかは、外の仕組みの印（state）
  if (isRun && check.status !== 'COMPLETED') return 'pending';
  const value = isRun ? check.conclusion : check.state;
  if (['SUCCESS', 'NEUTRAL', 'SKIPPED'].includes(value)) return 'success';
  if (['CANCELLED', 'STALE'].includes(value)) return 'stopped';
  return ['PENDING', 'EXPECTED', '', null, undefined].includes(value) ? 'pending' : 'failure';
}

function github([issue, number]) {
  if (!/^[1-9]\d*$/.test(number || '')) stop('プルリクエストの番号を渡してください');
  const state = loadIssue(issue);
  const pull = JSON.parse(gh(['pr', 'view', number, '--json', 'headRefName,headRefOid,statusCheckRollup'], state.ticket.folder));
  const commit = pull.headRefOid;
  if (pull.headRefName !== state.ticket.branch) stop('このプルリクエストの枝は、依頼票の枝と違います');
  if (!usableReports(state, commit, 'verifier').some((r) => r.data.verdict === '合格')) {
    stop('プルリクエストのコミットは、合格したコミットと違います。結果は使いません');
  }
  const checks = (pull.statusCheckRollup || []).map((check) => ({ name: check.name || check.context, result: checkResult(check) }));
  const failed = checks.filter((check) => check.result === 'failure').map((check) => check.name);
  // 途中でやめたものがあっても、動いている途中のものがなく、失敗が1つでもあれば、失敗とする
  // （1つの失敗で、残りがやめられることがあるため）。失敗がなければ、やめたものの結果が分からないので、終わっていないとする。
  const has = (result) => checks.some((check) => check.result === result);
  if (checks.length === 0 || has('pending') || (failed.length === 0 && has('stopped'))) {
    say('GitHub の CI は、まだ終わっていません。何も記録していません。');
    return;
  }
  const result = failed.length === 0 ? 'success' : 'failure';
  addToIssue(issue, 'github', { commit, ticket: state.ticketId, base: state.base, result, failed });
  say(result === 'success' ? 'GitHub の CI は、すべて通りました。' : 'GitHub の CI が失敗しました（1回に数えます）: ' + failed.join('、'));
  describe(issue);
}

// ---------------------------------------------------------------
// 記録の作り直し
// ---------------------------------------------------------------

// 壊れた記録から、一覧と中身が合うものだけを読む。戻り値は { records, isWhole: すべて読めたか }。
function salvage(dir) {
  if (!fs.existsSync(path.join(dir, INDEX))) return { records: [], isWhole: false };
  const lines = fs.readFileSync(path.join(dir, INDEX), 'utf8').split('\n');
  let isWhole = lines.pop() === '';
  const latest = new Map();
  lines.forEach((line, pos) => {
    const found = /^([0-9a-f]{64}) ([\w./-]+)$/.exec(line);
    if (found === null) isWhole = false;
    else latest.set(found[2], { hash: found[1], pos });
  });
  const records = [...latest].flatMap(([name, { hash, pos }]) => {
    try {
      const raw = fs.readFileSync(path.join(dir, name));
      if (fingerprint(raw) === hash) return [{ name, pos, data: name.endsWith('.json') ? JSON.parse(raw.toString('utf8')) : null }];
    } catch (e) {
      // 読めないものは、下で「読めない記録がある」とする。
    }
    isWhole = false;
    return [];
  });
  return { records: records.sort((a, b) => a.pos - b.pos), isWhole };
}

// 読めた記録の中の、いちばん新しい依頼票。なければ undefined。
function salvagedTicket(records) {
  const last = records.filter((r) => r.data !== null && r.data.kind === 'tickets').pop();
  return last === undefined ? undefined : last.data.ticket;
}

// 壊れた記録と、片付けた記録を残しておく場所。
function brokenPlace(label) {
  const place = path.join(storeDir(), 'broken', label + '-' + randomName());
  fs.mkdirSync(path.dirname(place), { recursive: true });
  return place;
}

function repair([issue, file]) {
  if (issue === 'shared') return repairShared();
  const dir = issueDir(issue);
  try {
    loadIssue(issue);
  } catch (e) {
    return repairIssue(Number(issue), dir, file);
  }
  return stop('#' + issue + ' の記録は、壊れていません');
}

function repairIssue(issue, dir, file) {
  const mapped = branchList().find((entry) => entry.issue === issue);
  const { records, isWhole } = salvage(dir);
  const old = salvagedTicket(records);
  if (old === undefined && file === undefined) stop('元の依頼票を読めません。依頼票のファイルも渡してください');
  const ticket = file === undefined ? readTicket(old) : openTicket(file);
  if (old !== undefined && ticketId(readTicket(old)) !== ticketId(ticket)) stop('渡された依頼票は、読めた元の依頼票と中身が違います');
  if (ticket.issue !== issue || (mapped !== undefined && mapped.branch !== ticket.branch)) stop('依頼票の Issue の番号か枝が、記録と違います');
  const ofKind = (kind) => records.filter((r) => r.data !== null && r.data.kind === kind);
  const carried = (ofKind('carries').pop() || { data: { failures: 0, limit: 3 } }).data;
  const limit = carried.limit + ofKind('extends').length;
  const counted = carried.failures + countFailures(records);
  // 読めない記録に、合格でない判定が入っていたかもしれないので、1つでも読めなければ、上限に達したものとする。
  const failures = isWhole ? counted : Math.max(limit, counted);
  const base = fetchBase(ticket);

  dropPermits(issue);
  if (fs.existsSync(dir)) fs.renameSync(dir, brokenPlace(String(issue)));
  addToIssue(issue, 'carries', { failures, limit }); // 途中で止まっても回数が残るように、最初に書く
  addToIssue(issue, 'bases', { commit: base });
  addToIssue(issue, 'starts', { untracked: ofKind('starts').flatMap((r) => r.data.untracked) });
  writeTicket(ticket);
  if (mapped === undefined) addBranch(ticket.branch, issue);
  say('記録を作り直しました。結果と合格は引き継いでいません。' + (isWhole ? '' : '読めない記録があったので、回数は上限に達したものとしました。'));
  return describe(issue);
}

// 作業をまたぐ記録を作り直す。枝と依頼票の対応は、読めたものと、作業ごとの記録の依頼票から求める。
//   役の結び付けと、検索のプログラムの登録は引き継がない（役は起動し直し、検索は登録し直す）。
function repairShared() {
  try {
    loadShared();
  } catch (e) {
    const dir = storeDir();
    const entries = new Map(branchList(salvage(dir).records).map((entry) => [entry.branch, entry.issue]));
    for (const name of fs.readdirSync(dir).filter((entry) => /^\d+$/.test(entry))) {
      const ticket = salvagedTicket(salvage(path.join(dir, name)).records);
      if (ticket === undefined) say('注意: #' + name + ' の依頼票を読めないので、枝との対応を確かめてください。');
      else entries.set(ticket.branch, ticket.issue);
    }
    dropPermits();
    const place = brokenPlace('shared');
    fs.mkdirSync(place);
    for (const name of [INDEX, 'search-program.json', 'branches', 'agents']) {
      if (fs.existsSync(path.join(dir, name))) fs.renameSync(path.join(dir, name), path.join(place, name));
    }
    fs.writeFileSync(path.join(dir, INDEX), '');
    for (const [branch, issue] of entries) addBranch(branch, issue);
    say('作業をまたぐ記録を作り直しました。動いていた役は起動し直し、検索のプログラムは登録し直してください。');
    for (const [branch, issue] of entries) say('- #' + issue + ': ' + branch);
    return undefined;
  }
  return stop('作業をまたぐ記録は、壊れていません');
}

// ---------------------------------------------------------------
// 終わった作業の片付け
// ---------------------------------------------------------------

// プルリクエストの状態と、枝とコミットを、GitHub から読む。形が違えば、読めないものとして止める。
//   作業フォルダはもう消してあることがあるので、本来の作業フォルダで動かす。
function readPull(number) {
  const fields = ['state', 'baseRefName', 'headRefName', 'headRefOid'];
  const text = gh(['pr', 'view', number, '--json', fields.join(',')], mainWorkFolder());
  let pull = null;
  try {
    pull = JSON.parse(text);
  } catch (e) {
    // 下で、読めないものとして止める。
  }
  if (pull === null || !fields.every((name) => typeof pull[name] === 'string' && pull[name] !== '')) stop('GitHub から、プルリクエストの状態を読めません');
  return pull;
}

// 終わった作業の記録を片付ける。記録は消さずに、別の場所へ移す。片付けたあとは、同じ番号でも、もう一度 start できる。
//   順番は、許可を取り消す → 役の結び付けを終わらせる → 一覧から枝を外す → 記録を移す。記録を先に移すと、途中で落ちたときに枝だけが残り、
//   「記録がなくなった」として、ほかの作業の操作も止まり続けるため。この順なら、もう一度 close を打てば続きができる。
function close([issue, number]) {
  if (!/^[1-9]\d*$/.test(number || '')) stop('プルリクエストの番号を渡してください');
  const state = loadIssue(issue);
  const { branch, target } = state.ticket;
  const base = target.slice(target.indexOf('/') + 1);
  const pull = readPull(number);
  // いちばん新しい判定だけを見る（合格のあとに「直し」が付いたコミットを、合格したものとしないため）。
  const last = usableReports(state, pull.headRefOid, 'verifier').pop();
  const wrong = [
    [pull.state === 'MERGED', 'プルリクエストが、マージ済みではない'],
    [pull.baseRefName === base, 'プルリクエストの合わせる先が、依頼票の合わせる先（' + base + '）と違う'],
    [pull.headRefName === branch, 'プルリクエストの枝が、依頼票の枝（' + branch + '）と違う'],
    [last !== undefined && last.data.verdict === '合格', 'プルリクエストのコミットに、今の依頼票での合格の記録がない'],
    [!hasRunning(state), '手元の CI か検索が、まだ動いている（終わってから、もう一度打つ）'],
  ].filter(([isGood]) => !isGood).map(([, text]) => text);
  if (wrong.length > 0) stop('#' + state.issue + ' の記録は、片付けられません: ' + wrong.join('。'));

  dropPermits(state.issue);
  const shared = loadShared();
  for (const { finish } of openBindings(state, shared)) finish();
  if (branchList(shared).some((entry) => entry.branch === branch && entry.issue === state.issue)) closeBranch(branch, state.issue);
  const place = brokenPlace(state.issue + '-closed');
  try {
    fs.renameSync(state.dir, place);
  } catch (e) {
    stop('枝は一覧から外しましたが、記録を移せませんでした（ほかのプログラムが開いているなど）。少し待って、同じ close をもう一度打ってください');
  }
  say('#' + state.issue + ' の記録を片付けました。残した場所: ' + place);
}

// ---------------------------------------------------------------
// 検索のプログラムの登録
// ---------------------------------------------------------------

function registerSearch(files) {
  if (files.length === 0) stop('検索のプログラムのファイルを渡してください');
  loadShared(); // 壊れていれば、ここで止まる
  const places = files.map((file) => path.resolve(file));
  const wrong = places.find((place) => !fs.existsSync(place) || !fs.statSync(place).isFile());
  if (wrong !== undefined) stop('ファイルがありません: ' + wrong);
  addRecord(storeDir(), 'search-program.json', {
    program: places[0], files: places.map((file) => ({ file, hash: fingerprint(fs.readFileSync(file)) })),
  });
  say('検索のプログラムを登録しました（中身が変わったら、登録し直すまで「失敗」になります）。');
}

// ---------------------------------------------------------------
// まとめて取る許可と、プロジェクトの登録
// ---------------------------------------------------------------

// 許可の部品。使うときに初めて読み込む（部品が壊れても、ほかの操作を止めないため）。
function permitParts() {
  return require('./loop-permit.js');
}

// 許可か登録を1つ作る。loop-gate.js が画面を出す前に確かめたのと同じことを、書く前にもう一度確かめる
// （画面を見ている間に、一覧やプログラムの中身が変わることがあるため）。
function givePermit(kind, { work, file, hash }) {
  const { readList, addPermit, itemText } = permitParts();
  const { items, problems } = readList(kind, { work, hash, file: path.resolve(file || '') });
  if (problems.length > 0) stop('この一覧は、全体を許可していません。理由:\n' + problems.join('\n'));
  addPermit(kind, items, work);
  say((kind === 'permit' ? '作業「' + work + '」の許可を作りました（24時間まで）。' : 'プロジェクトに登録しました（取り消すまで）。') + '次のコマンドが、確認の画面を出さずに通ります。');
  items.forEach((item, n) => say((n + 1) + '. ' + itemText(item)));
}

function permit([work, file, hash]) {
  givePermit('permit', { work, file, hash });
}

function register([file, hash]) {
  givePermit('register', { file, hash });
}

// 今ある許可と登録を出す。使えなくなった許可も、取り消すまでは、その理由と一緒に出す。
function listPermits() {
  const { currentItems, itemText } = permitParts();
  const items = currentItems();
  if (items.length === 0) say('許可も登録もありません。');
  for (const { kind, work, ref, item, left, until, isUsable } of items) {
    say(kind === 'register' ? '- 登録の番号: ' + ref + '（取り消すまで）'
      : '- 作業: ' + work + '  残りの回数: ' + left + '  期限: ' + new Date(until).toLocaleString('ja-JP') + (isUsable ? '' : '（もう使えません）'));
    say('  ' + itemText(item));
  }
}

function revokePermits([what, name]) {
  const { revoke, revokeAll } = permitParts();
  if (what === 'all') {
    say(revokeAll() ? '許可と登録を、すべて取り消しました。' : '許可も登録もありません。');
    return;
  }
  if (!['work', 'item'].includes(what) || name === undefined) stop('取り消すものを、work 作業の名前、item 登録の番号、all のどれかで渡してください');
  const count = revoke({ [what]: name }); // [what] は、変数の中身を項目の名前にする書き方
  if (count === 0) stop('当てはまる許可か登録がありません。permits で確かめてください');
  say(count + '件を取り消しました。');
}

// 作業の片付けと、記録の作り直しで、許可を取り消す。issue を渡さなければ、登録も含めてすべて。
//   許可の記録を読めないときは、注意だけを出す（読めない許可は使えないので、片付けや作り直しを止めないため）。
function dropPermits(issue) {
  try {
    const { revoke, revokeAll } = permitParts();
    const isDropped = issue === undefined ? revokeAll() : revoke({ work: String(issue) }) > 0;
    if (isDropped) say((issue === undefined ? '許可と登録を、すべて' : '#' + issue + ' の許可を') + '取り消しました。');
  } catch (e) {
    say('注意: 許可の記録を取り消せませんでした。revoke all で、すべて取り消してください。');
  }
}

// ---------------------------------------------------------------
// 今の状態
// ---------------------------------------------------------------

// 次にすることを { start: 手順のプログラムを始める場所（始めないときは null）, text: 説明 } で返す。
function nextStep(state, facts) {
  const { commit } = facts;
  const wait = (text) => ({ start: null, text });
  if (openMismatches(state).length > 0) return wait('壊す役が変えたものを元に戻し、責任者の許可（accept の breaker）を取る');
  if (state.atLimit) return wait('回数の上限に達した。責任者に相談する（続けるなら extend）');
  if (facts.files.length === 0) return { start: 'make', text: '作る' };
  if (state.ofKind('github').some((r) => r.data.commit === commit && r.data.result === 'failure')) return { start: 'make', text: 'GitHub の CI の失敗を直す' };
  if (lackingForRelease(state, facts).length === 0) return wait('合格している。外に出せる');

  const last = state.ofKind('reports').filter((r) => isSame(state, commit, r)).pop();
  const isAnswered = last !== undefined && state.ofKind('accepts').some((r) => isSame(state, commit, r) && r.pos > last.pos);
  if (last !== undefined && last.data.usable && !isAnswered) {
    if (last.data.verdict === '途中で止めた') return wait('作る役が途中で止めた。報告を読んで決める（続けるなら make から）');
    if (last.data.verdict === '直し') return { start: 'make', text: '検証役の「直し」を直す' };
    if (last.data.verdict === '判断が必要') return wait('検証役の「判断が必要」に答える（直すなら make、許可したなら verify から）');
  }
  if (testsToRun(state, commit) === null) return { start: 'make', text: '作る役の報告がまだない' };
  const isChecked = usableReports(state, commit, 'security').some((r) => isFresh(state, commit, r))
    && (!facts.breaker.needed || cleanBreakerReport(state, commit));
  return isChecked ? { start: 'verify', text: '検証する' } : { start: 'check', text: '確かめる' };
}

// 1つの作業の、今の状態を出す。
function describe(issue) {
  const state = loadIssue(issue);
  const { ticket } = state;
  say('');
  say('#' + state.issue + '  枝: ' + ticket.branch + '  回: ' + state.round + '  合格にならなかった回数: ' + state.failures + ' / 上限 ' + state.limit);
  if (!fs.existsSync(ticket.folder)) {
    say('  作業フォルダは、もうありません。');
    return;
  }
  const facts = factsOf(ticket.folder, state.base);
  const run = (kind) => RUN_TEXT[runResult(state, facts.commit, kind).status];
  say('  今のコミット: ' + facts.commit.slice(0, 12) + '  比べる元: ' + state.base.slice(0, 12) + '  変わったファイル: ' + facts.files.length + '個');
  say('  壊す役: ' + (facts.breaker.needed ? '要る' : '要らない') + '（' + facts.breaker.reason + '）  手元の CI: ' + run('ci') + '  検索: ' + run('search'));
  const mismatches = openMismatches(state).flatMap((r) => r.data.mismatch);
  if (mismatches.length > 0) say('  壊す役が変えたもの: ' + mismatches.join('、'));
  // 検証役の報告の行は、まだないものとして見る（検索の判定は、当たりがなければ「該当なし」になるはずなので、欠けているものに数えない）。
  const lacking = [...lackingForPass(state, facts, { search: '該当なし', serious: false }), ...lackingForClean(state, ticket.folder)];
  for (const text of lacking) say('  欠けている: ' + text);
  const left = leftoverTests(ticket.folder);
  if (left.length > 0) say('  src/test/ に残っているファイル: ' + left.join('、'));
  const next = nextStep(state, facts);
  say('  次: ' + next.text);
  if (next.start !== null) {
    say('  手順のプログラム（issue-loop）に渡すもの: ' + JSON.stringify({
      issue: state.issue, ticket: path.join(state.dir, 'ticket.json').replace(/\\/g, '/'), maker: ticket.maker,
      start: next.start, round: state.round, limit: state.limit, breaker: facts.breaker.needed,
    }));
  }
}

function status([issue]) {
  const missing = missingRegistrations();
  say(missing.length === 0 ? '登録: 済み' : '登録: 足りない（status のほかは動きません）: ' + missing.join('、'));
  const shared = loadShared();
  say('検索のプログラム: ' + (searchProgram(shared) === null ? '登録なし' : '登録済み'));
  const issues = issue === undefined ? branchList(shared).map((entry) => entry.issue) : [issue];
  if (issues.length === 0) say('依頼票は、1つもありません。');
  issues.forEach(describe);
}

// ---------------------------------------------------------------
// 入口
// ---------------------------------------------------------------

const OPERATIONS = {
  start, change, sync, status, ci: rerun, github, extend, accept, repair, close, 'search-program': registerSearch,
  permit, register, permits: listPermits, revoke: revokePermits,
};

try {
  const [operation, ...args] = process.argv.slice(2);
  if (!Object.hasOwn(OPERATIONS, operation || '')) stop('操作は、' + Object.keys(OPERATIONS).join('、') + ' のどれかです');
  if (operation !== 'status') {
    const missing = missingRegistrations();
    if (missing.length > 0) stop('この仕組みは、まだ設定につながれていません。登録が足りないもの: ' + missing.join('、'));
  }
  OPERATIONS[operation](args);
} catch (e) {
  // 想定の外の異常も、記録を変えずに止める（書き終えたものは、そのまま残る）。
  console.error('止めました: ' + (e instanceof Stop ? '' : '（異常）') + e.message);
  process.exitCode = 1;
}
