// 手元の CI と検索の試験（Issue の完了条件 4、5、12）。
// 存在理由: コミットの写しの上で流れること、結果の読み取り、時間切れ、同時に呼ばれても1回だけ始まることを確かめるため。
// アプリの本物のテストは流さない（仮のリポジトリの、偽の Maven を使う）。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const { makeRepo, report } = require('./loop-repo.js');

// 裏で始めた実行の、テストと検索の両方の結果が記録されるまで待って、手元の CI の結果を返す。
async function waitForRun(repo) {
  const { store } = repo;
  for (let n = 0; n < 600; n++) {
    const { commit } = repo.facts();
    const [ci, search] = ['ci', 'search'].map((kind) => store.runResult(repo.state(), commit, kind));
    if (ci.status !== 'running' && search.status !== 'running') return { ci, search };
    await new Promise((resolve) => { setTimeout(resolve, 200); });
  }
  throw new Error('手元の CI が終わらない');
}

// 流すテストの行を決めて、手元の CI を1回流す。
async function runWith(repo, tests) {
  repo.putReport('maker', { testsToRun: tests });
  repo.cliOk('ci', '1');
  return waitForRun(repo);
}

// 検索のプログラムを作って登録する。body は、当たりの並びを作る式。
function registerSearch(repo, body) {
  const program = path.join(repo.root, 'search.js');
  const words = path.join(repo.root, 'words.txt');
  fs.writeFileSync(words, 'word\n');
  fs.writeFileSync(program, "let t = '';\nprocess.stdin.on('data', (c) => { t += c; });\n"
    + "process.stdin.on('end', () => { const given = JSON.parse(t); " + body + ' });\n');
  repo.cliOk('search-program', program, words);
  return { program, words };
}

test('完了条件4: 手元の CI は、作る役が終わると裏で始まり、コミットの写しの上で流れる', async (t) => {
  const repo = makeRepo(t);
  registerSearch(repo, "console.log(JSON.stringify({ hits: given.commit && given.base ? [] : [{ kind: 'x', place: 'x' }] }));");
  repo.start();
  const maker = repo.entered('executor');
  repo.commit();
  // コミットしていない誤りは、結果に影響しない。
  repo.write(repo.work, { 'fake-maven.json': '壊れた中身' });
  const said = maker.finish(report({ 回: 1, 結果: '完了', 流すテスト: 'AppTest,sample.OtherTest,FlowIT', 壊す役: '要る', 重大な欠陥: 'なし' }));
  assert.strictEqual(said.decision, 'pass');
  const { ci, search } = await waitForRun(repo);
  assert.strictEqual(ci.status, 'success', JSON.stringify(ci));
  assert.strictEqual(ci.ran, 2);
  assert.deepStrictEqual(ci.notRunHere, ['FlowIT']);
  assert.strictEqual(search.status, 'none', JSON.stringify(search));

  // やり直すと、最後の結果を使い、前の結果も残る。
  const again = await runWith(repo, ['OtherTest#works']);
  assert.strictEqual(again.ci.status, 'success', JSON.stringify(again.ci));
  assert.strictEqual(again.ci.ran, 1);
  assert.strictEqual(repo.state().ofKind('ci').length, 2);
});

test('完了条件5: 失敗したテスト、流れなかったテスト、組み立ての誤りを、失敗として記録する', async (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit({ 'fake-maven.json': '{"failed":["BadTest"],"absent":["GoneTest"],"compile":false}\n' });
  const failed = (await runWith(repo, ['AppTest', 'BadTest'])).ci;
  assert.strictEqual(failed.status, 'failure');
  assert.deepStrictEqual(failed.failed, ['BadTest#works']);
  assert.strictEqual(failed.ran, 2);
  // 同じコミットで失敗したテストは、一覧から外しても流れる。
  const removed = (await runWith(repo, ['AppTest'])).ci;
  assert.deepStrictEqual(removed.tests, ['AppTest', 'BadTest']);
  assert.strictEqual(removed.status, 'failure');

  repo.commit({ 'fake-maven.json': '{"failed":[],"absent":["GoneTest"],"compile":false}\n' });
  const absent = (await runWith(repo, ['AppTest', 'GoneTest'])).ci;
  assert.strictEqual(absent.status, 'failure');
  assert.deepStrictEqual(absent.absent, ['GoneTest']);

  repo.commit({ 'fake-maven.json': '{"failed":[],"absent":[],"compile":true}\n' });
  const compile = (await runWith(repo, ['AppTest'])).ci;
  assert.strictEqual(compile.status, 'failure');
  assert.deepStrictEqual(compile.compileErrors, ['src/main/java/App.java:3']);
});

test('完了条件5: 「なし」と、手元で流さないテストだけの行は、本番のコードが変わっていなければ成功、変わっていれば失敗になる', async (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit({ 'src/test/note.txt': 'x\n' });
  assert.strictEqual((await runWith(repo, [])).ci.status, 'success');
  assert.strictEqual((await runWith(repo, ['FlowIT'])).ci.status, 'success');
  repo.commit();
  assert.strictEqual((await runWith(repo, [])).ci.status, 'failure');
  assert.strictEqual((await runWith(repo, ['FlowIT'])).ci.status, 'failure');
});

test('完了条件5: 画面のプログラムの単体のテスト（js）を流して、件数を読む', async (t) => {
  const repo = makeRepo(t);
  repo.start();
  const place = 'src/test/unit/js/';
  const write = (failed) => repo.commit({
    [place + 'package.json']: '{"name":"x","private":true,"scripts":{"test":"node run.js"}}\n',
    [place + 'package-lock.json']: '{"name":"x","lockfileVersion":3,"requires":true,"packages":{"":{"name":"x"}}}\n',
    [place + 'run.js']: "console.log('ℹ tests 3\\nℹ pass " + (3 - failed) + '\\nℹ fail ' + failed + "');\nprocess.exit(" + failed + ');\n',
  });
  write(0);
  const good = (await runWith(repo, ['js'])).ci;
  assert.strictEqual(good.status, 'success', JSON.stringify(good));
  assert.strictEqual(good.ran, 3);
  write(1);
  const bad = (await runWith(repo, ['js'])).ci;
  assert.strictEqual(bad.status, 'failure');
  assert.deepStrictEqual(bad.failedClasses, ['js']);
});

test('完了条件5: 検索の結果は、当たりなし・当たりあり・失敗に分かれる', async (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  const search = async () => (await runWith(repo, ['AppTest'])).search;
  assert.match((await search()).reason, /登録されていない/);
  registerSearch(repo, "console.log(JSON.stringify({ hits: [{ kind: 'アドレス', place: 'src/x:1', text: '当たった文字' }] }));");
  const hits = await search();
  assert.strictEqual(hits.status, 'hits');
  assert.deepStrictEqual(hits.hits, [{ kind: 'アドレス', place: 'src/x:1' }]); // 決めた項目のほかは残さない
  registerSearch(repo, "console.log('結果ではない文');");
  assert.match((await search()).reason, /結果を読めない/);
  registerSearch(repo, "console.log('{\"hits\":[{\"kind\":1}]}');");
  assert.match((await search()).reason, /形が違う/);
  registerSearch(repo, "console.log('{\"hits\":[]}'); process.exitCode = 1;");
  assert.match((await search()).reason, /失敗で終わった/);
  // 登録のあとで、プログラムか、一緒に読むファイルの中身が変わった。
  const { words } = registerSearch(repo, "console.log('{\"hits\":[]}');");
  assert.strictEqual((await search()).status, 'none');
  fs.writeFileSync(words, 'other\n');
  assert.match((await search()).reason, /登録のときと違う/);
});

test('完了条件5: 時間の上限を過ぎたプログラムは、孫のプログラムごと止める', async (t) => {
  const repo = makeRepo(t);
  const { runProgram } = require(path.join(repo.main, '.claude', 'hooks', 'loop-ci.js'));
  const pidFile = path.join(repo.root, 'pid.txt');
  const child = "require('fs').writeFileSync(" + JSON.stringify(pidFile) + ', String(process.pid)); setInterval(() => {}, 1000);';
  const parent = "require('child_process').spawn(process.execPath, ['-e', " + JSON.stringify(child) + "], { stdio: 'inherit' }); setInterval(() => {}, 1000);";
  const other = spawn(process.execPath, ['-e', 'setInterval(() => {}, 1000);'], { stdio: 'ignore' }); // ほかの作業のプログラム
  t.after(() => other.kill());
  const done = await runProgram(process.execPath, ['-e', parent], { cwd: repo.root, deadline: Date.now() + 3000 });
  assert.strictEqual(done.timedOut, true);
  assert.strictEqual(done.status, null);
  await new Promise((resolve) => { setTimeout(resolve, 1000); });
  // 0 を送るのは、止めずに、動いているかだけを見る書き方。
  assert.throws(() => process.kill(Number(fs.readFileSync(pidFile, 'utf8')), 0));
  assert.strictEqual(process.kill(other.pid, 0), true);
});

test('完了条件5: 流すテストの行は、決めた文字だけを受け付ける', (t) => {
  const { readTestLine } = makeRepo(t).store;
  assert.deepStrictEqual(readTestLine('なし'), []);
  assert.deepStrictEqual(readTestLine('AppTest,sample.OtherTest#works_well,js'), ['AppTest', 'sample.OtherTest#works_well', 'js']);
  for (const value of ['', 'App Test', 'A, B', 'A,', 'A;ls', 'A&&ls', '$(ls)', '"A"', 'A*', 'なし,A', 'A|B', '%PATH%']) assert.strictEqual(readTestLine(value), null, value);
});

test('完了条件5: 秘密になりうる環境の変数は、流すプログラムに渡さない', (t) => {
  const { cleanEnvironment } = require(path.join(makeRepo(t).main, '.claude', 'hooks', 'loop-ci.js'));
  process.env.SAMPLE_API_KEY = 'x';
  process.env.SPRING_DATASOURCE_URL = 'x';
  t.after(() => {
    delete process.env.SAMPLE_API_KEY;
    delete process.env.SPRING_DATASOURCE_URL;
  });
  const names = Object.keys(cleanEnvironment()).map((name) => name.toUpperCase());
  assert.ok(names.includes('PATH'));
  assert.ok(!names.includes('SAMPLE_API_KEY') && !names.includes('SPRING_DATASOURCE_URL'));
});

test('完了条件12: 同時に始めようとしても、手元の CI は1回だけ始まる', async (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putReport('maker');
  const script = path.join(repo.main, '.claude', 'hooks');
  const code = 'const s = require(' + JSON.stringify(path.join(script, 'loop-store.js')) + '); const d = require(' + JSON.stringify(path.join(script, 'loop-diff.js'))
    + '); const c = require(' + JSON.stringify(path.join(script, 'loop-ci.js')) + '); const state = s.loadIssue(1);'
    + ' const r = c.startRun(state, d.factsOf(state.ticket.folder, state.base)); process.exit(r === null ? 0 : 1);';
  const codes = await Promise.all(Array.from({ length: 8 }, () => new Promise((resolve) => {
    spawn(process.execPath, ['-e', code], { stdio: 'ignore' }).on('close', resolve);
  })));
  assert.deepStrictEqual(codes, Array(8).fill(0));
  await waitForRun(repo);
  assert.strictEqual(fs.readdirSync(path.join(repo.storeDir, '1', 'runs')).length, 1);
  assert.strictEqual(repo.state().ofKind('ci').length, 1);
});
