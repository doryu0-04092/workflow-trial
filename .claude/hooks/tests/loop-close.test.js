// 終わった作業の記録の片付け（loop-cli.js の close）の試験。
// 存在理由: 合格したものがマージされたときだけ片付くことと、片付けたあとに、前の作業の止め方が残らず、
// ほかの作業の記録も壊れないことを確かめるため。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { BRANCH, makeRepo, report, expectBlock } = require('./loop-repo.js');

const MERGED = { state: 'MERGED' };
const CLOSE = 'node .claude/hooks/loop-cli.js close 1 7';

// 合格したコミットのプルリクエストがマージされた作業を、1つ用意する。コミットの番号を返す。
function finishWork(repo, ticket) {
  repo.start(ticket);
  const commit = repo.commit();
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '合格' });
  repo.setPull(commit, [], MERGED);
  return commit;
}

// フォルダの下の、すべてのファイルの名前と中身。
function contentsOf(folder) {
  return Object.fromEntries(fs.readdirSync(folder, { recursive: true, withFileTypes: true }).filter((entry) => entry.isFile())
    .map((entry) => path.join(entry.parentPath, entry.name)).sort()
    .map((file) => [path.relative(folder, file).replace(/\\/g, '/'), fs.readFileSync(file, 'utf8')]));
}

// 片付けた記録のフォルダの並び。
function closedPlaces(repo) {
  const folder = path.join(repo.storeDir, 'broken');
  return (fs.existsSync(folder) ? fs.readdirSync(folder) : []).filter((name) => name.startsWith('1-closed-')).map((name) => path.join(folder, name));
}

// close が止まり、理由が出て、記録が1つも変わらないことを見る。
function expectRefused(repo, reason, args = ['close', '1', '7']) {
  const before = contentsOf(repo.storeDir);
  const result = repo.cli(...args);
  assert.strictEqual(result.status, 1, result.stdout);
  assert.match(result.stderr, reason);
  assert.deepStrictEqual(contentsOf(repo.storeDir), before);
}

test('片付け: 合格の記録がないか、合格のあとに直しか依頼票の変更があると止まり、記録は変わらない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.setPull(repo.commit(), [], MERGED);
  repo.putGoodResults();
  const noPass = /片付けられません: プルリクエストのコミットに、今の依頼票での合格の記録がない/;
  expectRefused(repo, noPass);
  repo.putReport('verifier', { verdict: '合格' });
  repo.putReport('verifier', { verdict: '直し' });
  expectRefused(repo, noPass);
  repo.putReport('verifier', { verdict: '合格' });
  repo.cliOk('change', '1', repo.writeTicket({ conditions: ['1. 別のこと'] }));
  expectRefused(repo, noPass);
});

test('片付け: マージ済みでないか、合わせる先、枝、コミットのどれかが違うと止まり、記録は変わらない', (t) => {
  const repo = makeRepo(t);
  const commit = finishWork(repo);
  const other = repo.git(repo.main, 'rev-parse', 'HEAD');
  const cases = [
    [{ state: 'OPEN' }, /マージ済みではない/],
    [{ state: 'CLOSED' }, /マージ済みではない/],
    [{ ...MERGED, baseRefName: 'develop' }, /合わせる先が、依頼票の合わせる先（main）と違う/],
    [{ ...MERGED, headRefName: 'feat/9-other' }, /枝が、依頼票の枝（feat\/1-sample）と違う/],
    [{ ...MERGED, headRefOid: other }, /今の依頼票での合格の記録がない/],
  ];
  for (const [changes, reason] of cases) {
    repo.setPull(commit, [], changes);
    expectRefused(repo, reason);
  }
  assert.strictEqual(closedPlaces(repo).length, 0);
  // 同じ作業でも、すべてそろえば片付く。
  repo.setPull(commit, [], MERGED);
  assert.match(repo.cliOk('close', '1', '7'), /#1 の記録を片付けました/);
});

test('片付け: GitHub から読めないか、返ったものの形が違うか、番号がないと止まり、記録は変わらない', (t) => {
  const repo = makeRepo(t);
  const commit = finishWork(repo);
  const unreadable = /プルリクエストの状態を読めません/;
  for (const changes of [{ state: undefined }, { baseRefName: null }, { headRefName: '' }, { headRefOid: 1 }]) {
    repo.setPull(commit, [], { ...MERGED, ...changes });
    expectRefused(repo, unreadable);
  }
  for (const text of ['', 'x', 'null', '[]']) {
    repo.write(repo.bin, { 'pull.json': text });
    expectRefused(repo, unreadable);
  }
  repo.write(repo.bin, { 'gh.cmd': '@exit /b 1\r\n', gh: '#!/bin/sh\nexit 1\n' }); // 失敗で終わる gh
  expectRefused(repo, unreadable);
  for (const args of [['close', '1'], ['close', '1', 'x'], ['close', '1', '0']]) expectRefused(repo, /プルリクエストの番号を渡してください/, args);
});

test('片付け: 手元の CI か検索が動いている間は止まり、終わったか途中で落ちたあとは片付く', (t) => {
  const repo = makeRepo(t);
  finishWork(repo);
  const mark = repo.putRun({ search: null });
  expectRefused(repo, /手元の CI か検索が、まだ動いている/);
  const old = new Date(Date.now() - 60 * 60 * 1000);
  fs.utimesSync(mark, old, old); // 終わらないまま、上限の時間を過ぎた
  repo.cliOk('close', '1', '7');
});

test('片付け: 相談役では確認の画面が出て、役では止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const asked = repo.bash(CLOSE, { cwd: repo.main });
  assert.strictEqual(asked.decision, 'ask');
  assert.match(asked.reason, /#1 の確かめの記録を、終わった作業として片付けることを許します.*プルリクエスト（7）がマージ済み/);
  for (const type of ['executor', 'guard-editor', 'verifier', 'security-reviewer', 'breaker']) {
    expectBlock(repo.bash(CLOSE, { ...repo.agent(type), cwd: repo.main }), /相談役だけ/);
  }
});

test('片付け: 記録は消えずに別の場所に残り、枝に関わる止め方がなくなる', (t) => {
  const repo = makeRepo(t);
  finishWork(repo);
  const maker = repo.entered('executor'); // 終わりの確かめを通っていない役
  const other = repo.agent('executor');
  const write = (agent) => repo.gate('Write', { file_path: path.join(repo.work, 'src/x.txt') }, agent);
  expectBlock(write(other), /依頼票を Read で読んでいない/);
  const before = contentsOf(path.join(repo.storeDir, '1'));

  const said = repo.cliOk('close', '1', '7');
  const [place, ...rest] = closedPlaces(repo);
  assert.strictEqual(rest.length, 0);
  assert.ok(said.includes(path.basename(place))); // 残した場所が、画面に出る
  assert.deepStrictEqual(contentsOf(place), before);
  assert.ok(!fs.existsSync(path.join(repo.storeDir, '1')));
  assert.deepStrictEqual(repo.store.branchList(), []);
  assert.match(repo.cliOk('status'), /依頼票は、1つもありません/);

  // 役の書き込みとコミットは止まらず、外に出す操作は、依頼票のない枝と同じ確認の画面になる。
  for (const agent of [other, maker]) {
    assert.strictEqual(write(agent).decision, 'pass');
    assert.strictEqual(repo.bash("git commit -m 'x'", agent).decision, 'pass');
  }
  assert.strictEqual(maker.finish('終わりました').decision, 'pass');
  assert.strictEqual(repo.bash('git push origin ' + BRANCH).decision, 'ask');
  // 片付けた記録も、直接は変えられない。
  expectBlock(repo.gate('Write', { file_path: path.join(place, 'x.json') }), /agent-loop/);
});

test('片付け: 同じ番号でも別の番号でも、同じ枝で始め直せて、前の結果、合格、回数は引き継がれない', (t) => {
  const repo = makeRepo(t);
  finishWork(repo);
  repo.putReport('verifier', { verdict: '直し' });
  repo.putReport('verifier', { verdict: '合格' });
  const maker = repo.entered('executor');
  repo.cliOk('close', '1', '7');

  repo.start({ conditions: ['1. 別のこと'] });
  const state = repo.state();
  assert.strictEqual(state.failures, 0);
  assert.strictEqual(state.ofKind('reports').length, 0);
  assert.deepStrictEqual(repo.store.branchList(), [{ branch: BRANCH, issue: 1 }]);
  expectBlock(repo.bash('git push origin ' + BRANCH), /合格の記録がない/);
  // 前の役は、新しい依頼票を読むまで書けない。
  expectBlock(repo.gate('Write', { file_path: path.join(repo.work, 'src/x.txt') }, maker), /依頼票を Read で読んでいない/);
  assert.strictEqual(maker.enter().decision, 'pass');

  // もう一度終わらせても、前の記録は上書きされない。
  finishWork(repo, { conditions: ['1. 別のこと'] });
  repo.cliOk('close', '1', '7');
  assert.strictEqual(closedPlaces(repo).length, 2);
  repo.start({ issue: 2 });
  assert.deepStrictEqual(repo.store.branchList(), [{ branch: BRANCH, issue: 2 }]);
});

test('片付け: 枝を外したところで落ちても、ほかの操作は止まらず、もう一度 close を打つと終わる', (t) => {
  const repo = makeRepo(t);
  finishWork(repo);
  repo.store.closeBranch(BRANCH, 1); // 記録を移す前に落ちた形
  for (const command of ["git commit -m 'x'", './mvnw test']) assert.strictEqual(repo.bash(command, repo.agent('executor')).decision, 'pass', command);
  assert.strictEqual(repo.bash('git push origin ' + BRANCH).decision, 'ask');
  repo.cliOk('status');
  repo.cliOk('close', '1', '7');
  assert.strictEqual(closedPlaces(repo).length, 1);
  assert.deepStrictEqual(repo.store.branchList(), []);
  repo.start();
});

test('片付け: 作業をまたぐ記録を作り直しても、片付けた枝の対応は戻らない', (t) => {
  const repo = makeRepo(t);
  finishWork(repo);
  repo.cliOk('close', '1', '7');
  fs.appendFileSync(path.join(repo.storeDir, 'index.txt'), 'abc'); // 一覧の終わりが切れた形
  assert.doesNotMatch(repo.cliOk('repair', 'shared'), /#1/);
  assert.deepStrictEqual(repo.store.branchList(), []);
});

test('片付け: 別の作業の壊す役が動いている間に片付けても、前後の比べは食い違わず、別の作業の記録も残る', (t) => {
  const repo = makeRepo(t);
  finishWork(repo);
  const branch = 'feat/2-other';
  const folder = path.join(repo.root, 'other');
  repo.git(repo.main, 'worktree', 'add', '--quiet', '-b', branch, folder);
  repo.start({ issue: 2, branch, folder });
  repo.write(folder, { 'src/main/java/Other.java': 'package sample;\n\nclass Other {\n}\n' });
  repo.git(folder, 'add', '--all');
  repo.git(folder, 'commit', '--quiet', '-m', 'x');
  const { agent, finish } = repo.agent('breaker');
  const entered = repo.gate('Read', { file_path: path.join(repo.storeDir, '2', 'ticket.json') }, { agent, cwd: folder });
  assert.strictEqual(entered.decision, 'pass', entered.reason);

  repo.cliOk('close', '1', '7');
  assert.deepStrictEqual(repo.store.branchList(), [{ branch, issue: 2 }]);
  assert.strictEqual(finish(report({ 回: 1, 失敗したテスト: 0, 重大な欠陥: 'なし' })).decision, 'pass');
  const { data } = repo.store.loadIssue(2).ofKind('reports').pop();
  assert.deepStrictEqual(data.mismatch, []);
  assert.strictEqual(data.usable, true);
});
