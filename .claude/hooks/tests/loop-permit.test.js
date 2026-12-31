// まとめて取った許可（作業ごとの許可と、プロジェクトの登録）の試験。
// 存在理由: 責任者が画面で許可した一覧と一字一句同じコマンドだけが、決めた回数と期限の中で通ることと、
// 載せられないもの、壊れた記録、役の操作では、今までどおり止まるか確認の画面になることを確かめるため。
// 入力のコマンドは、文字として守りに渡すだけで、実行しない。記録は、仮のリポジトリの中にだけ作る。
// 期限の試験は、記録の時刻を試験の側で書いて作るので、待たない。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const { BRANCH, makeRepo, report, expectBlock } = require('./loop-repo.js');
// 1件を載せてよいかの確かめ。記録の置き場所を見ないので、仮のリポジトリを作らずに使える。
const { problemsOf } = require(path.join(__dirname, '..', 'loop-permit.js'));

const PROJECT = ' --project=sample-1';
const DESCRIBE = 'gcloud run services describe sample-service --region=asia-southeast1' + PROJECT;
const EXECUTE = 'gcloud run jobs execute sample-job --region=asia-southeast1 --wait' + PROJECT;
const APP = 'asia-southeast1-docker.pkg.dev/sample-1/sample-repo/sample-app';
const DIGEST = '@sha256:' + 'a'.repeat(64);
const DEPLOY = 'gcloud run deploy sample-service --region=asia-southeast1 --image=' + APP + DIGEST + PROJECT;

// 一覧の1件。item は作業ごとの許可、entry は登録（回数を書かない）。
const item = (command, changes) => ({ tool: 'Bash', command, uses: 1, note: '試す', ...changes });
const entry = (command, changes) => ({ tool: 'Bash', command, note: '試す', ...changes });

const slash = (place) => place.replace(/\\/g, '/');

// 仮のリポジトリに、許可の試験で使う操作を足す。
function setUp(t) {
  const repo = makeRepo(t);
  const { fingerprint, randomName, addRecord } = repo.store;
  repo.parts = require(path.join(repo.main, '.claude', 'hooks', 'loop-permit.js'));
  // ファイルを書いて、場所と指紋を返す。
  repo.put = (name, text) => {
    const file = slash(path.join(repo.root, name));
    fs.writeFileSync(file, text);
    return { file, hash: fingerprint(text) };
  };
  // 一覧のファイルを作って、コマンドの引数（場所と指紋）を返す。
  repo.list = (items) => {
    const { file, hash } = repo.put('list-' + randomName() + '.json', JSON.stringify(items, null, 2));
    return [file, hash];
  };
  repo.permit = (items, work = '1') => repo.cliOk('permit', work, ...repo.list(items));
  repo.register = (items) => repo.cliOk('register', ...repo.list(items));
  // 仕組みを通さずに、記録に直接入れる。
  repo.direct = (kind, items, at = Date.now()) => {
    const dir = repo.parts.permitDir();
    fs.mkdirSync(dir, { recursive: true });
    fs.appendFileSync(path.join(dir, 'index.txt'), '');
    addRecord(dir, kind + '/' + randomName() + '.json', { work: '1', at: new Date(at).toISOString(), items });
  };
  // Google Cloud の道具の守りの判定。
  repo.cloud = (command, { tool = 'Bash', agent = {} } = {}) => (
    repo.hook('gcloud-guard.js', { tool_name: tool, tool_input: { command }, cwd: repo.main, ...agent }).decision);
  // loop-cli.js の操作を打とうとしたときの、loop-gate.js の判定。
  repo.typed = (words, agent = {}) => repo.bash('node .claude/hooks/loop-cli.js ' + words.join(' '), { ...agent, cwd: repo.main });
  return repo;
}

// 結果を渡す先のスクリプトと、それが読むファイルを作り、P-9 の形の1件に要るものを返す。
const SCRIPT = 'const fs = require("fs");\nconst path = require("path");\nconst wanted = fs.readFileSync(process.argv[2], "utf8");\n'
  + 'process.stdout.write(path.basename(process.argv[2]) + wanted + fs.readFileSync(0, "utf8"));\n';
function putProgram(repo, script = SCRIPT) {
  const files = [repo.put('check.js', script), repo.put('wanted.json', '{}\n')];
  return { command: DESCRIBE + ' --format=json | node ' + files.map(({ file }) => file).join(' '), files };
}

// ---------------------------------------------------------------
// 完了条件2: 通るもの
// ---------------------------------------------------------------

test('許可 完了条件2: 同じコマンドは決めた回数だけ通り、1文字違い、道具違い、回数切れは確認の画面になる', (t) => {
  const repo = setUp(t);
  assert.strictEqual(repo.cloud(EXECUTE), 'ask');
  repo.permit([item(EXECUTE, { uses: 2 }), item(DEPLOY, { tool: 'PowerShell' })]);
  for (const command of [EXECUTE + ' ', EXECUTE.replace('sample-job', 'sample-jox'), EXECUTE.replace(' --wait', '  --wait'), EXECUTE + ' --quiet']) {
    assert.strictEqual(repo.cloud(command), 'ask', command);
  }
  assert.strictEqual(repo.cloud(EXECUTE, { tool: 'PowerShell' }), 'ask');
  assert.strictEqual(repo.cloud(DEPLOY), 'ask');
  assert.deepStrictEqual([1, 2, 3].map(() => repo.cloud(EXECUTE)), ['allow', 'allow', 'ask']);
  assert.deepStrictEqual([1, 2].map(() => repo.cloud(DEPLOY, { tool: 'PowerShell' })), ['allow', 'ask']);
});

test('許可 完了条件2: 期限の中では通り、期限ちょうど、期限切れ、作る前の時刻は確認の画面になる', (t) => {
  const repo = setUp(t);
  const { TIME_LIMIT, isInTime, currentItems } = repo.parts;
  const now = Date.now();
  repo.direct('permit', [item(EXECUTE)], now - TIME_LIMIT); // 守りが動く時には、期限ちょうどか、過ぎている
  repo.direct('permit', [item(EXECUTE)], now + TIME_LIMIT);
  assert.strictEqual(repo.cloud(EXECUTE), 'ask');
  repo.direct('permit', [item(EXECUTE)], now - TIME_LIMIT + 10 * 60 * 1000);
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
  // 期限ちょうどの境目は、時刻を渡して見る。
  const at = new Date(now).toISOString();
  assert.deepStrictEqual([0, TIME_LIMIT - 1, TIME_LIMIT, TIME_LIMIT + 1, -1].map((past) => isInTime(at, now + past)), [true, true, false, false, false]);
  assert.strictEqual(isInTime('x', now), false);
  repo.parts.revokeAll();
  repo.direct('permit', [item(EXECUTE)], now);
  assert.deepStrictEqual([TIME_LIMIT - 1, TIME_LIMIT].map((past) => currentItems(now + past)[0].isUsable), [true, false]);
});

test('許可 完了条件2: 取り消したあとと、close で作業を片付けたあとは、確認の画面になり、別の作業の許可は残る', (t) => {
  const repo = setUp(t);
  repo.permit([item(EXECUTE, { uses: 5 })]);
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
  repo.cliOk('revoke', 'work', '1');
  assert.strictEqual(repo.cloud(EXECUTE), 'ask');

  repo.start();
  const commit = repo.commit();
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '合格' });
  repo.setPull(commit, [], { state: 'MERGED' });
  repo.permit([item(EXECUTE, { uses: 5 })]);
  repo.permit([item(DESCRIBE, { uses: 5 })], 'after-1');
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
  assert.match(repo.cliOk('close', '1', '7'), /#1 の許可を取り消しました/);
  assert.strictEqual(repo.cloud(EXECUTE), 'ask');
  assert.strictEqual(repo.cloud(DESCRIBE), 'allow');
});

test('許可 完了条件2: 同時に来ても、残りの回数を超えて通らない', async (t) => {
  const repo = setUp(t);
  // 守りを、終わりを待たずに同時に動かして、判定の並びを返す。
  const together = (command, count) => Promise.all(Array.from({ length: count }, () => new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [path.join(repo.main, '.claude', 'hooks', 'gcloud-guard.js')], { cwd: repo.main, stdio: ['pipe', 'pipe', 'ignore'] });
    let said = '';
    child.stdout.on('data', (chunk) => { said += chunk; });
    child.on('error', reject);
    child.on('close', () => resolve(said === '' ? 'なし' : JSON.parse(said).hookSpecificOutput.permissionDecision));
    child.stdin.end(JSON.stringify({ tool_name: 'Bash', tool_input: { command }, cwd: repo.main }));
  })));
  repo.permit([item(EXECUTE), item(DESCRIBE, { uses: 3 })]);
  assert.deepStrictEqual((await together(EXECUTE, 2)).sort(), ['allow', 'ask']); // 残り1回のときに2つ
  assert.deepStrictEqual((await together(DESCRIBE, 6)).sort(), ['allow', 'allow', 'allow', 'ask', 'ask', 'ask']);
});

// ---------------------------------------------------------------
// 完了条件3: 責任者の確認と、すり替え
// ---------------------------------------------------------------

test('許可 完了条件3: 許可と登録を作る操作は、中身を示した確認の画面になり、見る操作と取り消す操作は画面を出さない', (t) => {
  const repo = setUp(t);
  const asked = repo.typed(['permit', '1', ...repo.list([item(EXECUTE, { uses: 3, note: 'ジョブを動かす' }), item(DESCRIBE)])]);
  assert.strictEqual(asked.decision, 'ask', asked.reason);
  for (const text of ['作業「1」', '3回まで: ' + EXECUTE, 'ジョブを動かす', '1回まで: ' + DESCRIBE]) assert.ok(asked.reason.includes(text), text);
  const program = putProgram(repo);
  const shown = repo.typed(['permit', 'try-1', ...repo.list([item(program.command, { files: program.files })])]);
  assert.strictEqual(shown.decision, 'ask', shown.reason);
  for (const { file, hash } of program.files) assert.ok(shown.reason.includes(file) && shown.reason.includes(hash), file);
  const registered = repo.typed(['register', ...repo.list([entry(DESCRIBE)])]);
  assert.strictEqual(registered.decision, 'ask', registered.reason);
  assert.ok(registered.reason.includes(DESCRIBE));
  for (const words of [['permits'], ['revoke', 'work', '1'], ['revoke', 'item', 'x'], ['revoke', 'all']]) assert.strictEqual(repo.typed(words).decision, 'pass', words.join(' '));
  // 画面を出しただけでは、許可はできていない。
  assert.ok(!fs.existsSync(repo.parts.permitDir()));
  assert.strictEqual(repo.cloud(EXECUTE), 'ask');
});

test('許可 完了条件3: 指紋か作業の名前がおかしい一覧は、画面を出さずに止まり、記録も作られない', (t) => {
  const repo = setUp(t);
  const [file, hash] = repo.list([item(EXECUTE)]);
  const [other] = repo.list([item(EXECUTE, { uses: 2 })]);
  const notList = repo.put('object.json', '{}');
  const notJson = repo.put('broken.json', '[');
  const cases = [
    [['permit', '1', other, hash], /指紋と違います/],
    [['permit', '1', file], /指紋（SHA-256/],
    [['permit', '1', file, hash.toUpperCase()], /指紋（SHA-256/],
    [['permit', '1', slash(repo.root) + '/none.json', hash], /読めません/],
    [['permit', '1', notList.file, notList.hash], /JSON の並びではありません/],
    [['permit', '1', notJson.file, notJson.hash], /JSON の並びではありません/],
    [['permit', '088', file, hash], /作業の名前/],
    [['permit', 'a_b', file, hash], /作業の名前/],
    [['register', other, hash], /指紋と違います/],
  ];
  for (const [words, reason] of cases) {
    expectBlock(repo.typed(words), reason);
    const result = repo.cli(...words);
    assert.strictEqual(result.status, 1, words.join(' '));
    assert.match(result.stderr, reason);
  }
  assert.ok(!fs.existsSync(repo.parts.permitDir()));
});

test('許可 完了条件3: 画面を見ている間に一覧かプログラムを変えると、許可は作られない', (t) => {
  const repo = setUp(t);
  const program = putProgram(repo);
  const words = ['permit', '1', ...repo.list([item(program.command, { files: program.files })])];
  const [script] = program.files;
  assert.strictEqual(repo.typed(words).decision, 'ask');
  repo.put('check.js', SCRIPT + '// 変えた\n');
  assert.match(repo.cli(...words).stderr, /中身が、一覧の指紋と違います: .*check\.js/);
  fs.writeFileSync(script.file, SCRIPT);
  fs.appendFileSync(words[2], ' ');
  assert.match(repo.cli(...words).stderr, /一覧のファイルの中身が、引数の指紋と違います/);
  assert.ok(!fs.existsSync(repo.parts.permitDir()));
});

test('許可 完了条件3: 許可のあとに、渡す先のスクリプトか読むファイルの中身を変えると、確認の画面に戻る', (t) => {
  const repo = setUp(t);
  const program = putProgram(repo);
  repo.permit([item(program.command, { uses: 10, files: program.files })]);
  assert.strictEqual(repo.cloud(program.command), 'allow');
  for (const { file } of program.files) {
    const before = fs.readFileSync(file);
    fs.appendFileSync(file, '\n');
    assert.strictEqual(repo.cloud(program.command), 'ask', file);
    fs.writeFileSync(file, before);
    assert.strictEqual(repo.cloud(program.command), 'allow', file);
  }
  fs.rmSync(program.files[1].file);
  assert.strictEqual(repo.cloud(program.command), 'ask');
});

// ---------------------------------------------------------------
// 完了条件4: 登録
// ---------------------------------------------------------------

const READS = [
  DESCRIBE,
  DESCRIBE + ' --format="value(status.url, status.traffic)"',
  'gcloud run jobs describe sample-job --region asia-southeast1' + PROJECT + ' --format json',
  'gcloud run jobs executions describe sample-job-x1 --region=asia-southeast1' + PROJECT,
  'gcloud run revisions describe sample-service-00001-abc --region=asia-southeast1' + PROJECT,
  'gcloud scheduler jobs describe sample-schedule --location=asia-southeast1' + PROJECT,
  'gcloud builds describe sample-build-1 --region=asia-southeast1' + PROJECT,
  'gcloud logging read' + PROJECT + ' --limit=20 --freshness=1d',
  'gcloud logging read \'resource.type="cloud_run_job" AND severity>=ERROR\' --limit=20' + PROJECT,
];

test('許可 完了条件4: 決めた見るだけの操作は登録でき、登録するまでは確認の画面、登録したあとは何回でも通る', (t) => {
  const repo = setUp(t);
  for (const command of READS) assert.strictEqual(repo.cloud(command), 'ask', command);
  repo.register(READS.map((command) => entry(command)));
  for (const command of [...READS, DESCRIBE]) assert.strictEqual(repo.cloud(command), 'allow', command);
  assert.strictEqual(repo.cloud(DESCRIBE, { tool: 'PowerShell' }), 'ask');
  // 登録があるコマンドでは、許可の回数を使わない。作業を取り消しても、登録は残る。
  repo.permit([item(DESCRIBE)]);
  repo.cloud(DESCRIBE);
  assert.match(repo.cliOk('permits'), /残りの回数: 1/);
  repo.cliOk('revoke', 'work', '1');
  assert.strictEqual(repo.cloud(DESCRIBE), 'allow');
});

test('許可 完了条件4: 変える操作と、結果をプログラムに渡す形は、登録が断られる', (t) => {
  const repo = setUp(t);
  const program = putProgram(repo);
  for (const [one, reason] of [
    [entry(EXECUTE), /登録できるのは、見るだけの操作だけ/], [entry(DEPLOY), /登録できるのは、見るだけの操作だけ/],
    [entry(program.command, { files: program.files }), /登録できません/],
  ]) {
    const words = ['register', ...repo.list([one])];
    expectBlock(repo.typed(words), reason);
    assert.match(repo.cli(...words).stderr, reason);
  }
  assert.ok(!fs.existsSync(repo.parts.permitDir()));
});

// ---------------------------------------------------------------
// 完了条件5: 載せてよいものと、断るもの
// ---------------------------------------------------------------

test('許可 完了条件5: 載せてよいと決めた変える操作は、決めた指定を付けて載せられる', () => {
  const size = ' --memory=512Mi --cpu=1 --quiet --format=json';
  const service = size + ' --min=0 --max=2 --min-instances=0 --max-instances=2 --scaling=auto --no-cpu-throttling --timeout=300s';
  for (const command of [
    DEPLOY + service, DEPLOY.replace('--image=', '--image '),
    'gcloud run services update sample-service --region=asia-southeast1' + PROJECT + service,
    'gcloud run services update-traffic sample-service --region=asia-southeast1 --to-revisions="sample-service-00001-abc=50,sample-service-00002-def=50" -q' + PROJECT,
    'gcloud run jobs update sample-job --region=asia-southeast1 --image=' + APP + DIGEST + size + ' --task-timeout=10m' + PROJECT,
    EXECUTE + ' --task-timeout=10m',
    ...['run', 'pause', 'resume'].map((verb) => 'gcloud scheduler jobs ' + verb + ' sample-schedule --location=asia-southeast1' + PROJECT),
    'gcloud artifacts repositories create sample-repo --location=asia-southeast1 --repository-format=docker' + PROJECT,
  ]) {
    for (const tool of ['Bash', 'PowerShell']) assert.deepStrictEqual(problemsOf(item(command, { tool }), 'permit'), [], command);
  }
});

test('許可 完了条件5: 同時に受ける数、やり直しの回数、タスクの数、並べて動かす数の指定は、どの操作でも載せられない', () => {
  for (const command of [DEPLOY, 'gcloud run services update sample-service' + PROJECT, 'gcloud run jobs update sample-job' + PROJECT, EXECUTE]) {
    for (const flag of ['--concurrency', '--max-retries', '--tasks', '--parallelism']) {
      assert.deepStrictEqual(problemsOf(item(command + ' ' + flag + '=1'), 'permit'), ['この操作に載せてよい指定の一覧にない指定です: ' + flag], command);
    }
  }
});

const UNKNOWN = /一覧にない操作/;
const FORM = /コマンドの形ではありません/;
// 載せられる操作の後ろに、載せられない指定を付けたもの。理由には、その指定の名前が出る。
const withFlags = (command, flags) => flags.map((flag) => [command + ' ' + flag, new RegExp('(?:一覧にない指定です|載せてよい形ではありません): ' + flag.split(/[= ]/)[0])]);
// 決めた種類ごとの、必ず断るコマンドと、理由の形。
const REFUSED = {
  消す: [
    'gcloud run services delete sample-service', 'gcloud run services remove-iam-policy-binding sample-service','gcloud kms keys versions destroy 1',
    'gcloud services disable run.googleapis.com', 'gcloud storage rm gs://a/b', 'gcloud billing projects unlink sample-1',
    'gcloud artifacts repositories set-cleanup-policies sample-repo', 'gcloud artifacts docker images delete a',
  ].map((command) => [command, UNKNOWN]),
  だれでも開ける: [
    ...withFlags(DEPLOY, ['--allow-unauthenticated', '--no-invoker-iam-check', '--public', '--no-iap', '--ingress=all']),
    ...withFlags('gcloud run services update sample-service' + PROJECT, ['--ingress=all', '--no-invoker-iam-check']),
    ['gcloud functions add-invoker-policy-binding f', UNKNOWN],
    ['gcloud storage buckets update gs://a --add-acl-grant=entity=allUsers,role=READER', UNKNOWN],
    ['gcloud storage objects update gs://a/b --predefined-acl=publicRead', UNKNOWN],
  ],
  権限: [
    ...['gcloud services enable run.googleapis.com', 'gcloud run services add-iam-policy-binding sample-service --member=allUsers', 'gcloud projects set-iam-policy sample-1 a.json',
      'gcloud iam service-accounts create a', 'gcloud iam roles list'].map((command) => [command, UNKNOWN]),
    ...withFlags(DEPLOY, ['--service-account=a', '--impersonate-service-account=a', '--member=allUsers']),
  ],
  秘密とログイン: [
    ...['gcloud secrets versions access latest --secret=k', 'gcloud secrets create k', 'gcloud secrets versions add k', 'gcloud auth print-access-token', 'gcloud auth login',
      'gcloud kms decrypt', 'gcloud config set project sample-1', 'gcloud services api-keys get-key-string k', 'gcloud sql users set-password u'].map((command) => [command, UNKNOWN]),
    ...withFlags(DEPLOY, ['--set-secrets=A=b:latest', '--set-env-vars=A=b', '--update-env-vars=A=b', '--access-token-file=a', '--log-http', '--verbosity=debug']),
    ...withFlags(DESCRIBE, ['--access-token-file=a', '--log-http', '--verbosity=debug', '--impersonate-service-account=a']),
  ],
  ファイルを読むか送る: [
    ...['gcloud run services replace a.yaml', 'gcloud builds submit', 'gcloud storage cp a gs://b', 'gcloud storage rsync a gs://b'].map((command) => [command, UNKNOWN]),
    ...withFlags(DEPLOY, ['--flags-file=a', '--env-vars-file=a', '--source=.']),
    ...withFlags('gcloud scheduler jobs run sample-schedule' + PROJECT, ['--message-body-from-file=a']),
    ['gcloud run deploy sample-service --region=asia-southeast1' + PROJECT, /必ず要る指定がありません: --image/],
  ],
  形: [
    'X=1 ' + EXECUTE, 'env ' + EXECUTE, 'C:/sdk/bin/' + EXECUTE, './' + EXECUTE, ' ' + EXECUTE,
    EXECUTE + ' && ls', EXECUTE + '; ls', EXECUTE + ' || ls', EXECUTE + ' & ls', EXECUTE + ' | cat', 'ls | ' + EXECUTE, '(' + EXECUTE + ')',
    EXECUTE + ' > a.txt', EXECUTE + ' 2>&1', EXECUTE + ' < a.txt', EXECUTE + ' $(ls)', EXECUTE + ' `ls`', EXECUTE + ' $X', EXECUTE + ' %X%', EXECUTE + ' ~/a', EXECUTE + ' *',
    EXECUTE + '\nls', EXECUTE + '\n', EXECUTE + '\t--quiet',
    ...['$a', '`a`', '\\', '%a%', 'a & b', 'a | b', '\u2019; ls \u2018', '日本語'].map((text) => "gcloud logging read '" + text + "'" + PROJECT),
    'gcloud logging read "a$b"' + PROJECT, "gcloud logging read 'a" + PROJECT, 'bash -c "' + EXECUTE + '"',
  ].map((command) => [command, FORM]),
  そのほか: [
    ...[':latest', ':v1', '', ':v1' + DIGEST, '@sha256:abc'].map((tag) => ['gcloud run deploy sample-service --image=' + APP + tag + PROJECT, /載せてよい形ではありません: --image/]),
    ...['LATEST=100', 'latest=100', 'sample-service-00001-abc=50,LATEST=50'].map((value) => (
      ['gcloud run services update-traffic sample-service --to-revisions=' + value + PROJECT, /載せてよい形ではありません: --to-revisions/])),
    ['gcloud run services proxy sample-service', UNKNOWN], ['bq ls', FORM], ['gsutil ls', FORM],
    ['gcloud alpha run services describe sample-service', UNKNOWN], ['gcloud beta run jobs execute sample-job' + PROJECT, UNKNOWN],
    ['gcloud' + PROJECT + ' run jobs execute sample-job', UNKNOWN], ['gcloud projects list', UNKNOWN],
    ...withFlags('gcloud run jobs update sample-job' + PROJECT, ['--wait', '--execute-now']),
    ...withFlags(EXECUTE, ['--args=a', '--regio=a', '--no-wait']),
    ...withFlags('gcloud run services update-traffic sample-service' + PROJECT, ['--to-latest', '--to-tags=a=1']),
    ...withFlags('gcloud logging read' + PROJECT, ['--organization=1', '--folder=1', '--billing-account=1', '--bucket=a']),
    ['gcloud run jobs execute sample-job', /必ず要る指定がありません: --project/],
    [EXECUTE + ' --region=asia-northeast1', /同じ指定が2つ/], [EXECUTE + ' --quiet=x', /値を付けられない/],
    [DESCRIBE.replace(' sample-service', ''), /1個だけ/], [DESCRIBE.replace(' sample-service', ' a b'), /1個だけ/], ['gcloud logging read a b' + PROJECT, /1個だけ/],
    [DESCRIBE + ' --format="table[pager](name)"', /載せてよい形ではありません: --format/], [DESCRIBE + ' --format', /載せてよい形ではありません: --format/],
  ],
};

for (const [kind, cases] of Object.entries(REFUSED)) {
  test('許可 完了条件5: 必ず断る例（' + kind + '）は、許可にも登録にも載せられない', () => {
    for (const [command, reason] of cases) {
      assert.match(problemsOf(item(command), 'permit').join('\n'), reason, command);
      assert.match(problemsOf(entry(command), 'register').join('\n'), reason, command);
      assert.notDeepStrictEqual(problemsOf(item(command, { tool: 'PowerShell' }), 'permit'), [], command);
    }
  });
}

test('許可 完了条件5: 断るものが混ざった一覧は、全体が断られ、理由がすべて出て、記録は作られない', (t) => {
  const repo = setUp(t);
  const words = ['permit', '1', ...repo.list([item(EXECUTE), item('gcloud projects delete sample-1'), item(DEPLOY + ' --allow-unauthenticated')])];
  const said = repo.typed(words);
  expectBlock(said, /許可できません/);
  for (const text of [said.reason, repo.cli(...words).stderr]) {
    assert.deepStrictEqual(text.match(/^\d+件目: .*/gm).map((line) => line.split(':')[0]), ['2件目', '3件目'], text);
    assert.match(text, /3件目: .*--allow-unauthenticated/);
  }
  assert.ok(!fs.existsSync(repo.parts.permitDir()));
  assert.strictEqual(repo.cloud(EXECUTE), 'ask');
});

test('許可 完了条件5: 回数、道具、説明の形が違うもの、同じコマンド2件、まだ使える許可と同じコマンドは断られる', (t) => {
  const repo = setUp(t);
  const refused = (kind, items, reason) => {
    const words = [kind, ...(kind === 'permit' ? ['1'] : []), ...repo.list(items)];
    expectBlock(repo.typed(words), reason);
    assert.match(repo.cli(...words).stderr, reason);
  };
  for (const uses of [0, -1, 11, 1.5, '1', null, undefined]) assert.match(problemsOf(item(EXECUTE, { uses }), 'permit').join('\n'), /uses（回数）は、1〜10/, String(uses));
  for (const uses of [1, 10]) assert.deepStrictEqual(problemsOf(item(EXECUTE, { uses }), 'permit'), []);
  for (const tool of ['Monitor', 'bash', undefined]) assert.match(problemsOf(item(EXECUTE, { tool }), 'permit').join('\n'), /tool（道具）/, String(tool));
  for (const note of ['', ' ', 1, undefined, 'a\nb', 'a\u202eb', 'a\u2028b']) assert.match(problemsOf(item(EXECUTE, { note }), 'permit').join('\n'), /note/, String(note));
  assert.match(problemsOf(item(EXECUTE, { other: 1 }), 'permit').join('\n'), /知らない項目/);
  assert.match(problemsOf(item(EXECUTE, { files: [] }), 'permit').join('\n'), /files は/);
  for (const one of [null, 'x', 1, []]) assert.notDeepStrictEqual(problemsOf(one, 'permit'), []);

  refused('permit', [item(EXECUTE, { uses: 0 })], /uses（回数）は/);
  refused('register', [entry(DESCRIBE, { uses: 1 })], /登録には、uses（回数）を書けません/);
  refused('permit', [item(EXECUTE), item(EXECUTE, { uses: 2 })], /2件目: 同じコマンドが、一覧に2件/);
  refused('permit', [], /1件以上/);
  assert.ok(!fs.existsSync(repo.parts.permitDir()));

  repo.permit([item(EXECUTE)]);
  refused('permit', [item(EXECUTE)], /まだ使える許可/);
  repo.permit([item(EXECUTE, { tool: 'PowerShell' })]); // 道具が違えば、別のもの
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
  repo.permit([item(EXECUTE)]); // 使い切ったあとは、別の許可として足せる
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
  repo.register([entry(DESCRIBE)]);
  refused('register', [entry(DESCRIBE)], /まだ使える許可か登録/);
});

test('許可 完了条件5: 結果を渡すプログラムは、決めた形で、中身に使えない言葉がないものだけを載せられる', (t) => {
  const repo = setUp(t);
  const good = putProgram(repo);
  assert.deepStrictEqual(problemsOf(item(good.command, { files: good.files }), 'permit'), []);
  const [script, data] = good.files;
  const refuse = (command, files, reason) => assert.match(problemsOf(item(command, { files }), 'permit').join('\n'), reason, command);
  refuse(good.command, undefined, /files に/);
  refuse(good.command, [script.file, data.file], /files に/);
  refuse(good.command, [script], /files の一覧にない引数です: .*wanted\.json/);
  refuse(good.command + ' ' + slash(repo.root) + '/other.json', good.files, /files の一覧にない引数です: .*other\.json/);
  refuse(good.command, [script, { ...data, hash: 'b'.repeat(64) }], /中身が、一覧の指紋と違います/);
  refuse(good.command, [...good.files, { file: slash(repo.root) + '/none.json', hash: data.hash }], /読めません: .*none\.json/);
  refuse(DESCRIBE + ' | node check.js', [{ file: 'check.js', hash: script.hash }], /絶対パス/);
  refuse(DESCRIBE + ' | node ' + data.file, [data], /スクリプト（\.js か \.cjs）/);
  for (const flag of ['-e', '--require=x', '-']) refuse(good.command.replace('| node ', '| node ' + flag + ' '), good.files, /node の指定は使えません/);
  refuse(EXECUTE + ' | node ' + script.file, [script], /見るだけの操作だけ/);
  for (const command of [good.command + ' | node ' + script.file, good.command + ' && ls', good.command + ' > a.txt', good.command.replace('| node', '|| node'), good.command.replace('node', '/usr/bin/node')]) {
    refuse(command, good.files, FORM);
  }

  for (const line of [
    'require("./wanted.json");', 'require("child_process");', 'require("http");', 'const name = "fs"; require(name);', 'import("fs");', 'import fs from "fs";',
    'fetch("http://example");', 'new WebSocket("ws://example");', 'eval("1");', 'new Function("1");', '\\u0065val("1");',
    'fs.writeFileSync("a", "b");', 'fs.appendFile("a", "b", () => {});', 'fs.createWriteStream("a");', 'fs.rmSync("a");', 'fs.unlinkSync("a");', 'fs.renameSync("a", "b");',
    'fs.copyFileSync("a", "b");', 'fs.mkdirSync("a");', 'fs.truncateSync("a");', 'fs.openSync("a", "w");', 'fs.write(1, "a", () => {});', 'fs.promises.writeFile("a", "b");',
    'new fs.WriteStream("a");', 'new fs.FileWriteStream("a");', 'new fs.Utf8Stream({ dest: "a" });', 'process.report.writeReport("a");', 'process.execve("a");',
  ]) {
    const bad = putProgram(repo, SCRIPT + line + '\n');
    refuse(bad.command, bad.files, /使えない言葉があります/);
  }
});

// 同じコマンドを、許可と登録の両方で確かめた結果。変える操作は登録できないので、登録では、その理由を除いて見る。
const bothProblems = (command, tool) => [
  problemsOf(item(command, { tool }), 'permit'),
  problemsOf(entry(command, { tool }), 'register').filter((text) => !text.startsWith('登録できるのは、')),
];
const LOGS = 'gcloud logging read' + PROJECT + ' ';
const TRAFFIC = 'gcloud run services update-traffic sample-service' + PROJECT + ' --to-revisions=';

test('許可 完了条件5: PowerShell では、書いた語と渡る語が変わりうる形は、許可も登録もできず、Bash の判定は変わらない', () => {
  // 後ろの真偽は、Bash で載せられるか。
  const cases = [
    [DESCRIBE + " --format 'json'--allow-unauthenticated", true], [DESCRIBE + ' --format "json"--log-http', true], [LOGS + "'x'--log-http", true],
    [DESCRIBE + " --format='json'--log-http", true], [DESCRIBE + " --format=json'x'", true], [DESCRIBE + " --form'at'=json", true],
    [DESCRIBE + ' --format json,--log-http', true], [TRAFFIC + 'a=1,b=2', true], [LOGS + "'a','b'", true],
    [LOGS + "'a''b'", true], [LOGS + '"a""b"', true], [LOGS + '\'a\'"b"', true], [LOGS + "''", true], [LOGS + '""', true], [DESCRIBE + " --format=''", false],
    [READS[8], true], [DESCRIBE + " --format='a\"b'", true], [DESCRIBE + ' --format=\'json" --other "x\'', true],
    [LOGS + '@sha256:aa', true], [LOGS + '--freshness 1d', true], [LOGS + '1e5', true], [LOGS + '0x10', true], [LOGS + '--limit 020', true], [LOGS + '.5', true], [LOGS + '+5', true],
    [DESCRIBE + ' -a.b', false], [DESCRIBE + ' -v:1', false],
  ];
  for (const [command, isBashOk] of cases) {
    for (const problems of bothProblems(command, 'PowerShell')) assert.match(problems.join('\n'), /PowerShell で載せてよい語の形ではありません/, command);
    for (const problems of bothProblems(command, 'Bash')) assert.strictEqual(problems.length === 0, isBashOk, command + '\n' + problems.join('\n'));
  }
  // 値を囲むだけの引用符と、ふつうの書き方は、どちらの道具でも使える。
  for (const command of [
    TRAFFIC + "'sample-service-00001-abc=50,sample-service-00002-def=50'", DESCRIBE + " --format='value(a, b)'", READS[1], DESCRIBE + ' --format json', DESCRIBE + " --format 'json'",
    LOGS + "'severity >= ERROR'", LOGS + "'severity >= ERROR' --limit 20 --freshness=1d", LOGS + "--freshness '1d'", LOGS + '"a\'b"', DEPLOY + ' -q',
  ]) {
    for (const tool of ['Bash', 'PowerShell']) assert.deepStrictEqual(bothProblems(command, tool), [[], []], tool + ': ' + command);
  }
});

test('許可 完了条件5: PowerShell では、空白のない値の中の < と > を断り、Bash の判定は変わらない', () => {
  for (const command of [LOGS + "'severity>=ERROR'", LOGS + '"a<b"', DESCRIBE + " --format='a>b'", DESCRIBE + " --format 'a>b'"]) {
    for (const problems of bothProblems(command, 'PowerShell')) assert.match(problems.join('\n'), /空白を入れてください.*'severity >= ERROR'/, command);
    assert.deepStrictEqual(bothProblems(command, 'Bash'), [[], []], command);
  }
});

test('許可 完了条件5: gcloud.cmd と gcloud.ps1 は、どちらの道具でも、許可も登録もできない', () => {
  for (const name of ['gcloud.cmd', 'gcloud.ps1']) {
    for (const command of [DESCRIBE, DEPLOY, LOGS + "'severity >= ERROR'"]) {
      for (const tool of ['Bash', 'PowerShell']) {
        for (const problems of bothProblems(name + command.slice('gcloud'.length), tool)) assert.match(problems.join('\n'), FORM, tool + ': ' + name);
      }
    }
  }
});

test('許可 完了条件5: PowerShell の語の決まりは、結果を渡す node の側の語にも当たる', (t) => {
  const { command, files } = putProgram(setUp(t));
  const problems = (text) => problemsOf(item(text, { tool: 'PowerShell', files }), 'permit').join('\n');
  const [script, data] = files.map(({ file }) => file);
  assert.strictEqual(problems(command), '');
  assert.strictEqual(problems(command.replace(data, "'" + data + "'")), '');
  for (const text of [command.replace(script, "'" + script + "'--eval"), command.replace(' ' + data, ',' + data), command + " ''", command + ' @sha256:a', command + ' "a""b"']) {
    assert.match(problems(text), /PowerShell で載せてよい語の形ではありません/, text);
  }
});

test('許可 完了条件5: 記録に直接入れても、載せられないものは、照らし合わせのときに確認の画面になる', (t) => {
  const repo = setUp(t);
  const bad = putProgram(repo, SCRIPT + 'eval("1");\n');
  const permits = [item('gcloud projects delete sample-1'), item(DEPLOY + ' --allow-unauthenticated'), item(DEPLOY, { uses: 11 }), item(EXECUTE + ' && ls'), item(bad.command, { files: bad.files })];
  repo.direct('permit', permits);
  repo.direct('register', [entry(EXECUTE), entry('gcloud secrets versions access latest --secret=k')]);
  for (const command of [...permits.map((one) => one.command), EXECUTE, 'gcloud secrets versions access latest --secret=k']) {
    assert.strictEqual(repo.cloud(command), 'ask', command);
  }
  // 同じ入れ方でも、載せてよいものなら通る（入れ方の誤りで、確認の画面になっているのではないこと）。
  repo.direct('permit', [item(EXECUTE)]);
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
});

// ---------------------------------------------------------------
// 完了条件6: 役
// ---------------------------------------------------------------

test('許可 完了条件6: 役は、許可や登録があっても使えず、作ることも、見ることも、取り消すこともできない', (t) => {
  const repo = setUp(t);
  repo.permit([item(EXECUTE, { uses: 2 })]);
  repo.register([entry(DESCRIBE)]);
  const list = repo.list([item(DEPLOY)]);
  for (const type of ['executor', 'guard-editor', 'verifier', 'security-reviewer', 'breaker']) {
    const { agent } = repo.agent(type);
    for (const command of [EXECUTE, DESCRIBE]) assert.strictEqual(repo.cloud(command, { agent }), 'block', command);
    for (const words of [['permit', '1', ...list], ['register', ...list], ['permits'], ['revoke', 'all']]) expectBlock(repo.typed(words, { agent }), /相談役だけ/);
  }
  assert.match(repo.cliOk('permits'), /残りの回数: 2/); // 役の操作では、回数も減らない
});

test('許可 完了条件6: 許可の部品を直接動かす形は、役でも相談役でも止まり、動かさずに扱う操作は通る', (t) => {
  const repo = setUp(t);
  for (const options of [{}, repo.agent('executor')]) {
    for (const command of [
      "node -e \"require('./.claude/hooks/loop-permit.js').addPermit('permit', [], '1')\"", 'node .claude/hooks/loop-permit.js', 'cp .claude/hooks/loop-permit.js other.js',
    ]) expectBlock(repo.bash(command, { ...options, cwd: repo.main }), /スクリプト/);
    for (const command of ['cat .claude/hooks/loop-permit.js', 'node --check .claude/hooks/loop-permit.js']) {
      assert.strictEqual(repo.bash(command, { ...options, cwd: repo.main }).decision, 'pass', command);
    }
    expectBlock(repo.gate('Write', { file_path: path.join(repo.parts.permitDir(), 'index.txt') }, options), /agent-loop/);
  }
});

test('許可 完了条件6: 部品の拡張子を省いた形も、役でも相談役でも止まり、試験のファイルと、似た名前の枝は止まらない', (t) => {
  const repo = setUp(t);
  const hooks = path.join(repo.main, '.claude', 'hooks');
  const parts = ['cli', 'ci', 'store', 'diff', 'snapshot', 'gate', 'finish', 'permit'].map((name) => 'loop-' + name);
  for (const options of [{}, repo.agent('executor')]) {
    const stops = (command, cwd = repo.main) => expectBlock(repo.bash(command, { ...options, cwd }), /スクリプト/);
    for (const part of parts) {
      stops('node .claude/hooks/' + part + ' 1');
      stops('node -e "require(\'./.claude/hooks/' + part + '\')"');
    }
    stops("node -e \"require('./.claude/hooks/loop-permit').addPermit('permit', [], '1')\"");
    stops('node .claude/hooks/loop-cli permit 1 list.json ' + 'a'.repeat(64));
    stops('node -r ./.claude/hooks/loop-store -e "1"');
    stops('cd .claude/hooks && node loop-cli permits');
    stops('node loop-cli permits', hooks);
    stops('node ./loop-cli permits', hooks);
    expectBlock(repo.gate('PowerShell', { command: 'node .claude\\hooks\\loop-cli permits' }, { ...options, cwd: repo.main }), /スクリプト/);
    for (const command of [
      'node --test .claude/hooks/tests/loop-permit.test.js', 'node --test .claude/hooks/tests/loop-gate.test.js .claude/hooks/tests/loop-ci.test.js',
      'git switch -c chore/83-agent-loop', 'git switch -c chore/90-loop-gate', 'git switch -c fix/loop-gate',
      'git add .claude/hooks/loop-permit.js .claude/hooks/tests/loop-permit.test.js', "git commit -m 'loop-permit を直す'",
      'git log --oneline -- .claude/hooks/loop-gate', 'cat .claude/hooks/loop-gate',
    ]) assert.strictEqual(repo.bash(command, { ...options, cwd: repo.main }).decision, 'pass', command);
  }
});

// ---------------------------------------------------------------
// 完了条件7・8:壊れた記録と、ほかの守りへの影響
// ---------------------------------------------------------------

// 役の書き込みと、外に出す操作の判定。許可の記録があってもなくても、変わらないはずのもの。
function otherDecisions(repo, writers) {
  return [
    ...writers.flatMap((agent) => [repo.gate('Write', { file_path: path.join(repo.work, 'src/x.txt') }, agent), repo.bash("git commit -m 'x'", agent)]),
    repo.bash('git push origin ' + BRANCH), repo.bash('git push other ' + BRANCH), repo.bash('gh pr create --head ' + BRANCH + ' --fill'),
    repo.bash('git push origin main', { cwd: repo.main }),
  ];
}

test('許可 完了条件7: 許可の記録か部品が壊れていると確認の画面になり、役の書き込みとプッシュの判定は変わらない', (t) => {
  const repo = setUp(t);
  repo.start();
  repo.commit();
  const writers = [repo.entered('executor'), repo.agent('executor')];
  const before = otherDecisions(repo, writers);
  assert.deepStrictEqual(before.slice(0, 4).map(({ decision }) => decision), ['pass', 'pass', 'block', 'block']);

  const dir = repo.parts.permitDir();
  const record = () => path.join(dir, 'permit', fs.readdirSync(path.join(dir, 'permit'))[0]);
  const part = path.join(repo.main, '.claude', 'hooks', 'loop-permit.js');
  const breaks = {
    記録が途中で切れている: () => fs.truncateSync(record(), 20),
    一覧の終わりが切れている: () => fs.appendFileSync(path.join(dir, 'index.txt'), 'abc'),
    一覧がない: () => fs.rmSync(path.join(dir, 'index.txt')),
    記録が消えた: () => fs.rmSync(record()),
    記録が_JSON_でない: () => repo.store.addRecord(dir, 'permit/' + repo.store.randomName() + '.json', 'x'),
    記録の形が違う: () => repo.store.addRecord(dir, 'permit/' + repo.store.randomName() + '.json', {}),
    部品を読み込めない: () => fs.writeFileSync(part, '('),
    部品がない: () => fs.rmSync(part),
  };
  for (const [name, breakIt] of Object.entries(breaks)) {
    if (fs.existsSync(dir)) repo.cliOk('revoke', 'all');
    repo.permit([item(EXECUTE, { uses: 5 })]);
    assert.strictEqual(repo.cloud(EXECUTE), 'allow', name);
    const source = fs.readFileSync(part);
    breakIt();
    assert.strictEqual(repo.cloud(EXECUTE), 'ask', name);
    assert.strictEqual(repo.cloud('gcloud projects list'), 'allow', name);
    assert.deepStrictEqual(otherDecisions(repo, writers), before, name);
    repo.cliOk('status');
    fs.writeFileSync(part, source);
  }
});

test('許可 完了条件8: 依頼票が0件で、許可の記録だけがあるとき、役の書き込みとプッシュの判定は変わらない', (t) => {
  const repo = setUp(t);
  const writers = [repo.agent('executor')];
  const before = otherDecisions(repo, writers);
  repo.permit([item(EXECUTE)]);
  repo.register([entry(DESCRIBE)]);
  assert.deepStrictEqual(fs.readdirSync(repo.storeDir), ['permits']);
  assert.deepStrictEqual(repo.store.loadShared(), []);
  assert.deepStrictEqual(otherDecisions(repo, writers), before);
  repo.cliOk('revoke', 'all');
  assert.deepStrictEqual(otherDecisions(repo, writers), before);
  // 許可の記録があるところからでも、作業を始められる。
  repo.start();
  repo.cliOk('status');
});

test('許可 完了条件8: 壊す役の前後の比べは、使った印が増えても食い違わず、許可が足されるか、印が消えるか変わると食い違う', (t) => {
  const repo = setUp(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  repo.permit([item(EXECUTE, { uses: 10 })]);
  repo.register([entry(DESCRIBE)]);
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
  // 壊す役が動いている間に change を行い、見つかった食い違いを返す。
  const mismatchOf = (change) => {
    const breaker = repo.entered('breaker');
    change();
    assert.strictEqual(breaker.finish(report({ 回: 1, 失敗したテスト: 0, 重大な欠陥: 'なし' })).decision, 'pass');
    return repo.state().ofKind('reports').filter((r) => r.data.role === 'breaker').pop().data.mismatch;
  };
  assert.deepStrictEqual(mismatchOf(() => {}), []);
  assert.deepStrictEqual(mismatchOf(() => assert.strictEqual(repo.cloud(EXECUTE), 'allow')), []);

  const uses = path.join(repo.parts.permitDir(), 'uses');
  const [mark] = fs.readdirSync(uses);
  const registered = fs.readdirSync(path.join(repo.parts.permitDir(), 'register'))[0].replace('.json', '-1-1');
  const put = (name, text = '') => fs.writeFileSync(path.join(uses, name), text);
  const cases = [
    ['許可を足した', () => repo.direct('permit', [item(DEPLOY)]), /now\/permit\//],
    ['登録を足した', () => repo.direct('register', [entry(READS[7])]), /now\/register\//],
    ['一覧に載せずに、許可のファイルを足した', () => fs.writeFileSync(path.join(uses, '..', 'permit', 'x.json'), '{}'), /now\/permit\/x\.json/],
    ['ない許可の印を足した', () => put('0'.repeat(16) + '-1-1'), /now\/uses\/0/],
    ['登録の印を足した', () => put(registered), /now\/uses\//],
    ['印の名前の形が違う', () => put(mark.replace(/\d+$/, '11')), /now\/uses\//],
    ['中身のある印を足した', () => put(mark.replace(/\d+$/, '9'), 'x'), /now\/uses\//],
    ['印を変えた', () => put(mark, 'x'), /now\/uses\//],
    ['印を消した', () => fs.rmSync(path.join(uses, mark)), /now\/uses\//],
    ['取り消した', () => repo.cliOk('revoke', 'work', '1'), /now\/revokes\//],
    ['すべて取り消した', () => repo.cliOk('revoke', 'all'), /now\/index\.txt/],
  ];
  for (const [name, change, wanted] of cases) {
    const found = mismatchOf(change);
    assert.match(found.join('\n'), wanted, name);
    assert.ok(found.every((text) => text.startsWith('許可の記録が変わった: ')), name + '\n' + found.join('\n'));
    repo.cliOk('accept', '1', 'breaker');
  }
});

// ---------------------------------------------------------------
// 完了条件9: 見ることと、取り消すこと
// ---------------------------------------------------------------

test('許可 完了条件9: 中身、残りの回数、期限を見られて、作業の名前ごと、登録1件ごと、全部、の3つで取り消せる', (t) => {
  const repo = setUp(t);
  assert.match(repo.cliOk('permits'), /許可も登録もありません/);
  assert.match(repo.permit([item(EXECUTE, { uses: 3 })]), new RegExp(EXECUTE)); // 書いた一覧の全文が出る
  repo.permit([item(DEPLOY)], 'deploy-1');
  repo.register([entry(DESCRIBE), entry(READS[5])]);
  assert.strictEqual(repo.cloud(EXECUTE), 'allow');
  const shown = repo.cliOk('permits');
  assert.match(shown, /作業: 1 {2}残りの回数: 2 {2}期限: .*\n {2}\[Bash\] 3回まで: gcloud run jobs execute/);
  for (const command of [EXECUTE, DEPLOY, DESCRIBE, READS[5]]) assert.ok(shown.includes(command), command);

  const [first] = [...shown.matchAll(/登録の番号: ([0-9a-f]{16}-\d+)/g)].map((found) => found[1]);
  repo.cliOk('revoke', 'item', first);
  assert.ok(!repo.cliOk('permits').includes(DESCRIBE));
  assert.deepStrictEqual([DESCRIBE, READS[5]].map((command) => repo.cloud(command)), ['ask', 'allow']);
  repo.cliOk('revoke', 'work', '1');
  assert.ok(!repo.cliOk('permits').includes(EXECUTE));
  assert.deepStrictEqual([EXECUTE, DEPLOY].map((command) => repo.cloud(command)), ['ask', 'allow']);
  // 取り消したあとに、同じ名前と同じコマンドで取り直せる。
  repo.permit([item(EXECUTE)]);
  repo.register([entry(DESCRIBE)]);
  assert.deepStrictEqual([EXECUTE, DESCRIBE].map((command) => repo.cloud(command)), ['allow', 'allow']);
  for (const words of [['revoke'], ['revoke', 'work'], ['revoke', 'work', 'none'], ['revoke', 'item', 'none'], ['revoke', 'x', '1']]) assert.strictEqual(repo.cli(...words).status, 1, words.join(' '));
  repo.cliOk('revoke', 'all');
  assert.match(repo.cliOk('permits'), /許可も登録もありません/);
  for (const command of [EXECUTE, DEPLOY, DESCRIBE, READS[5]]) assert.strictEqual(repo.cloud(command), 'ask', command);
});

test('許可 完了条件9: 記録が壊れていると、見る操作と作る操作は止まり、全部の取り消しのあとは、新しい許可を作れる', (t) => {
  const repo = setUp(t);
  repo.permit([item(EXECUTE)]);
  fs.appendFileSync(path.join(repo.parts.permitDir(), 'index.txt'), 'abc');
  assert.match(repo.cli('permits').stderr, /許可の記録がなくなったか、壊れています/);
  const words = ['permit', '1', ...repo.list([item(DEPLOY)])];
  expectBlock(repo.typed(words), /revoke all/);
  assert.match(repo.cli(...words).stderr, /revoke all/);
  repo.cliOk('revoke', 'all');
  repo.cliOk(...words);
  assert.deepStrictEqual([EXECUTE, DEPLOY].map((command) => repo.cloud(command)), ['ask', 'allow']);
});

test('許可: 記録を作り直す（repair）と、その作業の許可か、すべての許可と登録が消える', (t) => {
  const repo = setUp(t);
  repo.start();
  repo.permit([item(EXECUTE, { uses: 5 })]);
  repo.register([entry(DESCRIBE)]);
  fs.appendFileSync(path.join(repo.storeDir, '1', 'index.txt'), 'abc');
  repo.cliOk('repair', '1');
  assert.deepStrictEqual([EXECUTE, DESCRIBE].map((command) => repo.cloud(command)), ['ask', 'allow']);
  repo.permit([item(EXECUTE, { uses: 5 })]);
  fs.appendFileSync(path.join(repo.storeDir, 'index.txt'), 'abc');
  repo.cliOk('repair', 'shared');
  assert.deepStrictEqual([EXECUTE, DESCRIBE].map((command) => repo.cloud(command)), ['ask', 'ask']);
});
