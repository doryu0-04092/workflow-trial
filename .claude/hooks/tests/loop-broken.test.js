// 記録や Git に異常があるときの試験（Issue の完了条件 12）と、スクリプトの書き方の試験（16）。
// 存在理由: 異常のときに通らずに止まることと、作り直しても回数が減らないこと、同時に書いても記録が失われないことを確かめるため。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const { BRANCH, makeRepo, report, passReport, expectBlock } = require('./loop-repo.js');

const HOOKS = path.resolve(__dirname, '..');

// 記録を壊すやり方。
const BREAKS = {
  記録の1つを書き換えた: (dir) => {
    const name = fs.readdirSync(path.join(dir, 'reports'))[0];
    fs.appendFileSync(path.join(dir, 'reports', name), ' ');
  },
  記録の1つを消した: (dir) => fs.rmSync(path.join(dir, 'reports', fs.readdirSync(path.join(dir, 'reports'))[0])),
  依頼票を書き換えた: (dir) => fs.writeFileSync(path.join(dir, 'ticket.json'), '{}'),
  一覧を消した: (dir) => fs.rmSync(path.join(dir, 'index.txt')),
  一覧の終わりが切れた: (dir) => fs.appendFileSync(path.join(dir, 'index.txt'), 'abc'),
  フォルダを消した: (dir) => fs.rmSync(dir, { recursive: true }),
};

for (const [name, breakIt] of Object.entries(BREAKS)) {
  test('完了条件12: ' + name + 'とき、入口、書き込み、終わり、外に出す前のどれも止まり、repair のあとも回数は減らない', (t) => {
    const repo = makeRepo(t);
    const ticket = repo.writeTicket();
    repo.cliOk('start', ticket);
    repo.commit();
    repo.putGoodResults();
    repo.putReport('verifier', { verdict: '直し' });
    const maker = repo.entered('executor');
    const verifier = repo.entered('verifier');
    assert.match(repo.cli('repair', '1').stderr, /壊れていません/);

    breakIt(path.join(repo.storeDir, '1'));
    const broken = /壊れています|記録がありません/;
    if (name !== 'フォルダを消した') expectBlock(repo.agent('security-reviewer').enter(), broken);
    expectBlock(repo.gate('Write', { file_path: path.join(repo.work, 'src/x.txt') }, maker), broken);
    expectBlock(verifier.finish(passReport({ 回: 2 })), broken);
    expectBlock(repo.bash('git push origin ' + BRANCH), broken);
    assert.strictEqual(repo.cli('ci', '1').status, 1);

    // 読めない記録があるので、上限に達したものとして作り直す。
    repo.cliOk('repair', '1', ticket);
    const state = repo.state();
    assert.strictEqual(state.failures, 3);
    assert.strictEqual(state.atLimit, true);
    assert.strictEqual(state.ofKind('reports').length, 0);
    expectBlock(repo.agent('executor').enter(), /上限/);
    repo.cliOk('extend', '1');
    repo.entered('executor');
  });
}

test('完了条件12: repair は、元の依頼票と違う依頼票と、依頼票が読めないのに渡されないときを断る', (t) => {
  const repo = makeRepo(t);
  repo.start();
  fs.appendFileSync(path.join(repo.storeDir, '1', 'index.txt'), 'abc');
  assert.match(repo.cli('repair', '1', repo.writeTicket({ conditions: ['別'] })).stderr, /中身が違います/);
  fs.rmSync(path.join(repo.storeDir, '1'), { recursive: true });
  assert.match(repo.cli('repair', '1').stderr, /依頼票のファイルも渡してください/);
  assert.match(repo.cli('start', repo.writeTicket()).stderr, /repair/);
});

test('完了条件12: 作業をまたぐ記録が壊れたときも止まり、repair shared で枝との対応が戻る', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  const maker = repo.entered('executor');
  fs.rmSync(path.join(repo.storeDir, 'index.txt'));
  const broken = /作業をまたぐものの記録がなくなったか、壊れています/;
  expectBlock(repo.gate('Write', { file_path: path.join(repo.work, 'src/x.txt') }, maker), broken);
  expectBlock(maker.finish('x'), broken);
  expectBlock(repo.bash('git push origin ' + BRANCH), broken);
  assert.match(repo.cliOk('repair', 'shared'), new RegExp('#1: ' + BRANCH));
  assert.deepStrictEqual(repo.store.branchList(), [{ branch: BRANCH, issue: 1 }]);
  // 役の結び付けは引き継がないので、動いていた役は、依頼票を読み直すまで書けない。
  expectBlock(repo.gate('Write', { file_path: path.join(repo.work, 'src/x.txt') }, maker), /依頼票を Read で読んでいない/);
  assert.match(repo.cli('repair', 'shared').stderr, /壊れていません/);
});

test('完了条件12: 入力が JSON でないか、形が違うとき、どちらの hook も止める', (t) => {
  const repo = makeRepo(t);
  for (const input of ['', 'x', 'null', '[]', '{"tool_name":"Bash"}', '{"tool_name":"Bash","tool_input":{},"cwd":"."}', '{"tool_name":"Edit","tool_input":{},"cwd":"."}']) {
    expectBlock(repo.hook('loop-gate.js', input), /止めました/);
  }
  for (const input of ['', 'x', 'null']) expectBlock(repo.hook('loop-finish.js', input), /止めました/);
});

test('完了条件12: Git の記録が読めないとき、依頼票のある作業は止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  const maker = repo.entered('executor');
  const verifier = repo.entered('verifier');
  // 作業フォルダの今のコミットを、Git が読めない中身にする。
  const head = path.join(repo.main, '.git', 'worktrees', 'work', 'HEAD');
  const before = fs.readFileSync(head);
  fs.writeFileSync(head, 'broken\n');
  assert.strictEqual(verifier.finish(passReport()).decision, 'block');
  assert.strictEqual(repo.agent('verifier').enter().decision, 'block');
  assert.strictEqual(repo.gate('Write', { file_path: path.join(repo.work, 'src/x.txt') }, repo.agent('executor')).decision, 'block');
  assert.strictEqual(repo.bash('git push origin ' + BRANCH).decision, 'block');
  assert.strictEqual(repo.cli('status').status, 1);
  fs.writeFileSync(head, before);
  assert.strictEqual(maker.finish(report({ 回: 1, 結果: '完了', 重大な欠陥: 'なし' })).decision, 'pass');
});

test('完了条件12: 複数の役が同時に終わっても、結果がすべて残る', async (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  const before = repo.state().ofKind('reports').length;
  const agents = Array.from({ length: 8 }, () => repo.entered('security-reviewer'));
  const message = report({ 回: 1, 判定: '問題なし', 重大な欠陥: 'なし' });
  await Promise.all(agents.map(({ agent }) => new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [path.join(repo.main, '.claude', 'hooks', 'loop-finish.js')], { stdio: ['pipe', 'ignore', 'pipe'] });
    let said = '';
    child.stderr.on('data', (chunk) => { said += chunk; });
    child.on('close', (code) => (code === 0 ? resolve() : reject(new Error(said))));
    child.stdin.end(JSON.stringify({ ...agent, last_assistant_message: message }));
  })));
  const reports = repo.state().ofKind('reports');
  assert.strictEqual(reports.length, before + 8);
  assert.ok(reports.every((r) => r.data.usable));
});

test('完了条件16: 新しいスクリプトは、初めに日本語の説明があり、標準の部品だけを使い、手元のパスを含まない', () => {
  const files = [
    ...fs.readdirSync(HOOKS).filter((name) => /^loop-.*\.js$/.test(name)).map((name) => path.join(HOOKS, name)),
    ...fs.readdirSync(__dirname).map((name) => path.join(__dirname, name)),
    path.join(HOOKS, '..', 'workflows', 'issue-loop.js'),
  ];
  const standard = new Set(['path', 'fs', 'os', 'crypto', 'child_process', 'node:test', 'node:assert']);
  for (const file of files) {
    const text = fs.readFileSync(file, 'utf8');
    const name = path.basename(file);
    assert.match(text.slice(0, 1500), /^\/\/ .*[ぁ-んァ-ヶ一-龠][\s\S]*存在理由/m, name);
    for (const [, used] of text.matchAll(/require\('([^']+)'\)/g)) {
      assert.ok(standard.has(used) || used.startsWith('./') || used === 'fs', name + ': ' + used);
    }
    assert.doesNotMatch(text, /[A-Za-z]:[\\/]+Users[\\/]/i, name);
  }
});
