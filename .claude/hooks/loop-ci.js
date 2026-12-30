// 役の確かめを順番に回す仕組みの、手元の自動の確認（作る役が選んだテスト）と、公開してはいけないものの検索。
// 存在理由: 「テストが通った」「当たりがなかった」を、役の報告ではなく機械の記録で確かめるため。
//
// 使われ方は2つ。
//   部品として: hook と loop-cli.js が startRun を呼ぶ。始めた印を作り、このファイルを切り離した子のプログラムとして動かす。
//     切り離すのは、呼んだ hook が終わったあとも動き続けるようにするため。
//   プログラムとして: node loop-ci.js Issue番号 実行の名前。テストと検索を同時に流し、結果を1つずつ記録する。
//
// テストは、作業フォルダではなく、コミットの写しの上で流す（まだコミットしていない変更が、結果に混ざらないようにするため）。
//   写しは、一時の置き場所に、別の索引（GIT_INDEX_FILE）を使って書き出す。作業フォルダの一覧（git worktree）には載らないので、
//   ほかの守りや、壊す役の前後の比べに影響しない。
// 記録には、件数、失敗したテストの名前、組み立ての誤りの場所だけを書く。出力そのものと、検索に当たった文字は書かない。

'use strict';

const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn } = require('child_process');
const { commonDir, git } = require('./loop-diff.js');
const {
  RUN_LIMIT, fingerprint, issueDir, addToIssue, searchProgram, latestStart, runResult, testsToRun, testClass,
} = require('./loop-store.js');

const IS_WINDOWS = process.platform === 'win32';

// 流すプログラムに渡す環境の変数の名前。ここにないもの（データベースやメールの鍵など）は渡さない。
const PASSED_VARIABLES = new Set([
  'PATH', 'PATHEXT', 'SYSTEMROOT', 'SYSTEMDRIVE', 'WINDIR', 'COMSPEC', 'OS', 'TEMP', 'TMP', 'TMPDIR',
  'HOME', 'HOMEDRIVE', 'HOMEPATH', 'USERPROFILE', 'USERNAME', 'APPDATA', 'LOCALAPPDATA', 'PROGRAMDATA',
  'PROGRAMFILES', 'PROGRAMFILES(X86)', 'PROGRAMW6432', 'NUMBER_OF_PROCESSORS', 'PROCESSOR_ARCHITECTURE',
  'JAVA_HOME', 'LANG', 'LC_ALL', 'TZ',
]);

function cleanEnvironment() {
  return Object.fromEntries(Object.entries(process.env).filter(([name]) => PASSED_VARIABLES.has(name.toUpperCase())));
}

// ---------------------------------------------------------------
// プログラムを動かす
// ---------------------------------------------------------------

// 自分が始めたプログラムを、その子や孫ごと止める。ほかの作業のプログラムには触れない（番号で指すため）。
//   Windows は taskkill の /T（子もたどる）。ほかは、始めるときに分けたまとまり（番号に - を付ける）で止める。
function stopTree(child) {
  if (IS_WINDOWS) {
    const taskkill = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'taskkill.exe');
    spawn(taskkill, ['/PID', String(child.pid), '/T', '/F'], { stdio: 'ignore', windowsHide: true }).on('error', () => child.kill());
    return;
  }
  try {
    process.kill(-child.pid, 'SIGKILL');
  } catch (e) {
    child.kill('SIGKILL'); // まとまりがもうない
  }
}

// プログラムを1つ動かして、終わるか、時間の上限（deadline）になるまで待つ。
//   戻り値: { status: 終了コード（止めたときは null）, timedOut, output: 出力（後ろの方だけ） }
function runProgram(command, args, { cwd, deadline, input = '', verbatim = false }) {
  return new Promise((resolve, reject) => {
    const child = spawn(command, args, {
      cwd, env: cleanEnvironment(), stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true,
      windowsVerbatimArguments: verbatim, detached: !IS_WINDOWS,
    });
    let output = '';
    let timedOut = false;
    let giveUp = null;
    const collect = (chunk) => { output = (output + chunk).slice(-4 * 1024 * 1024); };
    const finish = (status) => {
      clearTimeout(timer);
      clearTimeout(giveUp);
      resolve({ status, timedOut, output });
    };
    const timer = setTimeout(() => {
      timedOut = true;
      stopTree(child);
      // 止めたのに終わりの知らせが来ないときも、待ち続けない。
      giveUp = setTimeout(() => finish(null), 10000);
    }, Math.max(0, deadline - Date.now()));
    child.stdout.setEncoding('utf8').on('data', collect);
    child.stderr.setEncoding('utf8').on('data', collect);
    child.stdin.on('error', () => {}); // 入力を読まずに終わるプログラムもある
    child.stdin.end(input);
    child.on('error', (e) => {
      clearTimeout(timer);
      reject(e);
    });
    child.on('close', (status) => finish(timedOut ? null : status));
  });
}

// リポジトリの入り口のスクリプト（mvnw と npm）を動かす。words は、この中で決めた文字か、形を確かめたテストの名前だけ。
//   Windows の .cmd は、cmd.exe を通さないと動かない。/d は、設定で決めた命令を先に動かさない指定、/s /c は、後ろの全体を1つの命令として読む指定。
//   テストの名前の , は、cmd.exe では語の区切りにもなるので、語ごとに引用符で囲む。
function runScript(windowsName, otherWords, words, options) {
  if (!IS_WINDOWS) return runProgram(otherWords[0], [...otherWords.slice(1), ...words], options);
  const shell = path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'cmd.exe');
  const line = [windowsName, ...words.map((word) => '"' + word + '"')].join(' ');
  return runProgram(shell, ['/d', '/s', '/c', '"' + line + '"'], { ...options, verbatim: true });
}

// ---------------------------------------------------------------
// テスト
// ---------------------------------------------------------------

// コミットの中身を、folder に書き出す。index は、このためだけの索引のファイル。
function copyCommit(commit, folder, index) {
  fs.mkdirSync(folder);
  const env = { GIT_DIR: commonDir(), GIT_WORK_TREE: folder, GIT_INDEX_FILE: index };
  git(folder, ['read-tree', commit], { env });
  git(folder, ['checkout-index', '--all', '--force'], { env });
}

// Maven のテストの記録（TEST-*.xml）から、流れたテストを { className, name, failed, skipped } の並びで読む。
function readReports(folder) {
  if (!fs.existsSync(folder)) return [];
  return fs.readdirSync(folder).filter((name) => /^TEST-.*\.xml$/.test(name)).flatMap((name) => {
    // テストが出した文字（CDATA の中）に、同じ形の文字があっても数えないように、先に除く。
    const text = fs.readFileSync(path.join(folder, name), 'utf8').replace(/<!\[CDATA\[[\s\S]*?\]\]>/g, '');
    return text.split(/<testcase\s/).slice(1).map((part) => {
      const attribute = (key) => (new RegExp('(?:^|\\s)' + key + '="([^"]*)"').exec(part.split('>')[0]) || ['', ''])[1];
      const body = part.split('</testcase>')[0];
      return {
        className: attribute('classname'), name: attribute('name'),
        failed: /<(?:failure|error)[\s>/]/.test(body), skipped: /<skipped[\s>/]/.test(body),
      };
    });
  });
}

// 組み立ての誤りの場所（ファイルと行）だけを、出力から取り出す。
function compileErrors(output) {
  const places = [...output.matchAll(/\[ERROR\]\s+(\S.*?\.(?:java|xml)):\[(\d+),\d+\]/g)]
    .map(([, file, line]) => file.replace(/\\/g, '/').replace(/^.*\/source\//, '') + ':' + line);
  return [...new Set(places)].slice(0, 20);
}

// Maven のテストを流す。
async function runMaven(tests, source, deadline) {
  const done = await runScript('.\\mvnw.cmd', ['sh', './mvnw'], ['-B', '-ntp', 'test', '-Dtest=' + tests.join(',')], { cwd: source, deadline });
  const cases = readReports(path.join(source, 'target', 'surefire-reports'));
  const failed = cases.filter((c) => c.failed);
  const nameOf = (c) => c.className.split('.').pop();
  // 頼んだのに、1件も流れなかったもの（名前の書き間違いなど。ほかのテストが流れれば、Maven は成功で終わる）。
  const absent = tests.filter((test) => {
    const method = test.split('#')[1] || '';
    return !cases.some((c) => c.className.split(/[.$]/).includes(testClass(test)) && c.name.startsWith(method));
  });
  return {
    status: done.timedOut ? 'timeout' : done.status === 0 && failed.length === 0 && absent.length === 0 ? 'success' : 'failure',
    ran: cases.filter((c) => !c.skipped).length,
    failed: failed.map((c) => nameOf(c) + '#' + c.name),
    failedClasses: [...new Set(failed.map((c) => nameOf(c).split('$')[0]))],
    absent,
    compileErrors: compileErrors(done.output),
  };
}

// 画面のプログラムの単体のテストを流す。部品は、写しの中に入れる（入れるときに、部品の側のスクリプトを動かさない）。
async function runScreenTests(source, deadline) {
  const npm = (words) => runScript('npm.cmd', ['npm'], ['--prefix', 'src/test/unit/js', ...words], { cwd: source, deadline });
  const result = { ran: 0, failed: [], failedClasses: [], absent: [], compileErrors: [] };
  const installed = await npm(['ci', '--ignore-scripts']);
  if (installed.status !== 0) {
    return { ...result, status: installed.timedOut ? 'timeout' : 'failure', reason: '画面のテストの部品を入れられなかった' };
  }
  const done = await npm(['test']);
  // node のテストの、終わりのまとめの行（「ℹ pass 12」など）から件数を読む。\x1b の部分は、文字の色の指定。
  const text = done.output.replace(/\x1b\[[\d;]*m/g, '');
  const count = (word) => Number((new RegExp('^\\S+ ' + word + ' (\\d+)\\s*$', 'm').exec(text) || [0, 0])[1]);
  result.ran = count('pass') + count('fail');
  const isGood = done.status === 0 && count('fail') === 0;
  if (!isGood) result.failed = result.failedClasses = ['js'];
  return { ...result, status: done.timedOut ? 'timeout' : isGood ? 'success' : 'failure' };
}

// 選ばれたテストを流して、結果をまとめる。
//   名前が IT で終わるもの（本物のデータベースかブラウザーを使う）は、手元では流さず、名前だけを残す。
async function runTests(start, work, deadline) {
  const notRunHere = start.tests.filter((test) => testClass(test).endsWith('IT'));
  const runnable = start.tests.filter((test) => !notRunHere.includes(test));
  const empty = { ran: 0, failed: [], failedClasses: [], absent: [], compileErrors: [], tests: start.tests, notRunHere };
  if (runnable.length === 0) {
    return start.changesMainCode
      ? { ...empty, status: 'failure', reason: '本番のコードが変わったのに、手元で流すテストがない' }
      : { ...empty, status: 'success' };
  }
  const source = path.join(work, 'source');
  copyCommit(start.commit, source, path.join(work, 'index'));
  const parts = [];
  const mavenTests = runnable.filter((test) => test !== 'js');
  if (mavenTests.length > 0) parts.push(await runMaven(mavenTests, source, deadline));
  if (runnable.includes('js')) parts.push(await runScreenTests(source, deadline));
  const join = (key) => parts.flatMap((part) => part[key]);
  return {
    ...empty,
    status: ['timeout', 'failure'].find((status) => parts.some((part) => part.status === status)) || 'success',
    ran: parts.reduce((sum, part) => sum + part.ran, 0),
    failed: join('failed'), failedClasses: join('failedClasses'), absent: join('absent'), compileErrors: join('compileErrors'),
    reason: parts.map((part) => part.reason).filter(Boolean).join('、') || undefined,
  };
}

// ---------------------------------------------------------------
// 検索
// ---------------------------------------------------------------

// 登録した検索のプログラムを動かす。約束は、次のとおり。
//   標準入力: { folder: 作業フォルダ, base: 分かれた元のコミット, commit: 今のコミット } の JSON
//   標準出力: { "hits": [ { "kind": 種類, "place": 場所 } ] } の JSON。当たった文字は入れない
//   終了コード: 0（当たりがあっても 0）。ほかは失敗とみなす
async function runSearch(start, work, deadline) {
  const failure = (reason) => ({ status: 'failure', hits: [], reason });
  const registered = searchProgram();
  if (registered === null) return failure('検索のプログラムが登録されていない');
  for (const { file, hash } of registered.files) {
    if (!fs.existsSync(file) || fingerprint(fs.readFileSync(file)) !== hash) return failure('検索のプログラムか、それが読むファイルが、登録のときと違う');
  }
  const input = JSON.stringify({ folder: start.folder, base: start.from, commit: start.commit });
  const done = await runProgram(process.execPath, [registered.program], { cwd: work, deadline, input });
  if (done.timedOut) return { status: 'timeout', hits: [] };
  if (done.status !== 0) return failure('検索のプログラムが失敗で終わった');
  let hits;
  try {
    ({ hits } = JSON.parse(done.output));
  } catch (e) {
    return failure('検索の結果を読めない');
  }
  const isShort = (text) => typeof text === 'string' && text !== '' && text.length <= 300;
  if (!Array.isArray(hits) || !hits.every((hit) => hit && isShort(hit.kind) && isShort(hit.place))) return failure('検索の結果の形が違う');
  return { status: hits.length === 0 ? 'none' : 'hits', hits: hits.map(({ kind, place }) => ({ kind, place })) };
}

// ---------------------------------------------------------------
// 始める・流す
// ---------------------------------------------------------------

// 今のコミットの手元の CI と検索を、裏で始める。始められないときは、その理由を返す。始めたか、もう始まっていれば null。
//   again: やり直すか。同じ番号の印は1つしか作れない（wx は「なければ作る」指定）ので、同時に呼ばれても1回だけ始まる。
function startRun(state, facts, again = false) {
  const tests = testsToRun(state, facts.commit);
  if (tests === null) return '作る役の報告に「流すテスト:」の行がまだないので、手元の CI を始められません';
  const { key, number } = latestStart(state, facts.commit);
  if (number > 0 && !again) return null;
  if (number > 0 && ['ci', 'search'].some((kind) => runResult(state, facts.commit, kind).status === 'running')) return '前に始めたものが、まだ動いています';
  const run = key + '-' + (number + 1);
  const { folder, commit, from, changesMainCode } = facts;
  const start = { run, commit, ticket: state.ticketId, base: state.base, folder, from, changesMainCode, tests };
  fs.mkdirSync(path.join(state.dir, 'runs'), { recursive: true });
  try {
    fs.writeFileSync(path.join(state.dir, 'runs', run + '.start'), JSON.stringify(start), { flag: 'wx' });
  } catch (e) {
    if (e.code === 'EEXIST') return null;
    throw e;
  }
  const child = spawn(process.execPath, [__filename, String(state.issue), run], {
    cwd: os.tmpdir(), env: cleanEnvironment(), detached: true, stdio: 'ignore', windowsHide: true,
  });
  child.on('error', () => {}); // 動かなければ結果が残らず、「途中で落ちた」になる
  child.unref(); // 子の終わりを待たずに、呼んだ側が終われるようにする
  return null;
}

// テストと検索を同時に流して、終わったものから記録する。
async function main(issue, run) {
  const start = JSON.parse(fs.readFileSync(path.join(issueDir(issue), 'runs', run + '.start'), 'utf8'));
  const { commit, ticket, base } = start;
  const deadline = Date.now() + RUN_LIMIT;
  const work = fs.mkdtempSync(path.join(os.tmpdir(), 'agent-loop-'));
  // 流している途中の想定の外の異常も、失敗として記録する。
  const record = async (kind, running, blank) => {
    const result = await running.catch(() => ({ ...blank, status: 'failure', reason: '流す仕組みに異常が起きた' }));
    addToIssue(issue, kind, { run, commit, ticket, base, ...result }, run);
  };
  try {
    await Promise.all([
      record('ci', runTests(start, work, deadline), {
        ran: 0, failed: [], failedClasses: [], absent: [], compileErrors: [], tests: start.tests, notRunHere: [],
      }),
      record('search', runSearch(start, work, deadline), { hits: [] }),
    ]);
  } finally {
    // 自分が作った写しだけを片付ける。消せないとき（ほかのプログラムが開いているなど）は、一時の置き場所に残る。
    try {
      fs.rmSync(work, { recursive: true, force: true, maxRetries: 10, retryDelay: 500 });
    } catch (e) {
      // 結果はもう記録したので、片付けの失敗では何もしない。
    }
  }
}

module.exports = { startRun, runProgram, cleanEnvironment, readReports, compileErrors };

// require.main === module は、部品として読み込まれたのではなく、このファイルが直接動かされたことを表す。
if (require.main === module) {
  main(process.argv[2], process.argv[3]).then(() => process.exit(0), () => process.exit(1));
}
