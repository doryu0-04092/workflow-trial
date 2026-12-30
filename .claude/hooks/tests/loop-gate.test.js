// 記録の置き場所の守り、役の入口、外に出す前の確かめの試験（Issue の完了条件 3、4、10）。
// 存在理由: 記録がだれにも直接書けないことと、結果や合格がそろう前に先へ進めないことを確かめるため。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { BRANCH, makeRepo, report, passReport, expectBlock } = require('./loop-repo.js');

// ---------------------------------------------------------------
// 完了条件3: 記録の置き場所
// ---------------------------------------------------------------

test('完了条件3: 記録の置き場所への書き込みは、役でも相談役でも止まり、読むだけの操作は通る', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const store = repo.storeDir.replace(/\\/g, '/');
  const file = path.join(repo.storeDir, '1', 'index.txt');
  for (const options of [{}, repo.agent('executor'), repo.agent('verifier')]) {
    for (const tool of ['Edit', 'Write']) expectBlock(repo.gate(tool, { file_path: file }, options), /agent-loop/);
    expectBlock(repo.gate('Write', { file_path: path.join(repo.storeDir, 'new.json') }, options), /agent-loop/);
    for (const command of [
      "echo x > '" + store + "/1/index.txt'",
      "rm '" + store + "/1/ticket.json'",
      "mv '" + store + "' other",
      "cd '" + store + "' && rm x",
      "node -e \"require('fs').rmSync('" + store + "/1')\"",
      'rm -r .git/agent-*',
      "node - <<'EOF'\nrequire('fs').rmSync('.git/agent-loop/1')\nEOF",
    ]) {
      expectBlock(repo.bash(command, options), /agent-loop/);
      expectBlock(repo.gate('Monitor', { command }, options), /agent-loop/);
    }
    for (const command of ["Remove-Item '" + store + "/1/ticket.json'", "Get-Content a.txt | Set-Content '" + store + "/1/now.json'", "'x' > '" + store + "/1/now.json'"]) {
      expectBlock(repo.gate('PowerShell', { command }, options), /agent-loop/);
    }
    for (const command of ["ls '" + store + "'", "cat '" + store + "/1/now.json'", "grep -rn verdict '" + store + "'"]) {
      assert.strictEqual(repo.bash(command, options).decision, 'pass', command);
    }
    assert.strictEqual(repo.gate('PowerShell', { command: "Get-Content '" + store + "/1/now.json'" }, options).decision, 'pass');
    assert.strictEqual(repo.gate('Read', { file_path: file }, options).decision, 'pass');
  }
});

test('完了条件3: 名前が似ているだけの操作は、相談役では止まらない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  for (const command of ['git switch -c chore/83-agent-loop', "git commit -m 'agent-loop の説明を足す'", 'rm -r agent-loops', 'mkdir target/my-agent-loop']) {
    assert.strictEqual(repo.bash(command).decision, 'pass', command);
  }
});

test('完了条件3: 仕組みのスクリプトは、決めた形のほかでは、だれも動かせない', (t) => {
  const repo = makeRepo(t);
  const executor = repo.agent('executor');
  for (const command of [
    'node .claude/hooks/loop-cli.js status && ls',
    'ls; node .claude/hooks/loop-cli.js extend 1',
    'node .claude/hooks/loop-cli.js extend $N',
    'node .claude/hooks/loop-cli.js extend "$(cat n.txt)"',
    'node ./.claude/hooks/loop-cli.js extend 1',
    'node .claude/hooks/loop-cli.js',
    'X=1 node .claude/hooks/loop-cli.js extend 1',
    "node -e \"require('./.claude/hooks/loop-store.js').addToIssue(1, 'extends', {})\"",
    'node .claude/hooks/loop-ci.js 1 x-1',
    'echo {} | node .claude/hooks/loop-finish.js',
    "bash -c 'node .claude/hooks/loop-cli.js extend 1'",
    'cp .claude/hooks/loop-cli.js other.js',
  ]) {
    expectBlock(repo.bash(command, { cwd: repo.main }), /スクリプト/);
    expectBlock(repo.bash(command, { ...executor, cwd: repo.main }), /スクリプト|相談役だけ/);
  }
  expectBlock(repo.gate('Monitor', { command: 'node .claude/hooks/loop-cli.js extend 1' }, { cwd: repo.main }), /スクリプト/);
  expectBlock(repo.bash('node .claude/hooks/loop-cli.js status', { ...executor, cwd: repo.main }), /相談役だけ/);
  // スクリプトを直すときに要る、動かさない操作は通る。
  for (const command of [
    'cat .claude/hooks/loop-cli.js', 'git diff -- .claude/hooks/loop-gate.js', 'node --check .claude/hooks/loop-cli.js',
    'git add .claude/hooks/loop-cli.js .claude/hooks/loop-ci.js', "git commit -m 'loop-cli.js を直す'",
  ]) assert.strictEqual(repo.bash(command, { ...executor, cwd: repo.main }).decision, 'pass', command);
});

test('完了条件3: 相談役のコマンドは、本来の作業フォルダの一番上でだけ動かせる', (t) => {
  const repo = makeRepo(t);
  // 結果を書く操作、状態を見る操作、確認の画面を出す操作を、1つずつ。
  const wanted = { 'ci 1': 'pass', status: 'pass', 'extend 1': 'ask' };
  const elsewhere = [repo.work, path.join(repo.main, 'docs'), repo.root]; // 分けた作業フォルダ、下のフォルダ、作業フォルダの外
  assert.ok(fs.existsSync(path.join(repo.work, '.claude', 'hooks', 'loop-cli.js'))); // 分けた作業フォルダにも、写しがある
  for (const tool of ['Bash', 'PowerShell']) {
    for (const [rest, decision] of Object.entries(wanted)) {
      const command = 'node .claude/hooks/loop-cli.js ' + rest;
      for (const cwd of elsewhere) expectBlock(repo.gate(tool, { command }, { cwd }), /本来の作業フォルダの一番上に移ってから/);
      assert.strictEqual(repo.gate(tool, { command }, { cwd: repo.main }).decision, decision, command);
    }
  }
});

test('完了条件3: 依頼票を読まない役は、読むだけの操作はでき、報告は結果に数えられない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  const verifier = repo.agent('verifier');
  for (const command of ['git log --oneline', 'cat docs/note.md', 'git diff HEAD']) assert.strictEqual(repo.bash(command, verifier).decision, 'pass');
  assert.strictEqual(verifier.finish(passReport()).decision, 'pass');
  assert.strictEqual(repo.state().ofKind('reports').filter((r) => r.data.role === 'verifier').length, 0);
});

test('完了条件3: 依頼票を読んでいない役は、場所を見分けられない書き込みと、枝を名前で指す操作もできない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const outside = { ...repo.agent('executor'), cwd: repo.main };
  expectBlock(repo.bash('cp notes.txt "$DEST"', outside), /見分けられません/);
  expectBlock(repo.bash('git branch -f ' + BRANCH + ' HEAD', outside), /依頼票/);
  // 依頼票のない作業フォルダの、場所がはっきりした書き込みは通る。
  assert.strictEqual(repo.bash('cp notes.txt docs/copy.txt', outside).decision, 'pass');
  assert.strictEqual(repo.gate('Write', { file_path: path.join(repo.main, 'docs/x.md') }, outside).decision, 'pass');
  // 相談役の操作は止めない。
  assert.strictEqual(repo.bash('cp notes.txt "$DEST"').decision, 'pass');
});

// ---------------------------------------------------------------
// 完了条件4: 役の入口
// ---------------------------------------------------------------

test('完了条件4: 検証役は、結果が1つでも欠けていると、依頼票を読むところで止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  const enter = () => repo.agent('verifier').enter();
  expectBlock(enter(), /流すテスト/); // 作る役の報告がなく、手元の CI を始められない
  repo.putReport('maker');
  repo.putRun({ search: 'failure' });
  expectBlock(enter(), /検索/);
  repo.putRun();
  expectBlock(enter(), /セキュリティ確認役/);
  repo.putReport('security');
  expectBlock(enter(), /壊す役/);
  repo.putReport('breaker');
  assert.strictEqual(enter().decision, 'pass');
  // コミットが進むと、前の結果は使えない。
  repo.commit();
  repo.putRun();
  expectBlock(enter(), /セキュリティ確認役/);
});

test('完了条件4: 手元の CI が途中で落ちたときと、検索が終わっていないときは、入口で止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putReport('maker');
  repo.putReport('security');
  repo.putReport('breaker');
  const old = new Date(Date.now() - 60 * 60 * 1000);
  fs.utimesSync(repo.putRun({ ci: null }), old, old);
  expectBlock(repo.agent('verifier').enter(), /手元の CI の結果がありません（途中で落ちた）/);
  fs.utimesSync(repo.putRun({ search: null }), old, old);
  expectBlock(repo.agent('security-reviewer').enter(), /検索.*途中で落ちた/);
});

test('完了条件4: 手元の CI が失敗か時間切れでも、検証役は始められる（合格にはできない）', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  for (const ci of ['failure', 'timeout']) {
    repo.putRun({ ci });
    assert.strictEqual(repo.agent('verifier').enter().decision, 'pass', ci);
  }
});

test('完了条件4: 作る役と壊す役は、種類、枝、動いているフォルダが依頼票と違えば、入口で止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  expectBlock(repo.agent('guard-editor').enter(), /作る役は executor/);
  expectBlock(repo.agent('executor').enter({ cwd: repo.main }), /作業フォルダと違います/);
  repo.commit();
  expectBlock(repo.agent('breaker').enter({ cwd: repo.main }), /作業フォルダと違います/);
  repo.git(repo.work, 'switch', '--quiet', '-c', 'feat/9-other');
  expectBlock(repo.agent('executor').enter(), /枝（feat\/1-sample）にいません/);
});

test('完了条件4: 比べる元からの差分が空なら、確かめる役は始められない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  for (const type of ['security-reviewer', 'breaker', 'verifier']) expectBlock(repo.agent(type).enter(), /差分が空/);
});

test('完了条件4: 依頼票を読むと、今の回と結果の案内が書かれる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const commit = repo.commit();
  repo.putReport('maker');
  repo.putRun({ search: 'hits', hits: [{ kind: 'アドレス', place: 'docs/note.md:1' }] });
  repo.putReport('verifier');
  repo.entered('security-reviewer');
  const now = JSON.parse(fs.readFileSync(path.join(repo.storeDir, '1', 'now.json'), 'utf8'));
  assert.strictEqual(now.回, 2);
  assert.strictEqual(now.今のコミット, commit);
  assert.strictEqual(now.壊す役.needed, true);
  assert.deepStrictEqual(now.検索[0].hits, [{ kind: 'アドレス', place: 'docs/note.md:1' }]);
});

// ---------------------------------------------------------------
// 完了条件10: 外に出す前
// ---------------------------------------------------------------

test('完了条件10: 依頼票の枝は、合格の記録があるコミットだけを外に出せる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  const work = repo.work.replace(/\\/g, '/');
  const push = 'git push -u origin ' + BRANCH;
  const pull = 'gh pr create --title x --body-file note.md';
  expectBlock(repo.bash(push), /合格の記録がない/);
  expectBlock(repo.bash(pull), /合格の記録がない/);
  repo.putReport('verifier', { verdict: '合格' });
  for (const command of [push, 'git push', 'git push origin HEAD', 'git push origin HEAD:' + BRANCH, pull, 'gh pr create --head ' + BRANCH + ' --fill']) {
    assert.strictEqual(repo.bash(command).decision, 'pass', command);
  }
  assert.strictEqual(repo.bash('git -C ' + work + ' push origin ' + BRANCH, { cwd: repo.main }).decision, 'pass');

  // 合格のあとに、悪い結果が足された。
  repo.putReport('security', { verdict: '問題あり' });
  expectBlock(repo.bash(push), /問題あり/);
});

test('完了条件10: 合格のあとにコミットを足した変更は、どの指し方でも止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const passed = repo.commit();
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '合格' });
  const added = repo.commit();
  const work = repo.work.replace(/\\/g, '/');
  for (const command of ['git push', 'git push origin ' + BRANCH, 'git push origin ' + added + ':refs/heads/' + BRANCH, 'git push origin HEAD:other', 'gh pr create --fill']) {
    expectBlock(repo.bash(command), /まだ外に出せません/);
  }
  // 別のフォルダにいても、枝やコミットを名前で指せば、同じように見る。
  for (const command of ['git push origin ' + BRANCH, 'git push origin ' + added + ':other', 'git -C ' + work + ' push', 'gh pr create --head ' + BRANCH]) {
    expectBlock(repo.bash(command, { cwd: repo.main }), /まだ外に出せません/);
  }
  // 合格したコミットそのものを、依頼票の枝に送るのは通る。
  assert.strictEqual(repo.bash('git push origin ' + passed + ':' + BRANCH).decision, 'pass');
});

test('完了条件10: 送るコミットを見分けられない形は、依頼票があれば止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  for (const command of [
    'git push --all origin', 'git push origin --tags', 'git push origin "$NAME"', 'git push origin +' + BRANCH, 'git push origin no-such-branch',
    'cd docs && git push', 'git push && echo ok', 'env X=1 git push', 'git -c push.default=matching push', 'gh pr create --fill && git push',
  ]) expectBlock(repo.bash(command), /見分けられません/);
  repo.git(repo.main, 'config', 'push.default', 'matching');
  expectBlock(repo.bash('git push'), /見分けられません/);
});

test('完了条件10: 依頼票のない枝では、相談役に確認の画面が出る', (t) => {
  const repo = makeRepo(t);
  // 依頼票が1つもないとき。
  for (const command of ['git push origin main', 'gh pr create --fill', 'git push origin main && ls']) {
    assert.strictEqual(repo.bash(command, { cwd: repo.main }).decision, 'ask', command);
  }
  repo.start();
  repo.commit();
  repo.git(repo.main, 'switch', '--quiet', '-c', 'docs/typo');
  for (const command of ['git push -u origin docs/typo', 'gh pr create --fill']) {
    const { decision, reason } = repo.bash(command, { cwd: repo.main });
    assert.strictEqual(decision, 'ask', command);
    assert.match(reason, /小さな修正/);
  }
  // プッシュでもプルリクエストの作成でもない操作には、何も決めない。
  for (const command of ['git stash push', 'gh pr view 1', "git commit -m 'git push の説明'", 'git log origin/main']) {
    assert.strictEqual(repo.bash(command, { cwd: repo.main }).decision, 'pass', command);
  }
});

test('完了条件10: 枝の対応があるのに記録がなければ、外に出せない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  fs.rmSync(path.join(repo.storeDir, '1'), { recursive: true });
  expectBlock(repo.bash('git push origin ' + BRANCH), /記録がなくなったか、壊れています/);
});

test('完了条件10: 作る役の報告から、合格して外に出せるまでを、hook だけで通す', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const maker = repo.entered('executor');
  repo.commit({ 'src/main/java/App.java': 'package sample;\n\nclass App {\n}\n' });
  // 検索のプログラムを登録していないので、手元の CI は裏で始まるが、検索は失敗になる。下で、結果をやり直したことにする。
  assert.strictEqual(maker.finish(report({ 回: 1, 結果: '完了', 流すテスト: 'AppTest', 壊す役: '要る', 重大な欠陥: 'なし' })).decision, 'pass');
  repo.putRun();
  const security = repo.entered('security-reviewer');
  const breaker = repo.entered('breaker');
  assert.strictEqual(security.finish(report({ 回: 1, 判定: '問題なし', 重大な欠陥: 'なし' })).decision, 'pass');
  assert.strictEqual(breaker.finish(report({ 回: 1, 失敗したテスト: 0, 重大な欠陥: 'なし' })).decision, 'pass');
  const verifier = repo.entered('verifier');
  assert.strictEqual(verifier.finish(passReport()).decision, 'pass');
  assert.strictEqual(repo.bash('git push origin ' + BRANCH).decision, 'pass');
});
