// 報告の行と、検証役の合格を受け付ける条件の試験（Issue の完了条件 5、6、7、9）。
// 存在理由: 形の違う報告が結果に使われないことと、条件が1つでも欠けた合格が受け付けられないことを、1つずつ崩して確かめるため。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { BRANCH, makeRepo, report, passReport, expectBlock } = require('./loop-repo.js');

// 作業を始めて、1つ目のコミットを作ったリポジトリ。
function startedRepo(t, files) {
  const repo = makeRepo(t);
  repo.start();
  repo.commit(files);
  return repo;
}

// 検証役の合格の報告を、入口を通ったあとに出したときの判定。before は、入口を通ったあとにすること。
function verdictOf(repo, before = () => {}, message = passReport({ 回: repo.state().round })) {
  const verifier = repo.entered('verifier');
  before();
  return verifier.finish(message);
}

function reportsOf(repo, role) {
  return repo.state().ofKind('reports').filter((r) => r.data.role === role).map((r) => r.data);
}

// ---------------------------------------------------------------
// 完了条件5: 手元の CI と検索
// ---------------------------------------------------------------

test('完了条件5: 手元の CI と検索が、成功のほかのどの結果でも、合格にできない', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  const old = new Date(Date.now() - 60 * 60 * 1000);
  const cases = [
    ['CI の失敗', () => repo.putRun({ ci: 'failure' }), /手元の CI が成功していない（失敗）/],
    ['CI の時間切れ', () => repo.putRun({ ci: 'timeout' }), /手元の CI が成功していない（時間切れ）/],
    ['CI の結果がない', () => repo.putRun({ ci: null }), /手元の CI が成功していない（実行中）/],
    ['CI が途中で落ちた', () => fs.utimesSync(repo.putRun({ ci: null }), old, old), /手元の CI が成功していない（途中で落ちた）/],
    ['検索の失敗', () => repo.putRun({ search: 'failure' }), /検索が終わっていない（失敗）/],
    ['検索の時間切れ', () => repo.putRun({ search: 'timeout' }), /検索が終わっていない（時間切れ）/],
    ['検索の結果がない', () => fs.utimesSync(repo.putRun({ search: null }), old, old), /検索が終わっていない（途中で落ちた）/],
    ['本番のコードが変わったのに0件', () => repo.putRun({ ran: 0 }), /流れたテストが0件/],
  ];
  for (const [name, breakIt, wanted] of cases) {
    repo.putRun(); // 入口を通れるように、よい結果に戻してから崩す
    const { decision, reason } = verdictOf(repo, breakIt);
    assert.strictEqual(decision, 'block', name);
    assert.match(reason, wanted, name);
  }
  repo.putRun();
  assert.strictEqual(verdictOf(repo).decision, 'pass');
});

test('完了条件5: 前のコミットの結果は使えず、未実行として扱う', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  repo.commit();
  const { store } = repo;
  assert.strictEqual(store.runResult(repo.state(), repo.facts().commit, 'ci').status, 'missing');
  const lacking = store.lackingForPass(repo.state(), repo.facts(), { search: '該当なし', serious: false }).join('\n');
  assert.match(lacking, /手元の CI が成功していない（未実行）/);
  assert.match(lacking, /検索が終わっていない（未実行）/);
  assert.match(lacking, /セキュリティ確認役の、今の内容についての結果がない/);
  assert.match(lacking, /壊す役の、今の内容についての結果がない/);
});

test('完了条件5: 本番のコードが変わっていなければ、「なし」（0件の成功）で合格にできる', (t) => {
  const repo = startedRepo(t, { 'src/test/unit/note.txt': 'x\n' });
  repo.putRun({ ran: 0 });
  repo.putReport('security');
  assert.strictEqual(verdictOf(repo).decision, 'pass');
});

// ---------------------------------------------------------------
// 完了条件6: 報告の行
// ---------------------------------------------------------------

const GOOD_LINES = {
  executor: { 回: 1, 結果: '完了', 流すテスト: 'AppTest,OtherTest#works', 壊す役: '要る', 重大な欠陥: 'なし' },
  'security-reviewer': { 回: 1, 判定: '問題なし', 重大な欠陥: 'なし' },
  breaker: { 回: 1, 失敗したテスト: 2, 重大な欠陥: 'なし' },
  verifier: { 回: 1, 判定: '直し', 検索の判定: '該当なし', 重大な欠陥: 'なし' },
};
const BAD_VALUES = {
  回: ['2', '一'], 結果: ['終わり'], 流すテスト: ['App Test', 'AppTest;ls', 'AppTest, OtherTest', '$(ls)', ''], 壊す役: ['要らない', '不明'],
  判定: ['OK', '合格です'], 検索の判定: ['なし'], 失敗したテスト: ['なし', '-1'], 重大な欠陥: ['ない', 'なし（1件は軽い）'],
};
const ROLE_NAMES = { executor: 'maker', 'security-reviewer': 'security', breaker: 'breaker', verifier: 'verifier' };

for (const [type, good] of Object.entries(GOOD_LINES)) {
  for (const name of Object.keys(good)) {
    test('完了条件6: ' + type + ' の「' + name + '」の行が、ない・違う・2つあるとき、続けさせる', (t) => {
      const repo = makeRepo(t);
      repo.start();
      const { [name]: removed, ...rest } = good;
      const messages = [
        report(rest),
        ...(BAD_VALUES[name] || []).map((value) => report({ ...good, [name]: value })),
        report(good) + name + ': ' + removed + '\n',
        report(rest) + '\n```\n' + name + ': ' + removed + '\n```\n',
        report(rest) + '> ' + name + ': ' + removed + '\n',
      ];
      // 続けさせる回数に上限があるので、1つずつ新しい役で見る。
      // 作る役は、依頼票を読んだあとにコミットが進んでいないと、行がそろっていなくてもよい。そこで、コミットの前に、要る数だけ読ませておく。
      const makers = type === 'executor' ? messages.map(() => repo.entered(type)) : [];
      repo.commit();
      if (makers.length === 0) repo.putGoodResults();
      for (const [n, message] of messages.entries()) {
        const agent = makers[n] || repo.entered(type);
        const { decision, reason } = agent.finish(message);
        assert.strictEqual(decision, 'block', message);
        assert.ok(reason.includes(name), reason);
        if (type === 'breaker') agent.finish(report(good)); // 終わらせて、次の壊す役が始められるようにする
      }
    });
  }

  test('完了条件6: ' + type + ' の報告が3回直らなければ、終わらせて「使えない」と記録する', (t) => {
    const repo = makeRepo(t);
    repo.start();
    const maker = type === 'executor' ? repo.entered(type) : null;
    repo.commit();
    if (maker === null) repo.putGoodResults();
    const before = reportsOf(repo, ROLE_NAMES[type]).length;
    const agent = maker || repo.entered(type);
    for (let n = 0; n < 3; n++) assert.strictEqual(agent.finish('行のない報告').decision, 'block');
    assert.strictEqual(agent.finish('行のない報告').decision, 'pass');
    const added = reportsOf(repo, ROLE_NAMES[type]).slice(before);
    assert.strictEqual(added.length, 1);
    assert.strictEqual(added[0].usable, false);
    assert.strictEqual(repo.state().failures, 0);
  });
}

test('完了条件6: 直した報告は受け付けて、結果として記録する', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  const verifier = repo.entered('verifier');
  assert.strictEqual(verifier.finish('判定なし').decision, 'block');
  assert.strictEqual(verifier.finish(report(GOOD_LINES.verifier)).decision, 'pass');
  assert.strictEqual(reportsOf(repo, 'verifier')[0].verdict, '直し');
  assert.strictEqual(repo.state().round, 2);
});

test('完了条件6: 種類のない終わりと、関わらない役には、何もしない', (t) => {
  const repo = startedRepo(t);
  const before = repo.state().records.length;
  for (const input of [{ agent_id: 'x', agent_type: '', last_assistant_message: '' }, { agent_id: 'x', last_assistant_message: '' },
    { agent_id: 'x', agent_type: 'Explore', last_assistant_message: '' }]) {
    assert.strictEqual(repo.finish(input).decision, 'pass');
  }
  assert.strictEqual(repo.state().records.length, before);
});

test('完了条件6: 確かめている間にコミットが変わったら、結果は使えない', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  const security = repo.entered('security-reviewer');
  repo.commit();
  assert.strictEqual(security.finish(report(GOOD_LINES['security-reviewer'])).decision, 'pass');
  assert.strictEqual(reportsOf(repo, 'security').pop().usable, false);
});

// ---------------------------------------------------------------
// 完了条件7: 問題ありと、重大な欠陥と、検索の当たり
// ---------------------------------------------------------------

test('完了条件7: 「問題あり」「要確認」は、同じコミットで「問題なし」を足しても消えず、許可があれば検証し直して合格にできる', (t) => {
  for (const verdict of ['問題あり', '要確認']) {
    const repo = startedRepo(t);
    repo.putGoodResults();
    repo.putReport('security', { verdict });
    repo.putReport('security');
    expectBlock(verdictOf(repo), new RegExp('「' + verdict + '」がある'));
    repo.cliOk('accept', '1', 'security');
    assert.strictEqual(verdictOf(repo).decision, 'pass');
    assert.strictEqual(repo.bash('git push origin ' + BRANCH).decision, 'pass');
    // 許可のあとに見つかったものには、前の許可は効かない。
    repo.putReport('security', { verdict });
    expectBlock(verdictOf(repo), new RegExp('「' + verdict + '」がある'));
  }
});

test('完了条件7: どの役の「重大な欠陥: あり」でも合格にできず、許可があれば合格にできる', (t) => {
  for (const [role, label] of [['maker', '作る役'], ['security', 'セキュリティ確認役'], ['breaker', '壊す役'], ['verifier', '検証役']]) {
    const repo = startedRepo(t);
    repo.putGoodResults();
    repo.putReport(role, { serious: true });
    expectBlock(verdictOf(repo), new RegExp(label + 'の報告に「重大な欠陥: あり」がある'));
    repo.cliOk('accept', '1', 'serious');
    assert.strictEqual(verdictOf(repo).decision, 'pass', role);
  }
  const repo = startedRepo(t);
  repo.putGoodResults();
  expectBlock(verdictOf(repo, undefined, passReport({ 重大な欠陥: 'あり' })), /この報告が「重大な欠陥: あり」/);
});

test('完了条件7: 検索の当たりと、検索の判定の組み合わせ', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  const verdict = (search) => verdictOf(repo, undefined, passReport({ 検索の判定: search }));
  expectBlock(verdict('すべて問題なし'), /検索の判定: 該当なし/);
  repo.putRun({ search: 'hits', hits: [{ kind: 'アドレス', place: 'src/x:1' }] });
  expectBlock(verdict('該当なし'), /検索の判定: すべて問題なし/);
  expectBlock(verdict('責任者に聞く'), /検索の判定: すべて問題なし/);
  assert.strictEqual(verdict('すべて問題なし').decision, 'pass');
  repo.cliOk('accept', '1', 'search');
  assert.strictEqual(verdict('責任者に聞く').decision, 'pass');
});

test('完了条件7: 許可は、別のコミットと別の依頼票では効かず、待っているものがなければ残せない', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  assert.match(repo.cli('accept', '1', 'security').stderr, /許可を待っているものがありません/);
  assert.match(repo.cli('accept', '1', 'all').stderr, /許可の種類/);
  repo.putReport('security', { verdict: '問題あり' });
  repo.cliOk('accept', '1', 'security');
  repo.commit();
  repo.putGoodResults();
  repo.putReport('security', { verdict: '問題あり' });
  expectBlock(verdictOf(repo), /「問題あり」がある/);
  repo.cliOk('accept', '1', 'security');
  repo.cliOk('change', '1', repo.writeTicket({ conditions: ['1. 別のこと'] }));
  repo.putGoodResults();
  repo.putReport('security', { verdict: '問題あり' });
  expectBlock(verdictOf(repo), /「問題あり」がある/);
});

test('完了条件7: 同じコミットで sync をしても、悪い結果は残り、よい結果は使えなくなる', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  repo.putReport('security', { verdict: '要確認' });
  repo.write(repo.main, { 'docs/note.md': 'new\n' });
  repo.git(repo.main, 'commit', '--quiet', '-am', 'main');
  repo.git(repo.main, 'push', '--quiet', 'origin', 'main');
  repo.cliOk('sync', '1');
  const lacking = repo.store.lackingForPass(repo.state(), repo.facts(), { search: '該当なし', serious: false }).join('\n');
  assert.match(lacking, /「要確認」がある/);
  assert.match(lacking, /手元の CI が成功していない（未実行）/);
  assert.match(lacking, /セキュリティ確認役の、今の内容についての結果がない/);
});

// ---------------------------------------------------------------
// 完了条件9: 範囲の外の変更と、比べる元
// ---------------------------------------------------------------

test('完了条件9: 依頼票の範囲にないファイルの追加・変更・削除・名前の変更があれば、合格にできない', (t) => {
  const changes = {
    追加: [(repo) => repo.commit({ 'docs/new.md': 'x\n' }), /docs\/new\.md/],
    変更: [(repo) => repo.commit({ 'docs/note.md': 'x\n' }), /docs\/note\.md/],
    削除: [(repo) => repo.git(repo.work, 'rm', '--quiet', 'docs/note.md'), /docs\/note\.md/],
    範囲の中への名前の変更: [(repo) => repo.git(repo.work, 'mv', 'notes.txt', 'src/notes.txt'), /notes\.txt/],
  };
  for (const [name, [act, wanted]] of Object.entries(changes)) {
    const repo = startedRepo(t);
    act(repo);
    if (repo.git(repo.work, 'status', '--porcelain') !== '') repo.git(repo.work, 'commit', '--quiet', '-m', name);
    repo.putGoodResults();
    const { decision, reason } = verdictOf(repo);
    assert.strictEqual(decision, 'block', name);
    assert.match(reason, /範囲にないファイル/);
    assert.match(reason, wanted);
  }
});

test('完了条件9: main を取り込んで sync をしたコミットでは、取り込んだ分を範囲の外に数えない', (t) => {
  const repo = startedRepo(t);
  repo.write(repo.main, { 'docs/note.md': 'from main\n' });
  repo.git(repo.main, 'commit', '--quiet', '-am', 'main');
  repo.git(repo.main, 'push', '--quiet', 'origin', 'main');
  repo.git(repo.work, 'merge', '--quiet', '--no-edit', 'main');
  assert.match(repo.cliOk('sync', '1'), /新しい番号を記録しました/);
  assert.deepStrictEqual(repo.facts().files, ['src/main/java/App.java']);
  assert.match(repo.cliOk('sync', '1'), /変わっていません/);
  repo.putGoodResults();
  assert.strictEqual(verdictOf(repo).decision, 'pass');
});

test('完了条件9: 手元の控え（origin/main）の番号を変えても、比べる元と差分は変わらない', (t) => {
  const repo = startedRepo(t, { 'docs/note.md': 'outside\n' });
  const before = repo.facts();
  repo.git(repo.work, 'update-ref', 'refs/remotes/origin/main', 'HEAD');
  repo.cliOk('sync', '1');
  assert.deepStrictEqual(repo.facts(), before);
  assert.deepStrictEqual(before.files, ['docs/note.md']);
});

test('完了条件9: 送り先から番号を取れなければ、start と sync は止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.git(repo.main, 'remote', 'set-url', 'origin', path.join(repo.root, 'none.git').replace(/\\/g, '/'));
  assert.match(repo.cli('sync', '1').stderr, /送り先から取れません/);
  repo.git(repo.main, 'worktree', 'add', '--quiet', '-b', 'feat/2-x', path.join(repo.root, 'second'));
  const second = repo.writeTicket({ issue: 2, branch: 'feat/2-x', folder: path.join(repo.root, 'second') });
  assert.match(repo.cli('start', second).stderr, /送り先から取れません/);
  assert.ok(!fs.existsSync(path.join(repo.storeDir, '2')));
});

test('完了条件9: 差分が空なら、合格にできない', (t) => {
  const repo = startedRepo(t);
  repo.putGoodResults();
  const verifier = repo.entered('verifier');
  const facts = { ...repo.facts(), files: [], changesMainCode: false };
  assert.match(repo.store.lackingForPass(repo.state(), facts, { search: '該当なし', serious: false }).join('\n'), /差分が空/);
  assert.strictEqual(verifier.finish(passReport()).decision, 'pass');
});

test('完了条件9: コミットしていない変更があれば合格にできない。始めたときからのファイルは除く', (t) => {
  const repo = makeRepo(t);
  repo.write(repo.work, { 'local.txt': 'from the start\n' });
  repo.start();
  repo.write(repo.work, { 'src/main/java/App.java': 'class App { int changed; }\n' });
  repo.git(repo.work, 'commit', '--quiet', '-am', 'change');
  repo.putGoodResults();
  expectBlock(verdictOf(repo, () => repo.write(repo.work, { 'src/late.txt': 'x\n' })), /まだコミットしていない変更がある: src\/late\.txt/);
  fs.rmSync(path.join(repo.work, 'src/late.txt'));
  assert.strictEqual(verdictOf(repo).decision, 'pass');
});
