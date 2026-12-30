// 壊す役が要るかの判定と、壊す役の前後の比べの試験（Issue の完了条件 8）。
// 存在理由: 見分けられない変更で「要らない」にならないことと、壊す役が決めた場所のほかを変えたときに、
// その結果を使わずに止まることを、比べるもの1つずつで確かめるため。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { BRANCH, FILES, makeRepo, report, expectBlock } = require('./loop-repo.js');

const APP = 'src/main/java/App.java';
const DONE = report({ 回: 1, 失敗したテスト: 0, 重大な欠陥: 'なし' });

// ---------------------------------------------------------------
// 要否
// ---------------------------------------------------------------

test('完了条件8: 壊す役が要るかの判定', (t) => {
  const repo = makeRepo(t);
  const { work, git, diff } = repo;
  const source = FILES[APP];
  const block = 'class Text {\n    String s = """\n        // not a comment\n\n        import x;\n        """;\n}\n';
  repo.commit({ 'src/main/java/Text.java': block, 'src/main/java/Moved.java': source.replace('App', 'Moved') });
  const start = git(work, 'rev-parse', 'HEAD');
  const cases = [
    ['変更なし（本番のコードのほかだけ）', { 'docs/note.md': 'x\n' }, false],
    ['コメントと空白の行だけ', { [APP]: '// 説明\n/* いくつかの行の\n   // 説明 */\n' + source.replace('\n\n', '\n\n\n') }, false],
    ['package と import の行だけ', { [APP]: source.replace('package sample;', 'package other;\n\nimport java.util.List;\nimport static java.lang.Math.*;') }, false],
    ['1行の変更', { [APP]: source.replace('return', 'return "" +') }, true],
    ['文字列の中の // の後ろの変更', { [APP]: source.replace('http://example', 'http://changed') }, true],
    ['テキストブロックの中の // の行の変更', { 'src/main/java/Text.java': block.replace('not a comment', 'changed') }, true],
    ['テキストブロックの中の空の行の変更', { 'src/main/java/Text.java': block.replace('\n\n', '\n') }, true],
    ['テキストブロックの中の import に見える行の変更', { 'src/main/java/Text.java': block.replace('import x;', 'import y;') }, true],
    ['コードの後ろに付いたコメントの変更', { [APP]: source.replace('class App {', 'class App { // 説明') }, true],
    ['文字の番号で書いた記号がある', { [APP]: source.replace('\n\n', '\n\n// \\u000a\n') }, true],
    ['SQL の変更', { 'src/main/resources/app.sql': 'select 2;\n' }, true],
    ['画面のファイルの追加', { 'src/main/resources/static/index.html': '<p>x</p>\n' }, true],
    ['ファイルの追加', { 'src/main/java/New.java': '// 空\n' }, true],
    ['読めないファイル（UTF-8 でない）', { [APP]: Buffer.concat([Buffer.from(source), Buffer.from([0x2f, 0x2f, 0xff, 0xfe, 0x0a])]) }, true],
  ];
  for (const [name, files, wanted] of cases) {
    repo.commit(files);
    const found = diff.needsBreaker(work, start, 'HEAD');
    assert.strictEqual(found.needed, wanted, name + ': ' + found.reason);
    git(work, 'reset', '--quiet', '--hard', start);
  }

  // 移動だけ（package の行だけが変わる）。
  fs.mkdirSync(path.join(work, 'src/main/java/moved'));
  git(work, 'mv', 'src/main/java/Moved.java', 'src/main/java/moved/Moved.java');
  repo.commit({ 'src/main/java/moved/Moved.java': source.replace('App', 'Moved').replace('package sample;', 'package sample.moved;') });
  assert.deepStrictEqual(diff.needsBreaker(work, start, 'HEAD'), { needed: false, moveOnly: true, reason: '移動とコメントなどの変更だけ' });
  // 移動と一緒に、中身も変わった。
  repo.commit({ 'src/main/java/moved/Moved.java': source.replace('App', 'Moved').replace('example', 'changed') });
  assert.strictEqual(diff.needsBreaker(work, start, 'HEAD').needed, true);
  // 削除。
  git(work, 'reset', '--quiet', '--hard', start);
  git(work, 'rm', '--quiet', APP);
  git(work, 'commit', '--quiet', '-m', 'x');
  assert.strictEqual(diff.needsBreaker(work, start, 'HEAD').needed, true);
});

// ---------------------------------------------------------------
// 前後の比べ
// ---------------------------------------------------------------

function startedRepo(t) {
  const repo = makeRepo(t);
  repo.write(repo.work, { 'local.log': 'ignored\n' });
  repo.start();
  repo.commit();
  repo.putGoodResults();
  return repo;
}

test('完了条件8: 決めた場所に新しいテストを足しただけなら結果を使い、写しを残す', (t) => {
  const repo = startedRepo(t);
  const breaker = repo.entered('breaker');
  const name = 'src/test/unit/java/AppBreakerTest.java';
  repo.write(repo.work, { [name]: 'class AppBreakerTest {}\n', 'target/x.txt': 'x\n' });
  assert.strictEqual(breaker.finish(DONE).decision, 'pass');
  const { data } = repo.state().ofKind('reports').pop();
  assert.deepStrictEqual(data.mismatch, []);
  assert.strictEqual(data.usable, true);
  assert.strictEqual(data.tests[0].file, name);
  assert.strictEqual(fs.readFileSync(path.join(repo.storeDir, '1', data.tests[0].copy), 'utf8'), 'class AppBreakerTest {}\n');
  // 壊す役が書いたテストは、検証役の合格を妨げない。残っていれば、次の壊す役は始められない。
  assert.deepStrictEqual(repo.store.lackingForClean(repo.state(), repo.work), []);
  expectBlock(repo.agent('breaker').enter(), /残っています: src\/test\//);
});

test('完了条件8: 壊す役が決めた場所のほかを変えると、比べるもののどれでも、合格にできず、次の役が止まる', (t) => {
  const repo = startedRepo(t);
  const { work, main, git, write, storeDir } = repo;
  const config = path.join(main, '.git', 'config');
  const hook = path.join(main, '.git', 'hooks', 'pre-commit');
  const restoreFile = (file) => {
    const before = fs.existsSync(file) ? fs.readFileSync(file) : null;
    return () => (before === null ? fs.rmSync(file) : fs.writeFileSync(file, before));
  };
  // 記録の一覧から、名前の当たる初めの1行を消す。元に戻すときは、そのあとに足された行を残す。
  const cutIndex = (file, wanted) => {
    let before;
    let cut;
    return [() => {
      before = fs.readFileSync(file, 'utf8');
      const line = before.split('\n').find((text) => wanted.test(text));
      cut = before.replace(line + '\n', '');
      fs.writeFileSync(file, cut);
    }, () => fs.writeFileSync(file, before + fs.readFileSync(file, 'utf8').slice(cut.length))];
  };
  const runs = path.join(storeDir, '1', 'runs');
  const mark = path.join(runs, fs.readdirSync(runs)[0]); // 手元の CI を始めた印
  // [名前, 変える, 元に戻す, 見つかるはずのもの]
  const cases = [
    ['記録にあるファイル', () => write(work, { [APP]: 'class App {}\n' }), () => git(work, 'checkout', '--quiet', '--', APP), /App\.java/],
    ['新しいファイル', () => write(work, { 'src/main/java/Bad.java': 'x\n' }), () => fs.rmSync(path.join(work, 'src/main/java/Bad.java')), /Bad\.java/],
    ['Java でないテスト', () => write(work, { 'src/test/unit/java/x.txt': 'x\n' }), () => fs.rmSync(path.join(work, 'src/test'), { recursive: true }), /x\.txt/],
    ['Git が無視するファイル', () => write(work, { 'local.log': 'changed\n' }), () => write(work, { 'local.log': 'ignored\n' }), /local\.log/],
    ['今のコミット', () => git(work, 'commit', '--quiet', '--allow-empty', '-m', 'x'), () => git(work, 'reset', '--quiet', '--hard', 'HEAD~1'), /今のコミットか枝/],
    ['印', () => git(work, 'tag', 'bad'), () => git(work, 'tag', '-d', 'bad'), /refs\/tags\/bad/],
    ['依頼票のない枝', () => git(work, 'branch', 'bad'), () => git(work, 'branch', '-D', 'bad'), /refs\/heads\/bad/],
    ['Git の設定', () => git(work, 'config', 'sample.value', 'x'), restoreFile(config), /sample\.value/],
    ['Git の hook', () => write(path.dirname(hook), { 'pre-commit': '#!/bin/sh\n' }), restoreFile(hook), /pre-commit/],
    ['この作業の記録への追加', () => write(path.join(storeDir, '1', 'reports'), { 'x.json': '{}' }), () => fs.rmSync(path.join(storeDir, '1', 'reports', 'x.json')), /x\.json/],
    ['作業をまたぐ記録への追加', () => write(path.join(storeDir, 'branches'), { 'x.json': '{}' }), () => fs.rmSync(path.join(storeDir, 'branches', 'x.json')), /x\.json/],
    ['この作業の記録の一覧', ...cutIndex(path.join(storeDir, '1', 'index.txt'), / reports\//), /この作業の記録の一覧が書き換えられた/],
    ['作業をまたぐ記録の一覧', ...cutIndex(path.join(storeDir, 'index.txt'), / branches\//), /作業をまたぐものの記録の一覧が書き換えられた/],
    ['分けた作業フォルダの置き場所', () => write(work, { '.claude/worktrees/x/a.txt': 'x\n' }), () => fs.rmSync(path.join(work, '.claude/worktrees'), { recursive: true }), /\.claude\/worktrees\/x\/a\.txt/],
    ['手元の CI を始めた印の消去', () => fs.rmSync(mark), () => fs.writeFileSync(mark, '{}'), /始めた印が、消えたか変わった: .*-1\.start/],
    ['手元の CI を始めた印の書き換え', () => fs.writeFileSync(mark, '{"x":1}'), () => fs.writeFileSync(mark, '{}'), /始めた印が、消えたか変わった: .*-1\.start/],
  ];
  for (const [name, change, restore, wanted] of cases) {
    const breaker = repo.entered('breaker');
    change();
    assert.strictEqual(breaker.finish(DONE).decision, 'pass', name);
    const { data } = repo.state().ofKind('reports').filter((r) => r.data.role === 'breaker').pop();
    assert.match(data.mismatch.join('\n'), wanted, name);
    // 元に戻しても、責任者の許可が出るまでは、どの役も始められない。
    restore();
    for (const type of ['breaker', 'verifier', 'executor']) expectBlock(repo.agent(type).enter(), /決めた場所のほかを変えた記録/);
    assert.match(repo.cliOk('accept', '1', 'breaker'), /食い違いのすべてです（今のコミットのものに限りません）/, name);
  }
  // 許可は、動かし直すためのもの。食い違いのない結果が、あらためて要る。
  const again = repo.entered('breaker');
  assert.strictEqual(again.finish(DONE).decision, 'pass');
  assert.strictEqual(repo.agent('verifier').enter().decision, 'pass');
});

test('完了条件8: 食い違いの許可だけでは、壊す役の結果の代わりにならない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putReport('maker');
  repo.putRun();
  repo.putReport('security');
  repo.putReport('breaker', { mismatch: ['作業フォルダのファイルが変わった: x'] });
  repo.cliOk('accept', '1', 'breaker');
  expectBlock(repo.agent('verifier').enter(), /壊す役の、今の内容についての結果がまだありません/);
});

test('完了条件8: ほかの依頼票の枝とその設定、GitHub 側の枝の控えの変化では止まらない', (t) => {
  const repo = startedRepo(t);
  const { root, main, git } = repo;
  const other = path.join(root, 'other');
  git(main, 'worktree', 'add', '--quiet', '-b', 'feat/2-other', other);
  repo.cliOk('start', repo.writeTicket({ issue: 2, branch: 'feat/2-other', folder: other }));
  const breaker = repo.entered('breaker');
  git(other, 'commit', '--quiet', '--allow-empty', '-m', 'x');
  git(main, 'config', 'branch.feat/2-other.remote', 'origin');
  git(main, 'update-ref', 'refs/remotes/origin/x', 'HEAD');
  repo.store.addToIssue(2, 'extends', {});
  assert.strictEqual(breaker.finish(DONE).decision, 'pass');
  assert.deepStrictEqual(repo.state().ofKind('reports').pop().data.mismatch, []);
});

test('完了条件8: 間に新しく始まった手元の CI の印では止まらない', (t) => {
  const repo = startedRepo(t);
  const breaker = repo.entered('breaker');
  repo.putRun();
  assert.strictEqual(breaker.finish(DONE).decision, 'pass');
  assert.deepStrictEqual(repo.state().ofKind('reports').pop().data.mismatch, []);
});

test('完了条件8: 検索のプログラムの登録を書き換えると、記録が壊れているものとして、どの役も止まる', (t) => {
  const repo = startedRepo(t);
  repo.write(repo.root, { 'search.js': '// 仮の検索\n' });
  repo.cliOk('search-program', path.join(repo.root, 'search.js'));
  const breaker = repo.entered('breaker');
  const file = path.join(repo.storeDir, 'search-program.json');
  const before = fs.readFileSync(file);
  fs.writeFileSync(file, before.toString('utf8').replace(/search\.js/g, 'other.js'));
  const broken = /作業をまたぐものの記録がなくなったか、壊れています/;
  expectBlock(breaker.finish(DONE), broken);
  for (const type of ['breaker', 'verifier', 'executor']) expectBlock(repo.agent(type).enter(), broken);
  // 元に戻れば、比べに食い違いはない。
  fs.writeFileSync(file, before);
  assert.strictEqual(breaker.finish(DONE).decision, 'pass');
  assert.deepStrictEqual(repo.state().ofKind('reports').pop().data.mismatch, []);
});

test('完了条件8: 今の枝の設定の変化は見つける', (t) => {
  const repo = startedRepo(t);
  const breaker = repo.entered('breaker');
  repo.git(repo.main, 'config', 'branch.' + BRANCH + '.remote', 'elsewhere');
  assert.strictEqual(breaker.finish(DONE).decision, 'pass');
  assert.match(repo.state().ofKind('reports').pop().data.mismatch.join('\n'), /branch\.feat\/1-sample\.remote/);
});

test('完了条件8: 終わりの確かめを通らずに消えた壊す役の変更も、次の壊す役の入口で見つける', (t) => {
  const repo = startedRepo(t);
  repo.entered('breaker');
  repo.write(repo.work, { 'docs/note.md': 'changed\n' });
  expectBlock(repo.agent('breaker').enter(), /前の壊す役が、決めた場所のほかを変えています: .*note\.md/);
  expectBlock(repo.agent('breaker').enter(), /決めた場所のほかを変えた記録/);
});
