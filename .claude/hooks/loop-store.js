// 役の確かめを順番に回す仕組みの、記録の読み書きと、合格の条件の部品。
// 存在理由: 依頼の内容、回数、各役の結果を、役の報告の文ではなく機械の記録で持ち、
// 記録がなくなったか壊れているときに、気づかずに通ることを防ぐため。
//
// 置き場所: 作業フォルダどうしで共有する Git の記録の下の agent-loop/（手元だけ。コミットには入らない）。
//   index.txt               作業をまたぐ記録の一覧
//   search-program.json     検索のプログラムの登録
//   branches/、agents/      枝と依頼票の対応（片付けた印も）、役と依頼票の結び付け
//   broken/                 作り直す前の壊れた記録と、終わって片付けた作業の記録。判定には使わない
//   permits/                まとめて取った許可と登録（loop-permit.js）。独自の一覧を持ち、作業をまたぐ記録には数えない
//                           （許可の記録だけがあるときや、それが壊れたときに、ほかの作業を止めないため）
//   <Issue番号>/            作業ごとの記録
//     index.txt             この作業の記録の一覧（1行に、中身の指紋と名前）
//     ticket.json           依頼票。役が最初に読む
//     now.json              今の回などの案内。hook が書き直すもので、判定には使わない
//     runs/                 自動の確認を始めた印。番号のいちばん大きい印の結果を、判定に使う（結果がなければ、合格にならない）。
//                           一覧には載らないので、壊す役の前後の比べ（loop-snapshot.js）で、消えたか変わっていないかを見る
//     ほかのフォルダ        記録。種類ごと（bases、reports、ci、search、accepts など）に分ける
//
// 書き方の決まり:
//   記録は、別の名前で書いてから名前を変え、そのあとで一覧に1行足す（書きかけを見せないため）。
//   依頼票と検索の登録のほかは、書いたものを書き直さない。同じ名前の行が2つあれば、後ろの行が今の中身。
//   読むときは、一覧のすべての記録の中身を指紋と比べる。合わないか、なければ「壊れている」とする。
//   一覧の順番が、記録の前後の順番になる。
//   一覧に足すのは1回の書き込みで行い、同時に終わった役の行が混ざらないようにする。

'use strict';

const path = require('path');
const fs = require('fs');
const crypto = require('crypto');
const { commonDir, resolveCommit, runGit, uncommittedFiles, outsideFiles } = require('./loop-diff.js');

// 回数の初めの上限（責任者の決定）。
const FIRST_LIMIT = 3;

// 手元の CI の時間の上限（ミリ秒）。始めた印だけがあって、この時間に余裕を足した時間を過ぎたら、途中で落ちたとみなす。
const RUN_LIMIT = 5 * 60 * 1000;
const RUN_GRACE = 60 * 1000;

const INDEX = 'index.txt';

// 決めた時間だけ待つ。Atomics.wait は、だれも起こさない場所を待つことで、処理を止めておく書き方。
function sleep(ms) {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

// 中身の指紋（SHA-256）。
function fingerprint(data) {
  return crypto.createHash('sha256').update(data).digest('hex');
}

// 重ならない名前を作るための、でたらめな文字。
function randomName() {
  return crypto.randomBytes(8).toString('hex');
}

// ---------------------------------------------------------------
// ファイルの読み書き
// ---------------------------------------------------------------

// 記録の置き場所。
function storeDir() {
  return path.join(commonDir(), 'agent-loop');
}

// まとめて取った許可と登録の置き場所。
const PERMITS = 'permits';
function permitRoot() {
  return path.join(storeDir(), PERMITS);
}

function issueDir(issue) {
  if (!/^[1-9]\d{0,8}$/.test(String(issue))) throw new Error('Issue の番号の形が違います');
  return path.join(storeDir(), String(issue));
}

// 別の名前で書いてから、名前を変える。Windows では、ほかのプログラムが開いている間は名前を変えられないことがあるので、少し待ってやり直す。
function writeWhole(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const draft = path.join(path.dirname(file), '.tmp-' + randomName());
  fs.writeFileSync(draft, data);
  for (let tries = 0; ; tries++) {
    try {
      fs.renameSync(draft, file);
      return;
    } catch (e) {
      if (tries >= 20) throw e;
      sleep(50);
    }
  }
}

// 記録を1つ書いて、一覧に足す。data が文字かバイトの並びでなければ、JSON にする。
function addRecord(dir, name, data) {
  const raw = typeof data === 'string' || Buffer.isBuffer(data) ? data : JSON.stringify(data, null, 2) + '\n';
  writeWhole(path.join(dir, name), raw);
  fs.appendFileSync(path.join(dir, INDEX), fingerprint(raw) + ' ' + name + '\n');
}

// 一覧と記録を1回読む。戻り値は { name, pos, data } の並び（一覧の順）。pos は、一覧の何行目か。
function readBook(dir) {
  const text = fs.readFileSync(path.join(dir, INDEX), 'utf8');
  if (text !== '' && !text.endsWith('\n')) throw new Error('一覧の終わりが切れています');
  const latest = new Map();
  text.split('\n').slice(0, -1).forEach((line, pos) => {
    const found = /^([0-9a-f]{64}) ([\w./-]+)$/.exec(line);
    if (found === null) throw new Error('一覧の形が違います');
    latest.set(found[2], { hash: found[1], pos });
  });
  return [...latest].map(([name, { hash, pos }]) => {
    const raw = fs.readFileSync(path.join(dir, name));
    if (fingerprint(raw) !== hash) throw new Error('中身が、書いたときと違います: ' + name);
    return { name, pos, data: name.endsWith('.json') ? JSON.parse(raw.toString('utf8')) : null };
  }).sort((a, b) => a.pos - b.pos);
}

// 一覧と記録を読む。書いている途中のずれかもしれないので、少し待ってやり直し、直らなければ「壊れている」として例外を投げる。
function loadBook(dir, label) {
  for (let tries = 0; ; tries++) {
    try {
      return readBook(dir);
    } catch (e) {
      if (tries >= 5) throw new Error(label + 'の記録がなくなったか、壊れています（' + e.message.split('\n')[0] + '）');
      sleep(100);
    }
  }
}

// ---------------------------------------------------------------
// 作業をまたぐ記録
// ---------------------------------------------------------------

// 作業をまたぐ記録を読む。まだ何も書いていなければ（許可の置き場所だけがあるときも）、空の並び。
function loadShared() {
  const dir = storeDir();
  if (!fs.existsSync(dir)) return [];
  const written = fs.readdirSync(dir).filter((name) => !name.startsWith('.tmp-') && name !== PERMITS);
  return written.length === 0 ? [] : loadBook(dir, '作業をまたぐもの');
}

// 枝と依頼票の対応の一覧（{ branch, issue } の並び）。片付けた印（closed）より前に書かれた対応は除く。
//   shared は、一覧の順に並んだ記録。壊れた記録から読めた分だけを渡すこともある（loop-cli.js の repair）。
function branchList(shared = loadShared()) {
  const found = new Map();
  for (const { data } of shared.filter((r) => r.name.startsWith('branches/'))) {
    if (data.closed) found.delete(data.branch);
    else found.set(data.branch, data);
  }
  return [...found.values()];
}

// 枝と依頼票の対応の、記録の名前の頭。Issue の番号も入れるのは、片付けた枝を別の Issue で使うときに、前の記録を書き直さないため
// （書き直すと、途中で落ちたときに、一覧と中身が合わなくなる）。
function branchRecord(branch, issue) {
  return 'branches/' + fingerprint(branch).slice(0, 16) + '-' + issue;
}

function addBranch(branch, issue) {
  addRecord(storeDir(), branchRecord(branch, issue) + '.json', { branch, issue });
}

// 枝を、対応の一覧から外す。前の記録は消さず、片付けた印を足す（1つの追記で済むので、途中で落ちても、ほかの記録は読める）。
function closeBranch(branch, issue) {
  addRecord(storeDir(), branchRecord(branch, issue) + '-closed-' + randomName() + '.json', { branch, issue, closed: true });
}

// 登録した検索のプログラム（{ program, files: [{ file, hash }] }）。なければ null。
function searchProgram(shared = loadShared()) {
  const found = shared.find((r) => r.name === 'search-program.json');
  return found === undefined ? null : found.data;
}

// 役（agent_id）と依頼票の、いちばん新しい結び付け。まだ終わっていないものだけを返す。なければ null。
//   終わった役が、あとからもう一度動かされたときは、依頼票を読み直すまで、結び付いていないものとして扱う。
function openBinding(agentId, shared = loadShared()) {
  const base = 'agents/' + fingerprint(agentId).slice(0, 16) + '-';
  const mine = shared.filter((r) => r.name.startsWith(base));
  const last = mine.filter((r) => r.data.kind === 'bound').pop();
  if (last === undefined || mine.some((r) => r.data.kind === 'done' && r.data.id === last.data.id)) return null;
  return last.data;
}

// 役と依頼票を結び付ける。data には、役の種類、Issue、依頼票の指紋、コミット、比べる元、回を入れる。
function bind(agentId, data) {
  const id = randomName();
  const binding = { kind: 'bound', id, ...data };
  addRecord(storeDir(), 'agents/' + fingerprint(agentId).slice(0, 16) + '-' + id + '.json', binding);
  return binding;
}

// 結び付けを終わらせる。
function finishBinding(agentId, binding) {
  addRecord(storeDir(), 'agents/' + fingerprint(agentId).slice(0, 16) + '-' + binding.id + '-done.json', { kind: 'done', id: binding.id });
}

// この作業の、まだ終わっていない結び付けのすべてを、{ data, finish } の並びで返す。finish は、その結び付けを終わらせる関数。
function openBindings(state, shared) {
  const done = new Set(shared.filter((r) => r.data !== null && r.data.kind === 'done').map((r) => r.data.id));
  return shared.filter((r) => r.name.startsWith('agents/') && r.data.kind === 'bound' && !done.has(r.data.id) && r.data.issue === state.issue)
    .map((r) => ({
      data: r.data,
      finish: () => addRecord(storeDir(), r.name.replace(/\.json$/, '-done.json'), { kind: 'done', id: r.data.id }),
    }));
}

// 終わりの確かめを通らずに消えた壊す役（途中で落ちたものなど）の結び付け。
function abandonedBreakers(state, shared) {
  return openBindings(state, shared).filter(({ data }) => data.role === 'breaker');
}

// ---------------------------------------------------------------
// 依頼票
// ---------------------------------------------------------------

const MAKERS = ['executor', 'guard-editor'];

// 役の定義の名前（agent_type）から、この仕組みでの役の種類を求める。関わらない役なら null。
function roleOf(agentType) {
  if (MAKERS.includes(agentType)) return 'maker';
  return { 'security-reviewer': 'security', breaker: 'breaker', verifier: 'verifier' }[agentType] || null;
}

// 依頼票を確かめて、決めた項目だけを決めた順に並べたものを返す。欠けているか形が違えば、理由を並べた例外を投げる。
function readTicket(data) {
  const wrong = [];
  const check = (ok, text) => { if (!ok) wrong.push(text); };
  const isText = (value) => typeof value === 'string' && value.trim() !== '';
  const isList = (value) => Array.isArray(value) && value.length > 0 && value.every(isText);
  const given = data !== null && typeof data === 'object' ? data : {};
  check(Number.isInteger(given.issue) && given.issue > 0, 'issue（Issue の番号。数）');
  check(isText(given.branch) && /^[\w.][\w./-]*$/.test(given.branch), 'branch（作業する枝）');
  check(isText(given.folder) && path.isAbsolute(given.folder), 'folder（作業フォルダの絶対パス）');
  check(isText(given.target) && /^[\w.-]+\/[\w.][\w./-]*$/.test(given.target), 'target（合わせる先の枝。origin/main の形）');
  check(isList(given.conditions), 'conditions（完了条件の並び）');
  check(isList(given.files) && given.files.every((file) => !/^\/|\\|[*?]/.test(file) && !file.split('/').some((n) => n === '.' || n === '..')),
    'files（直してよいファイルの並び。リポジトリの一番上からの / 区切り。/ で終わるものは、その下のすべて）');
  check(isList(given.securityItems), 'securityItems（セキュリティ確認役が見る項目の並び）');
  check(MAKERS.includes(given.maker), 'maker（作る役の種類。' + MAKERS.join(' か ') + '）');
  if (wrong.length === 0) check(given.target.slice(given.target.indexOf('/') + 1) !== given.branch, 'branch（合わせる先と同じ枝では作業できない）');
  if (wrong.length > 0) throw new Error('依頼票に、欠けているか形の違う項目があります: ' + wrong.join('、'));
  const { issue, branch, folder, target, conditions, files, securityItems, maker } = given;
  return { issue, branch, folder: path.resolve(folder), target, conditions, files, securityItems, maker };
}

function ticketId(ticket) {
  return fingerprint(JSON.stringify(ticket));
}

// ---------------------------------------------------------------
// 作業ごとの記録
// ---------------------------------------------------------------

// 作業ごとの記録に1つ足す。kind は種類で、フォルダの名前にもなる。label は、見て分かるための名前。
function addToIssue(issue, kind, data, label = kind) {
  const name = kind + '/' + label + '-' + randomName() + '.json';
  addRecord(issueDir(issue), name, { kind, at: new Date().toISOString(), ...data });
  return name;
}

// 依頼票を書く（今の依頼票と、変える前のものを残すための写し）。
function writeTicket(ticket) {
  addToIssue(ticket.issue, 'tickets', { ticket });
  addRecord(issueDir(ticket.issue), 'ticket.json', ticket);
}

// 作業ごとの記録を読んで、今の状態にまとめる。
//   base: 比べる元（合わせる先の枝の番号）。failures: 合格にならなかった回数。limit: その上限。round: 今の回。
function loadIssue(issue) {
  const records = loadBook(issueDir(issue), '#' + issue + ' ');
  const ofKind = (kind) => records.filter((r) => r.data !== null && r.data.kind === kind);
  const stored = records.find((r) => r.name === 'ticket.json');
  const base = ofKind('bases').pop();
  if (stored === undefined || base === undefined) throw new Error('#' + issue + ' の記録に、依頼票か比べる元がありません');
  const ticket = readTicket(stored.data);
  const carry = ofKind('carries').pop();
  const failures = (carry === undefined ? 0 : carry.data.failures) + countFailures(records);
  const limit = (carry === undefined ? FIRST_LIMIT : carry.data.limit) + ofKind('extends').length;
  return {
    issue: ticket.issue, dir: issueDir(issue), records, ofKind, ticket, ticketId: ticketId(ticket),
    base: base.data.commit, failures, limit, round: failures + 1, atLimit: failures >= limit,
  };
}

// 合格にならなかった回数。検証役の「直し」と「判断が必要」は判定のたびに、GitHub の CI の失敗はコミットごとに1回と数える。
function countFailures(records) {
  const data = records.map((r) => r.data).filter((d) => d !== null);
  const verdicts = data.filter((d) => d.kind === 'reports' && d.role === 'verifier' && d.usable && d.verdict !== '合格');
  const commits = new Set(data.filter((d) => d.kind === 'github' && d.result === 'failure').map((d) => d.commit));
  return verdicts.length + commits.size;
}

// 記録が、今の依頼票の、このコミットについてのものか。isFresh は、比べる元も同じか。
function isSame(state, commit, record) {
  return record.data.ticket === state.ticketId && record.data.commit === commit;
}
function isFresh(state, commit, record) {
  return isSame(state, commit, record) && record.data.base === state.base;
}

// 責任者の許可（what: security、serious、search）が、この記録に効くか。壊す役の食い違いの許可は、openMismatches で見る。
//   許可より前に書かれた記録にだけ効く（許可のあとに見つかったものまで、通さないため）。
function isAccepted(state, commit, what, record) {
  return state.ofKind('accepts').some((r) => r.data.what === what && isSame(state, commit, r) && r.pos > record.pos);
}

// 役の報告のうち、使えるもの。role を渡すと、その役のものだけ。
function usableReports(state, commit, role) {
  return state.ofKind('reports').filter((r) => r.data.usable && isSame(state, commit, r) && (role === undefined || r.data.role === role));
}

// 「重大な欠陥: あり」の報告のうち、責任者の許可を待っているもの。
function waitingSerious(state, commit) {
  return usableReports(state, commit).filter((r) => r.data.serious && !isAccepted(state, commit, 'serious', r));
}

// 壊す役の前後の比べで、食い違いがあり、元に戻したことの許可もまだない報告（「使えない」報告も含む）。
//   食い違いは、作業フォルダや Git の設定に残っているもので、コミットや依頼票が変わっても消えない。
//   そのため、どのコミットと依頼票のときの食い違いも、許可が出るまで残す。
function openMismatches(state) {
  return state.ofKind('reports').filter((r) => r.data.role === 'breaker' && r.data.mismatch.length > 0
    && !state.ofKind('accepts').some((a) => a.data.what === 'breaker' && a.pos > r.pos));
}

// 壊す役が書いたテストの名前（どの回のものも）。
function breakerFiles(state) {
  return new Set(state.ofKind('reports').filter((r) => r.data.role === 'breaker').flatMap((r) => r.data.tests.map((t) => t.file)));
}

// ---------------------------------------------------------------
// 手元の CI と検索の、始めた印と結果
// ---------------------------------------------------------------

// 同じ内容（コミット、依頼票、比べる元）の実行をまとめる名前。
function runKey(state, commit) {
  return commit.slice(0, 16) + '-' + fingerprint(state.ticketId + ' ' + state.base).slice(0, 16);
}

// いちばん新しい実行の番号（1から）と、始めた印のファイル。まだなら、番号は 0。
function latestStart(state, commit) {
  const dir = path.join(state.dir, 'runs');
  const key = runKey(state, commit);
  const numbers = (fs.existsSync(dir) ? fs.readdirSync(dir) : [])
    .map((name) => /^(.+)-(\d+)\.start$/.exec(name))
    .filter((found) => found !== null && found[1] === key)
    .map((found) => Number(found[2]));
  const number = Math.max(0, ...numbers);
  return { key, number, file: path.join(dir, key + '-' + number + '.start') };
}

// いちばん新しい実行の結果。kind は ci か search。
//   status: 結果の記録にあるもの（success、failure、timeout、none（当たりなし）、hits（当たりあり））か、
//     未実行（missing）、実行中（running）、途中で落ちた（died）。
function runResult(state, commit, kind) {
  const { key, number, file } = latestStart(state, commit);
  if (number === 0) return { status: 'missing', pos: -1 };
  const found = state.ofKind(kind).find((r) => r.data.run === key + '-' + number);
  if (found !== undefined) return { ...found.data, pos: found.pos };
  const age = Date.now() - fs.statSync(file).mtimeMs;
  return { status: age > RUN_LIMIT + RUN_GRACE ? 'died' : 'running', pos: -1 };
}

// 手元の CI か検索が、まだ動いているか。どのコミットのときに始めたものも見る（記録を片付けたあとに、結果が書き足されないようにするため）。
function hasRunning(state) {
  const dir = path.join(state.dir, 'runs');
  const names = fs.existsSync(dir) ? fs.readdirSync(dir).filter((name) => name.endsWith('.start')) : [];
  return names.some((name) => {
    const run = name.replace(/\.start$/, '');
    const isDone = ['ci', 'search'].every((kind) => state.ofKind(kind).some((r) => r.data.run === run));
    return !isDone && Date.now() - fs.statSync(path.join(dir, name)).mtimeMs <= RUN_LIMIT + RUN_GRACE;
  });
}

const RUN_TEXT = {
  success: '成功', failure: '失敗', timeout: '時間切れ', none: '当たりなし', hits: '当たりあり',
  missing: '未実行', running: '実行中', died: '途中で落ちた',
};

// ---------------------------------------------------------------
// 合格の条件
// ---------------------------------------------------------------

// 検証役の合格を受け付ける条件のうち、欠けているものを、理由の並びで返す。空なら、すべて満たす。
//   facts: 今のコミットの差分の情報（loop-diff.js の factsOf）。
//   own: 検証役の報告の、検索の判定（search）と重大な欠陥（serious）。
//   番号は、Issue の「検証役の合格を受け付ける条件」の番号。
function lackingForPass(state, facts, own) {
  const { commit } = facts;
  const lacking = [];
  if (facts.branch !== state.ticket.branch) lacking.push('作業フォルダが、依頼票の枝にいない');
  if (facts.files.length === 0) lacking.push('比べる元からの差分が空');

  // 1. 手元の CI
  const ci = runResult(state, commit, 'ci');
  if (ci.status !== 'success') lacking.push('手元の CI が成功していない（' + RUN_TEXT[ci.status] + '）');
  else if (facts.changesMainCode && ci.ran < 1) lacking.push('本番のコードが変わったのに、流れたテストが0件');

  // 2. 検索
  const search = runResult(state, commit, 'search');
  if (search.status !== 'none' && search.status !== 'hits') {
    lacking.push('検索が終わっていない（' + RUN_TEXT[search.status] + '）');
  } else if (!isAccepted(state, commit, 'search', search)) {
    const wanted = search.status === 'none' ? '該当なし' : 'すべて問題なし';
    if (own.search !== wanted) lacking.push('検索は「' + RUN_TEXT[search.status] + '」なので、「検索の判定: ' + wanted + '」でなければ合格にできない');
  }

  // 3. セキュリティ確認役。悪い結果は、比べる元が変わっても残す。よい結果は、今の比べる元のものだけを使う。
  const security = usableReports(state, commit, 'security');
  if (!security.some((r) => isFresh(state, commit, r))) lacking.push('セキュリティ確認役の、今の内容についての結果がない');
  for (const r of security) {
    if (r.data.verdict !== '問題なし' && !isAccepted(state, commit, 'security', r)) {
      lacking.push('セキュリティ確認役の判定に「' + r.data.verdict + '」がある（直さずに通せるのは、責任者が許可したときだけ）');
    }
  }

  // 4. 壊す役
  if (openMismatches(state).length > 0) lacking.push('壊す役の前後の比べに、食い違いがある');
  if (facts.breaker.needed && !cleanBreakerReport(state, commit)) lacking.push('壊す役の、今の内容についての結果がない');

  // 5. 重大な欠陥
  for (const r of usableReports(state, commit)) {
    if (r.data.serious && !isAccepted(state, commit, 'serious', r)) {
      lacking.push(ROLE_TEXT[r.data.role] + 'の報告に「重大な欠陥: あり」がある（直さずに通せるのは、責任者が許可したときだけ）');
    }
  }
  if (own.serious) lacking.push('この報告が「重大な欠陥: あり」になっている');

  // 6. 範囲の外の変更
  const outside = outsideFiles(facts.files, state.ticket.files);
  if (outside.length > 0) lacking.push('依頼票の範囲にないファイルが変わっている: ' + outside.join('、'));

  // 8. 回数
  if (state.atLimit) lacking.push('合格にならなかった回数が、上限（' + state.limit + '回）に達している');
  return lacking;
}

// 7. まだコミットしていない変更（壊す役が書いたテストと、始めたときからあった記録に入っていないファイルを除く）。
function lackingForClean(state, folder) {
  const known = breakerFiles(state);
  for (const r of state.ofKind('starts')) r.data.untracked.forEach((file) => known.add(file));
  const left = uncommittedFiles(folder).filter(({ code, file }) => code !== '??' || !known.has(file));
  return left.length === 0 ? [] : ['作業フォルダに、まだコミットしていない変更がある: ' + left.map((e) => e.file).join('、')];
}

const ROLE_TEXT = { maker: '作る役', security: 'セキュリティ確認役', breaker: '壊す役', verifier: '検証役' };

// 壊す役の、食い違いのない、今の内容についての結果があるか。
function cleanBreakerReport(state, commit) {
  return usableReports(state, commit, 'breaker').some((r) => isFresh(state, commit, r) && r.data.mismatch.length === 0);
}

// このコミットに、今も効く合格の記録があるか。欠けているものを、理由の並びで返す。空なら、外に出せる。
//   facts は、出すコミットについてのもの。合格のあとに足された結果も見るため、条件をもう一度確かめる。
function lackingForRelease(state, facts) {
  const last = usableReports(state, facts.commit, 'verifier').filter((r) => isFresh(state, facts.commit, r)).pop();
  if (last === undefined || last.data.verdict !== '合格') return ['このコミットの、今の依頼票についての合格の記録がない'];
  return lackingForPass(state, facts, { search: last.data.search, serious: last.data.serious });
}

// ---------------------------------------------------------------
// 流すテスト
// ---------------------------------------------------------------

// 流すテストの行の値を読む。形が違えば null。「なし」は空の並び。
function readTestLine(value) {
  if (value === 'なし') return [];
  return /^[A-Za-z0-9_#.]+(?:,[A-Za-z0-9_#.]+)*$/.test(value) ? value.split(',') : null;
}

// テストの名前から、クラスの名前だけ（# の前の、最後の . の後ろ）を取り出す。
function testClass(name) {
  return name.split('#')[0].split('.').pop();
}

// このコミットで流すテストの並び。作る役の報告の行がなければ null。
//   同じコミットの報告の行を優先する。同じコミットで失敗したテストは、行から外れていても足す。
function testsToRun(state, commit) {
  const lines = state.ofKind('reports').filter((r) => r.data.role === 'maker' && r.data.usable && Array.isArray(r.data.testsToRun));
  const line = lines.filter((r) => r.data.commit === commit).pop() || lines.pop();
  if (line === undefined) return null;
  const tests = [...line.data.testsToRun];
  const failed = state.ofKind('ci').filter((r) => r.data.commit === commit).flatMap((r) => r.data.failedClasses);
  for (const name of failed) if (!tests.some((t) => !t.includes('#') && testClass(t) === name)) tests.push(name);
  return tests;
}

// ---------------------------------------------------------------
// 案内
// ---------------------------------------------------------------

// 役が依頼票と一緒に読む案内（now.json）を書き直す。判定には使わない。
function writeNow(state, facts) {
  const { commit } = facts;
  const show = (r) => ({ ...r.data, status: RUN_TEXT[r.data.status] });
  writeWhole(path.join(state.dir, 'now.json'), JSON.stringify({
    回: state.round,
    上限: state.limit,
    今のコミット: commit,
    差分を見る元のコミット: facts.from,
    壊す役: facts.breaker,
    変わったファイル: facts.files,
    依頼票の範囲にないファイル: outsideFiles(facts.files, state.ticket.files),
    手元のCI: state.ofKind('ci').filter((r) => isSame(state, commit, r)).map(show),
    検索: state.ofKind('search').filter((r) => isSame(state, commit, r)).map(show),
    責任者の許可: state.ofKind('accepts').filter((r) => isSame(state, commit, r)).map((r) => r.data.what),
    報告: usableReports(state, commit).map((r) => ({
      役: ROLE_TEXT[r.data.role], 回: r.data.round, 判定: r.data.verdict, 重大な欠陥: r.data.serious, ファイル: path.join(state.dir, r.name),
    })),
  }, null, 2) + '\n');
}

// コミットが、手元の記録にあるか。
function hasCommit(folder, commit) {
  return resolveCommit(folder, commit) !== null;
}

// first が second の元（祖先）にあるか。
function isAncestor(folder, first, second) {
  const { status } = runGit(folder, ['merge-base', '--is-ancestor', first, second]);
  if (status > 1) throw new Error('コミットの前後を調べられません');
  return status === 0;
}

module.exports = {
  RUN_LIMIT, RUN_TEXT, ROLE_TEXT, INDEX,
  sleep, fingerprint, randomName, storeDir, permitRoot, issueDir, writeWhole, addRecord, readBook, loadBook,
  loadShared, branchList, addBranch, closeBranch, searchProgram, openBinding, bind, finishBinding, openBindings, abandonedBreakers,
  roleOf, readTicket, ticketId, addToIssue, writeTicket, loadIssue, countFailures,
  isSame, isFresh, isAccepted, usableReports, waitingSerious, openMismatches, breakerFiles, cleanBreakerReport,
  latestStart, runResult, hasRunning, lackingForPass, lackingForClean, lackingForRelease,
  readTestLine, testClass, testsToRun, writeNow, hasCommit, isAncestor,
};
