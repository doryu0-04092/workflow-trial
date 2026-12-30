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

test('記録の置き場所: .git の中にいるとき、相対の書き方で記録を指す操作は止まり、読むだけの操作と、ほかを指す操作は通る', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const top = path.join(repo.main, '.git');
  const below = path.join(top, 'refs');
  const cases = [
    [top, ['rm -r agent-*', 'rm -r ./agent-loo?/1', 'rm -r ./*', 'cp x agent-loop/1/now.json', 'mv . ../other']],
    [below, ['rm -r ../agent-*', 'mv ../agent-loop x', 'mv .. x']],
  ];
  for (const options of [{}, repo.agent('executor')]) {
    for (const [cwd, commands] of cases) {
      for (const command of commands) expectBlock(repo.bash(command, { ...options, cwd }), /agent-loop/);
    }
    expectBlock(repo.gate('PowerShell', { command: 'Remove-Item -Recurse agent-*' }, { ...options, cwd: top }), /agent-loop/);
  }
  for (const command of ['ls agent-*', 'cat agent-loop/1/now.json', 'cat HEAD', 'rm COMMIT_EDITMSG']) {
    assert.strictEqual(repo.bash(command, { cwd: top }).decision, 'pass', command);
  }
  // .git の外では、名前の似ているものをまとめて指すだけの操作は止まらない。
  assert.strictEqual(repo.bash('rm -r agent-*', { cwd: repo.main }).decision, 'pass');
});

// 読むだけの命令と同じ名前の、場所を付けて呼ぶ別のプログラム。
const DISGUISED = ['./cat.ps1', '.\\Get-Content.ps1', 'C:/tools/type.ps1', '"./cat.ps1"', "'./gc.ps1'", "& './cat.ps1'", '& ./cat.ps1', '. ./cat.ps1', 'cat.ps1'];

test('記録の置き場所: PowerShell で、読むだけの命令と同じ名前の .ps1 を呼ぶ形は止まり、もとの命令は通る', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const file = " '" + repo.storeDir.replace(/\\/g, '/') + "/1/now.json'";
  for (const options of [{}, repo.agent('executor')]) {
    for (const name of DISGUISED) expectBlock(repo.gate('PowerShell', { command: name + file }, options), /agent-loop/);
    expectBlock(repo.gate('PowerShell', { command: 'Get-Content' + file + ' | ./type.ps1' }, options), /agent-loop/);
    for (const command of ['Get-Content' + file, 'cat' + file, 'GC' + file + ' | Select-Object -First 3', 'Test-Path' + file]) {
      assert.strictEqual(repo.gate('PowerShell', { command }, options).decision, 'pass', command);
    }
  }
});

test('役の書き込み: 依頼票を読んでいない役は、読むだけの命令と同じ名前の .ps1 も、依頼票の作業フォルダで呼べない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const executor = repo.agent('executor');
  for (const name of DISGUISED) expectBlock(repo.gate('PowerShell', { command: name + ' docs/note.md' }, executor), /依頼票を Read で読んでいない/);
  for (const command of ['Get-Content docs/note.md', 'cat docs/note.md', 'Get-ChildItem docs | Select-Object -First 3']) {
    assert.strictEqual(repo.gate('PowerShell', { command }, executor).decision, 'pass', command);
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

// origin でない送り先を、文面に書いた形。
const OTHER_PUSHES = [
  'git push other ' + BRANCH, 'git push -u other ' + BRANCH, 'git push other', 'git push -- other ' + BRANCH,
  'git push https://example.com/x.git ' + BRANCH, 'git push git@example.com:x.git ' + BRANCH, 'git push ../remote.git ' + BRANCH,
  'git push --repo=other', 'git push --repo other', 'git push --repo=other origin ' + BRANCH,
  'git push -o origin other ' + BRANCH, 'git push -uo origin other ' + BRANCH, 'git push --push-option origin other ' + BRANCH,
  'git push other ' + BRANCH + ' && ls', 'git push origin ' + BRANCH + ' && git push other ' + BRANCH,
  'git -c remote.pushDefault=other push', 'git -c remote.origin.pushurl=../x push origin ' + BRANCH,
];
// 別のリポジトリに作るか、別の持ち主の枝を指すプルリクエストの形。
const OTHER_PULLS = [
  'gh pr create --repo x/y --fill', 'gh pr create --repo=x/y --fill', 'gh pr create -R x/y --fill', 'gh pr create -Rx/y --fill', 'gh pr create -dRx/y --fill',
  'gh -R x/y pr create --fill', 'gh pr -R x/y create --fill', 'gh pr new --fill --repo x/y',
  'gh pr create --fill --head x:' + BRANCH, 'gh pr create --fill --head=x:' + BRANCH, 'gh pr create --fill -H x:' + BRANCH,
  'gh pr create --fill -Hx:' + BRANCH, 'gh pr create --fill -dH x:' + BRANCH,
];

test('送り先: origin でないプッシュと、別のリポジトリへのプルリクエストは、合格の記録があっても、依頼票がなくても止まり、正しい打ち方が出る', (t) => {
  const repo = makeRepo(t);
  const checkAll = () => {
    for (const command of [...OTHER_PUSHES, ...OTHER_PULLS]) {
      const said = repo.bash(command);
      assert.strictEqual(said.decision, 'block', command);
      expectBlock(said, /外に出せるのは origin だけです.*git push origin 枝/);
    }
    expectBlock(repo.gate('PowerShell', { command: 'git push other ' + BRANCH }), /origin だけです/);
  };
  checkAll(); // 依頼票が1つもないとき
  repo.start();
  repo.commit();
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '合格' });
  checkAll(); // 合格の記録があるとき
  for (const command of ['git push origin ' + BRANCH, 'git push -u origin ' + BRANCH, 'git push', 'gh pr create --head ' + BRANCH + ' --fill']) {
    assert.strictEqual(repo.bash(command).decision, 'pass', command);
  }
});

test('送り先: 依頼票が1つもないとき、送り先が origin のプッシュは、今までどおり確認の画面になる', (t) => {
  const repo = makeRepo(t);
  for (const command of ['git push', 'git push origin ' + BRANCH, 'git push -o ci.skip origin ' + BRANCH, 'gh pr create --head ' + BRANCH + ' --fill']) {
    const { decision, reason } = repo.bash(command);
    assert.strictEqual(decision, 'ask', command);
    assert.match(reason, /小さな修正/);
  }
});

test('送り先: 書かないプッシュは、設定で決めた送り先が origin のほかなら止まり、origin なら通る', (t) => {
  const repo = makeRepo(t);
  const names = ['remote.pushDefault', 'branch.' + BRANCH + '.pushRemote', 'branch.' + BRANCH + '.remote'];
  const checkAll = (allowed) => {
    for (const name of names) {
      for (const value of ['other', 'https://example.com/x.git', '.']) {
        repo.git(repo.main, 'config', name, value);
        for (const command of ['git push', 'git push -u', 'git push && ls']) expectBlock(repo.bash(command), /送り先が、origin ではありません/);
        // 送り先を書けば、設定は効かない。
        assert.strictEqual(repo.bash('git push origin ' + BRANCH).decision, allowed, name);
      }
      repo.git(repo.main, 'config', name, 'origin');
      assert.strictEqual(repo.bash('git push').decision, allowed, name);
      repo.git(repo.main, 'config', '--unset', name);
    }
  };
  checkAll('ask'); // 依頼票が1つもないとき
  repo.start();
  repo.commit();
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '合格' });
  checkAll('pass'); // 合格の記録があるとき
});

test('送り先: 書かないプッシュの送り先を、設定から読めないか、見分けられないときは、依頼票がなくても止まる', (t) => {
  const repo = makeRepo(t);
  const unreadable = /送り先が origin かを、文面と設定から見分けられません/;
  for (const command of ['cd docs && git push', 'git -C "$DIR" push', 'git -C no-such-folder push']) expectBlock(repo.bash(command), unreadable);
  repo.git(repo.main, 'config', '--unset', 'remote.origin.url');
  expectBlock(repo.bash('git push'), unreadable);
});

// 合格に要る結果と合格をそろえてから、プッシュとプルリクエストの作成を1つずつ守りに渡し、その結果を返す。
function releasePassed(repo) {
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '合格' });
  return ['git push origin ' + BRANCH, 'gh pr create --head ' + BRANCH + ' --fill'].map((command) => repo.bash(command));
}

test('守りのファイル: 変わる差分は、合格の記録があっても確認の画面になり、変わった名前が出る。ふつうの差分は画面なしで通る', (t) => {
  const repo = makeRepo(t);
  repo.start({ files: ['src/', 'docs/', '.claude/', 'CLAUDE.md', 'notes.txt'] });
  const names = [];
  // 名前の似ているだけのファイルでは、画面を出さない。
  repo.commit({ 'src/main/java/App.java': 'package sample;\n', 'docs/CLAUDE.md': 'x\n', 'docs/.claude/hooks/x.js': 'x\n', '.claude/settings-note.txt': 'x\n' });
  for (const { decision, reason } of releasePassed(repo)) assert.strictEqual(decision, 'pass', reason);

  // 1つずつ足していく。差分は比べる元からの全体なので、前に変えたものの名前も出続ける。
  const steps = [
    ['CLAUDE.md', () => repo.commit({ 'CLAUDE.md': '決まり\n' })],
    ['.claude/settings.json', () => repo.commit({ '.claude/settings.json': '{}\n' })],
    ['.claude/agents/sample.md', () => repo.commit({ '.claude/agents/sample.md': 'x\n' })],
    ['.claude/workflows/sample.js', () => repo.commit({ '.claude/workflows/sample.js': 'x\n' })],
    ['.claude/hooks/loop-gate.js', () => repo.commit({ '.claude/hooks/loop-gate.js': 'x\n' })],
    ['.claude/hooks/loop-ci.js', () => { // 消す
      repo.git(repo.work, 'rm', '--quiet', '.claude/hooks/loop-ci.js');
      repo.commit({});
    }],
    ['.claude/hooks/loop-diff.js', () => { // 守りのフォルダから、外へ移す（元の名前）
      repo.git(repo.work, 'mv', '.claude/hooks/loop-diff.js', 'docs/moved.js');
      repo.commit({});
    }],
    ['.claude/hooks/notes.txt', () => { // 外から、守りのフォルダへ移す（先の名前）
      repo.git(repo.work, 'mv', 'notes.txt', '.claude/hooks/notes.txt');
      repo.commit({});
    }],
  ];
  for (const [name, change] of steps) {
    change();
    names.push(name);
    for (const { decision, reason } of releasePassed(repo)) {
      assert.strictEqual(decision, 'ask', name + '\n' + reason);
      assert.deepStrictEqual(reason.split('変わったファイル: ')[1].split('、').sort(), [...names].sort());
    }
  }
});

test('CI の設定: 変わる差分は、合格の記録があっても確認の画面になり、変わった名前が出る。.github のほかのファイルだけなら画面なしで通る', (t) => {
  const repo = makeRepo(t);
  // 変える、消す、移すもとになるファイルを、比べる元（送り先の main）に入れておく。
  repo.commit({
    '.github/workflows/change.yml': 'change\n', '.github/workflows/delete.yml': 'delete\n', '.github/workflows/move.yml': 'move\n', '.github/note.yml': 'note\n',
  });
  repo.git(repo.work, 'push', '--quiet', 'origin', 'HEAD:main');
  repo.start({ files: ['.github/', 'docs/'] });

  // 雛形と、名前の似ているだけのファイルでは、画面を出さない。
  repo.commit({
    '.github/ISSUE_TEMPLATE/1-task.md': 'x\n', '.github/pull_request_template.md': 'x\n', '.github/workflows-note.md': 'x\n', 'docs/.github/workflows/x.yml': 'x\n',
  });
  for (const { decision, reason } of releasePassed(repo)) assert.strictEqual(decision, 'pass', reason);

  // 1つずつ足していく。差分は比べる元からの全体なので、前に変えたものの名前も出続ける。
  const names = [];
  const steps = [
    ['.github/workflows/ci.yml', () => repo.commit({ '.github/workflows/ci.yml': 'x\n' })],
    ['.github/workflows/change.yml', () => repo.commit({ '.github/workflows/change.yml': 'changed\n' })],
    ['.github/workflows/delete.yml', () => {
      repo.git(repo.work, 'rm', '--quiet', '.github/workflows/delete.yml');
      repo.commit({});
    }],
    ['.github/workflows/move.yml', () => { // CI の設定のフォルダから、外へ移す（元の名前）
      repo.git(repo.work, 'mv', '.github/workflows/move.yml', 'docs/move.yml');
      repo.commit({});
    }],
    ['.github/workflows/note.yml', () => { // 外から、CI の設定のフォルダへ移す（先の名前）
      repo.git(repo.work, 'mv', '.github/note.yml', '.github/workflows/note.yml');
      repo.commit({});
    }],
  ];
  for (const [name, change] of steps) {
    change();
    names.push(name);
    for (const { decision, reason } of releasePassed(repo)) {
      assert.strictEqual(decision, 'ask', name + '\n' + reason);
      assert.match(reason, /CI の設定/);
      assert.deepStrictEqual(reason.split('変わったファイル: ')[1].split('、').sort(), [...names].sort());
    }
  }
});

test('CI の設定: 大文字と小文字が違う名前と、フォルダそのものがファイルに替わった形でも、確認の画面になる', (t) => {
  for (const [name, allowed] of [['.GitHub/Workflows/ci.yml', '.GitHub/'], ['.github/workflows', '.github/'], ['.github', '.github']]) {
    const repo = makeRepo(t);
    repo.start({ files: [allowed] });
    repo.commit({ [name]: 'x\n' });
    for (const { decision, reason } of releasePassed(repo)) {
      assert.strictEqual(decision, 'ask', name + '\n' + reason);
      assert.strictEqual(reason.split('変わったファイル: ')[1], name);
    }
  }
});

test('守りのファイル: 差分を読めないときは、合格の記録があっても止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '合格' });
  assert.strictEqual(repo.bash('git push origin ' + BRANCH).decision, 'pass');
  repo.store.addToIssue(1, 'bases', { commit: '0'.repeat(40) }); // 比べる元を、読めないコミットにする
  expectBlock(repo.bash('git push origin ' + BRANCH), /想定外の異常/);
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
