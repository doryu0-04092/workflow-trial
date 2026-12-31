// 役の確かめを順番に回す仕組みの試験で使う、仮のリポジトリの部品。
// 存在理由: 本物の記録、GitHub、アプリのテストに触れずに、Claude Code が呼ぶときと同じ形で hook とコマンドを試すため。
//
// 仮のリポジトリの形（一時の置き場所に、試験ごとに作る）:
//   remote.git/   手元の仮の送り先（GitHub の代わり）
//   main/         本来の作業フォルダ。hook の写し、登録のある設定、偽の mvnw を置く
//   work/         依頼票の作業フォルダ（git worktree で分けたもの。枝は feat/1-sample）
//   bin/          偽の gh
//   home/         利用者のフォルダの代わり（試験を流す人の設定に、結果が左右されないようにするため）

'use strict';

const path = require('path');
const fs = require('fs');
const os = require('os');
const assert = require('node:assert');
const { spawnSync } = require('child_process');

const HOOKS = path.resolve(__dirname, '..');
const BRANCH = 'feat/1-sample';

// 2つの hook が、すべて登録された設定。
const REGISTERED = {
  hooks: {
    PreToolUse: [{
      matcher: 'Read|Edit|Write|MultiEdit|NotebookEdit|Bash|PowerShell|Monitor',
      hooks: [{ type: 'command', command: 'node "${CLAUDE_PROJECT_DIR}/.claude/hooks/loop-gate.js"', timeout: 600, onFailure: 'block' }],
    }],
    SubagentStop: [{
      hooks: [{ type: 'command', command: 'node "${CLAUDE_PROJECT_DIR}/.claude/hooks/loop-finish.js"', timeout: 600, onFailure: 'block' }],
    }],
  },
};

// 偽の Maven の中身。頼まれたクラスごとに、fake-maven.json の指示のとおりの記録を書く。
//   failed: 失敗させるクラス。absent: 流れなかったことにするクラス。compile: 組み立ての誤りにするか。
const FAKE_MAVEN = `
const fs = require('fs');
const path = require('path');
const order = JSON.parse(fs.readFileSync('fake-maven.json', 'utf8'));
if (order.compile) {
  console.log('[ERROR] ' + path.resolve('src/main/java/App.java').replace(/\\\\/g, '/') + ':[3,5] cannot find symbol');
  process.exit(1);
}
const names = process.argv.find((arg) => arg.startsWith('-Dtest=')).slice(7).split(',')
  .map((name) => name.split('#')[0].split('.').pop()).filter((name) => !order.absent.includes(name));
fs.mkdirSync('target/surefire-reports', { recursive: true });
for (const name of names) {
  const isFailed = order.failed.includes(name);
  fs.writeFileSync('target/surefire-reports/TEST-' + name + '.xml', '<testsuite><testcase name="works" classname="sample.' + name + '" time="0.1">'
    + (isFailed ? '<failure message="x">x</failure>' : '') + '<system-out><![CDATA[<testcase name="no" classname="No">]]></system-out></testcase></testsuite>');
}
process.exit(names.some((name) => order.failed.includes(name)) ? 1 : 0);
`;

const FILES = {
  '.gitignore': 'target/\n.claude/worktrees/\n*.log\n',
  '.claude/settings.json': JSON.stringify(REGISTERED, null, 2) + '\n',
  'fake-maven.js': FAKE_MAVEN,
  'fake-maven.json': '{"failed":[],"absent":[],"compile":false}\n',
  'mvnw.cmd': '@node fake-maven.js %*\r\n',
  mvnw: 'exec node fake-maven.js "$@"\n',
  'src/main/java/App.java': 'package sample;\n\nclass App {\n    String url() {\n        return "http://example";\n    }\n}\n',
  'src/main/resources/app.sql': 'select 1;\n',
  'docs/note.md': 'note\n',
  'notes.txt': 'notes\n',
};

// 子のプログラムを動かす。
function run(command, args, options) {
  const result = spawnSync(command, args, { encoding: 'utf8', timeout: 120000, windowsHide: true, ...options });
  if (result.error) throw result.error;
  return result;
}

// 仮のリポジトリを1つ作る。t は node:test の試験の文脈（終わったら片付けるために使う）。
function makeRepo(t) {
  // realpathSync.native は、一時の置き場所の短い名前（Windows）を、本当の名前に直すため。
  const root = fs.realpathSync.native(fs.mkdtempSync(path.join(os.tmpdir(), 'loop-test-')));
  const main = path.join(root, 'main');
  const work = path.join(root, 'work');
  const bin = path.join(root, 'bin');
  const home = path.join(root, 'home');
  t.after(() => fs.rmSync(root, { recursive: true, force: true, maxRetries: 20, retryDelay: 500 }));

  const git = (folder, ...args) => {
    const result = run('git', ['-c', 'user.name=test', '-c', 'user.email=test', '-c', 'commit.gpgsign=false', ...args], { cwd: folder });
    assert.strictEqual(result.status, 0, 'git ' + args.join(' ') + '\n' + result.stderr);
    return result.stdout.trim();
  };
  const write = (folder, files) => {
    for (const [name, text] of Object.entries(files)) {
      fs.mkdirSync(path.dirname(path.join(folder, name)), { recursive: true });
      fs.writeFileSync(path.join(folder, name), text);
    }
  };

  fs.mkdirSync(main);
  fs.mkdirSync(bin);
  fs.mkdirSync(home);
  git(root, 'init', '--quiet', '--bare', '--initial-branch=main', 'remote.git');
  git(main, 'init', '--quiet', '--initial-branch=main');
  git(main, 'config', 'core.autocrlf', 'false');
  write(main, FILES);
  fs.mkdirSync(path.join(main, '.claude', 'hooks'));
  for (const name of fs.readdirSync(HOOKS).filter((entry) => entry.endsWith('.js'))) {
    fs.copyFileSync(path.join(HOOKS, name), path.join(main, '.claude', 'hooks', name));
  }
  git(main, 'add', '--all');
  git(main, 'commit', '--quiet', '-m', 'first');
  git(main, 'remote', 'add', 'origin', path.join(root, 'remote.git').replace(/\\/g, '/'));
  git(main, 'push', '--quiet', 'origin', 'main');
  git(main, 'worktree', 'add', '--quiet', '-b', BRANCH, work);

  // hook とコマンドが使うものと同じ部品を、記録を直接用意するために使う。
  const store = require(path.join(main, '.claude', 'hooks', 'loop-store.js'));
  const diff = require(path.join(main, '.claude', 'hooks', 'loop-diff.js'));

  // HOME と USERPROFILE は、node が利用者のフォルダを求めるときに見るもの（後ろが Windows）。
  const env = { ...process.env, CLAUDE_PROJECT_DIR: main, PATH: bin + path.delimiter + process.env.PATH, HOME: home, USERPROFILE: home };
  const node = (script, args, options) => run(process.execPath, [path.join(main, '.claude', 'hooks', script), ...args], { env, ...options });
  // hook を1回動かして、{ decision: 'pass' | 'ask' | 'allow' | 'block', reason } を返す。決めたもののほかの終わり方は、誤りにする。
  //   allow（確認の画面を出さずに通す）は、Google Cloud の道具の守りだけが返す。
  const hook = (script, input) => {
    const result = node(script, [], { input: typeof input === 'string' ? input : JSON.stringify(input), cwd: main });
    if (result.status === 2 && result.stderr.startsWith('止めました: ')) return { decision: 'block', reason: result.stderr };
    assert.strictEqual(result.status, 0, result.stderr);
    if (result.stdout === '') return { decision: 'pass', reason: '' };
    const said = JSON.parse(result.stdout);
    if (said.decision === 'block') return { decision: 'block', reason: said.reason };
    const { permissionDecision, permissionDecisionReason } = said.hookSpecificOutput;
    assert.ok(permissionDecision === 'ask' || (permissionDecision === 'allow' && script === 'gcloud-guard.js'), result.stdout);
    return { decision: permissionDecision, reason: permissionDecisionReason };
  };

  const repo = {
    root, main, work, bin, home, git, write, store, diff, hook,
    storeDir: path.join(main, '.git', 'agent-loop'),
    ticketPath: path.join(main, '.git', 'agent-loop', '1', 'ticket.json'),
    finish: (input) => hook('loop-finish.js', input),
    cli: (...args) => node('loop-cli.js', args, { cwd: main }),
  };

  // 道具の操作を1つ、守りに渡す。agent は役（{ agent_id, agent_type }）。渡さなければ、相談役の操作。
  repo.gate = (tool, given, { agent = {}, cwd = work } = {}) => (
    hook('loop-gate.js', { tool_name: tool, tool_input: given, cwd, ...agent }));
  repo.bash = (command, options) => repo.gate('Bash', { command }, options);

  // うまくいくはずの、相談役のコマンド。
  repo.cliOk = (...args) => {
    const result = repo.cli(...args);
    assert.strictEqual(result.status, 0, args.join(' ') + '\n' + result.stdout + result.stderr);
    return result.stdout;
  };

  // 依頼票のファイルを作って、その場所を返す。
  repo.writeTicket = (changes = {}) => {
    const file = path.join(root, 'ticket-' + store.randomName() + '.json');
    fs.writeFileSync(file, JSON.stringify({
      issue: 1, branch: BRANCH, folder: work, target: 'origin/main', conditions: ['1. 動く'],
      files: ['src/', 'fake-maven.json'], securityItems: ['A05'], maker: 'executor', ...changes,
    }));
    return file;
  };
  repo.start = (changes) => repo.cliOk('start', repo.writeTicket(changes));

  // 作業フォルダのファイルを書いて、コミットする。コミットの番号を返す。
  repo.commit = (files = { 'src/main/java/App.java': FILES['src/main/java/App.java'].replace('example', 'changed-' + store.randomName()) }) => {
    write(work, files);
    git(work, 'add', '--all');
    git(work, 'commit', '--quiet', '-m', 'change');
    return git(work, 'rev-parse', 'HEAD');
  };

  repo.state = () => store.loadIssue(1);
  repo.facts = () => diff.factsOf(work, repo.state().base);
  // 今のコミットと今の依頼票に結び付く、記録の共通の項目。
  const tied = () => ({ commit: repo.facts().commit, ticket: repo.state().ticketId, base: repo.state().base });

  // 手元の CI と検索の結果を、流さずに記録する。ci か search を null にすると、その結果は書かない（始めた印だけになる）。
  repo.putRun = ({ ci = 'success', ran = 1, search = 'none', hits = [], more = {} } = {}) => {
    const { key, number, file } = store.latestStart(repo.state(), repo.facts().commit);
    const name = key + '-' + (number + 1);
    write(path.dirname(file), { [name + '.start']: '{}' });
    const blank = { failed: [], failedClasses: [], absent: [], compileErrors: [], tests: [], notRunHere: [] };
    if (ci !== null) store.addToIssue(1, 'ci', { run: name, ...tied(), status: ci, ran, ...blank, ...more });
    if (search !== null) store.addToIssue(1, 'search', { run: name, ...tied(), status: search, hits });
    return path.join(path.dirname(file), name + '.start');
  };

  // 役の報告を、hook を通さずに記録する。
  repo.putReport = (role, data = {}) => {
    const blank = {
      maker: { verdict: '完了', testsToRun: ['AppTest'] },
      security: { verdict: '問題なし' },
      breaker: { failedTests: 0, mismatch: [], tests: [] },
      verifier: { verdict: '直し', search: '該当なし' },
    }[role];
    store.addToIssue(1, 'reports', { role, round: repo.state().round, ...tied(), usable: true, serious: false, ...blank, ...data });
  };

  // 合格に要る結果を、すべてそろえる（検証役の報告を除く）。
  repo.putGoodResults = () => {
    repo.putReport('maker');
    repo.putRun();
    repo.putReport('security');
    repo.putReport('breaker');
  };

  // 役を1体用意する。enter は依頼票を読む操作、finish は報告を渡して終わる操作。
  repo.agent = (type) => {
    const agent = { agent_id: 'agent-' + store.randomName(), agent_type: type };
    return {
      agent,
      enter: (options) => repo.gate('Read', { file_path: repo.ticketPath }, { agent, ...options }),
      finish: (message) => repo.finish({ ...agent, last_assistant_message: message, stop_hook_active: false }),
    };
  };
  // 依頼票を読んで、結び付いた役。
  repo.entered = (type) => {
    const one = repo.agent(type);
    const { decision, reason } = one.enter();
    assert.strictEqual(decision, 'pass', reason);
    return one;
  };

  // 偽の gh が返す、プルリクエストの状態を決める。changes で、ほかの項目も変えられる（マージ済みにするなど）。
  repo.setPull = (commit, checks, changes = {}) => {
    write(bin, {
      'pull.json': JSON.stringify({
        state: 'OPEN', baseRefName: 'main', headRefName: BRANCH, headRefOid: commit, statusCheckRollup: checks, ...changes,
      }),
      'gh.cmd': '@type "%~dp0pull.json"\r\n',
      gh: '#!/bin/sh\ncat "$(dirname "$0")/pull.json"\n',
    });
    fs.chmodSync(path.join(bin, 'gh'), 0o755);
  };
  return repo;
}

// 報告の文を作る。lines は、行の名前と値。
function report(lines) {
  return '報告です。\n\n' + Object.entries(lines).map(([name, value]) => name + ': ' + value).join('\n') + '\n';
}

// 検証役の合格の報告。
function passReport(changes = {}) {
  return report({ 回: 1, 判定: '合格', 検索の判定: '該当なし', 重大な欠陥: 'なし', ...changes });
}

// 結果が決めたとおりかと、想定の外の異常で止まったのではないことを見る。reason は、理由の文に含まれるはずの形。
function expectBlock({ decision, reason }, wanted) {
  assert.strictEqual(decision, 'block', '止まらなかった');
  assert.match(reason, wanted);
}

module.exports = { BRANCH, FILES, REGISTERED, makeRepo, report, passReport, expectBlock, run };
