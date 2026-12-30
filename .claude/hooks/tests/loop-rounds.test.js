// 回数の上限、依頼票の扱い、登録の確かめの試験（Issue の完了条件 2、3、15）。
// 存在理由: 合格にならなかった回数が、どの道でも0に戻らないことと、続けるには責任者の確認の画面が要ることを確かめるため。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { BRANCH, makeRepo, report, passReport, expectBlock } = require('./loop-repo.js');

// 回数を上限（3回）まで進める。直し、GitHub の CI の失敗、判断が必要を1回ずつ混ぜる。
function reachLimit(repo) {
  repo.putReport('verifier', { verdict: '直し' });
  repo.commit();
  repo.putReport('verifier', { verdict: '合格' });
  repo.setPull(repo.facts().commit, [{ name: 'build', status: 'COMPLETED', conclusion: 'FAILURE' }]);
  repo.cliOk('github', '1', '7');
  repo.putReport('verifier', { verdict: '判断が必要' });
}

test('完了条件2: 直し・判断が必要・GitHub の CI の失敗で3回になると、作る役の書き込みとコミットが止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  const maker = repo.entered('executor');
  const edit = { file_path: path.join(repo.work, 'src/main/java/App.java') };
  assert.strictEqual(repo.gate('Edit', edit, maker).decision, 'pass');
  assert.strictEqual(repo.bash("git commit -m 'x'", maker).decision, 'pass');

  reachLimit(repo);
  assert.strictEqual(repo.state().failures, 3);
  expectBlock(repo.gate('Edit', edit, maker), /上限/);
  expectBlock(repo.gate('Write', edit, maker), /上限/);
  expectBlock(repo.bash("git commit -m 'x'", maker), /上限/);
  expectBlock(repo.bash('./mvnw test', maker), /上限/);
  assert.strictEqual(repo.bash('git status', maker).decision, 'pass');
  expectBlock(repo.agent('executor').enter(), /上限/);
});

test('完了条件2: 上限のあと、依頼票を読まない作る役と、別のフォルダから作業フォルダを指した操作も止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  reachLimit(repo);
  const { agent } = repo.agent('executor');
  expectBlock(repo.gate('Write', { file_path: path.join(repo.work, 'src/New.java') }, { agent }), /依頼票/);
  expectBlock(repo.bash("git commit -m 'x'", { agent }), /依頼票/);
  const folder = repo.work.replace(/\\/g, '/');
  for (const command of ["git -C '" + folder + "' commit -m 'x'", "cd '" + folder + "' && git add src", "cp notes.txt '" + folder + "/src/x.txt'"]) {
    expectBlock(repo.bash(command, { agent, cwd: repo.main }), /依頼票/);
  }
});

test('完了条件2: start のやり直しでも回数が残り、同じコミットの CI の失敗は1回に数える', (t) => {
  const repo = makeRepo(t);
  const ticket = repo.writeTicket();
  repo.cliOk('start', ticket);
  const commit = repo.commit();
  repo.putReport('verifier', { verdict: '合格' });
  repo.setPull(commit, [{ name: 'build', status: 'COMPLETED', conclusion: 'FAILURE' }]);
  repo.cliOk('github', '1', '7');
  repo.cliOk('github', '1', '7');
  assert.strictEqual(repo.state().failures, 1);
  repo.cliOk('start', ticket);
  assert.strictEqual(repo.state().failures, 1);
  assert.strictEqual(repo.state().round, 2);
});

test('完了条件2: 終わっていない GitHub の CI と、合格していないコミットの結果は、記録しない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const commit = repo.commit();
  repo.setPull(commit, [{ name: 'build', status: 'COMPLETED', conclusion: 'FAILURE' }]);
  assert.strictEqual(repo.cli('github', '1', '7').status, 1);
  repo.putReport('verifier', { verdict: '合格' });
  repo.setPull(commit, [{ name: 'build', status: 'IN_PROGRESS', conclusion: null }, { name: 'lint', status: 'COMPLETED', conclusion: 'FAILURE' }]);
  assert.match(repo.cliOk('github', '1', '7'), /まだ終わっていません/);
  assert.strictEqual(repo.state().failures, 0);
});

test('完了条件2: 途中でやめた GitHub の CI は、失敗と一緒なら失敗、失敗がなければ終わっていないとする', (t) => {
  const repo = makeRepo(t);
  repo.start();
  const commit = repo.commit();
  repo.putReport('verifier', { verdict: '合格' });
  const check = (name, conclusion) => ({ name, status: 'COMPLETED', conclusion });
  const running = { name: 'slow', status: 'IN_PROGRESS', conclusion: null };
  const read = (checks) => {
    repo.setPull(commit, checks);
    return repo.cliOk('github', '1', '7');
  };
  for (const stopped of ['CANCELLED', 'STALE']) {
    // 動いている途中のものがあれば、失敗があっても記録しない。
    assert.match(read([check('build', 'FAILURE'), check('lint', stopped), running]), /まだ終わっていません/);
    assert.match(read([check('build', 'SUCCESS'), check('lint', stopped), running]), /まだ終わっていません/);
    // 失敗がなく、途中でやめたものがある。
    assert.match(read([check('build', 'SUCCESS'), check('lint', stopped)]), /まだ終わっていません/);
  }
  assert.strictEqual(repo.state().ofKind('github').length, 0);
  assert.strictEqual(repo.state().failures, 0);
  // 途中のものがなく、失敗がある。
  for (const stopped of ['CANCELLED', 'STALE']) {
    assert.match(read([check('build', 'FAILURE'), check('lint', stopped)]), /失敗しました/);
    const { data } = repo.state().ofKind('github').pop();
    assert.strictEqual(data.result, 'failure');
    assert.deepStrictEqual(data.failed, ['build']);
  }
  assert.strictEqual(repo.state().failures, 1); // 同じコミットなので、1回
});

test('完了条件2: 上限に達したあとは検証役の合格も受け付けず、extend のあとは続けられる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  const verifier = repo.entered('verifier');
  for (let n = 0; n < 3; n++) repo.putReport('verifier', { verdict: '直し' });
  expectBlock(verifier.finish(passReport()), /上限/);
  repo.cliOk('extend', '1');
  assert.strictEqual(repo.state().limit, 4);
  assert.strictEqual(repo.agent('executor').enter().decision, 'pass');
});

test('完了条件2: extend は、相談役では確認の画面、役では止まる', (t) => {
  const repo = makeRepo(t);
  const command = 'node .claude/hooks/loop-cli.js extend 1';
  const asked = repo.bash(command, { cwd: repo.main });
  assert.strictEqual(asked.decision, 'ask');
  assert.match(asked.reason, /#1 .*上限を1つ延ばし/);
  expectBlock(repo.bash(command, { ...repo.agent('executor'), cwd: repo.main }), /相談役だけ/);
});

test('完了条件2: 使えない報告と、作る役が途中で止めたことは、回数に数えない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putReport('verifier', { usable: false });
  const maker = repo.entered('executor');
  assert.strictEqual(maker.finish(report({ 回: 1, 結果: '途中で止めた', 重大な欠陥: 'なし' })).decision, 'pass');
  assert.strictEqual(repo.state().failures, 0);
});

test('完了条件3: change は前の合格を使えなくし、回数を引き継ぐ。枝と番号は変えられない', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putGoodResults();
  repo.putReport('verifier', { verdict: '直し' });
  repo.putReport('verifier', { verdict: '合格' });
  const push = () => repo.bash('git push origin ' + BRANCH);
  assert.strictEqual(push().decision, 'pass');
  assert.strictEqual(repo.cli('change', '1', repo.writeTicket({ issue: 2 })).status, 1);
  repo.cliOk('change', '1', repo.writeTicket({ conditions: ['1. 別のこと'] }));
  expectBlock(push(), /合格の記録がない/);
  assert.strictEqual(repo.state().failures, 1);
});

test('完了条件3: 同じ枝で別の番号の start と、別の中身の start は止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  assert.match(repo.cli('start', repo.writeTicket({ issue: 2 })).stderr, /#1 の記録があります/);
  assert.match(repo.cli('start', repo.writeTicket({ conditions: ['別'] })).stderr, /change/);
});

test('完了条件3: 欠けた項目のある依頼票では始められない', (t) => {
  const repo = makeRepo(t);
  for (const changes of [{ conditions: [] }, { files: ['../x'] }, { securityItems: undefined }, { maker: 'verifier' }, { target: 'main' }]) {
    const result = repo.cli('start', repo.writeTicket(changes));
    assert.strictEqual(result.status, 1, JSON.stringify(changes));
    assert.match(result.stderr, /依頼票に、欠けているか形の違う項目/);
  }
  assert.ok(!fs.existsSync(repo.storeDir));
});

test('完了条件3: 確認の画面が出る操作と、出ない操作', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  repo.putReport('security', { serious: true }); // accept の serious は、待っている報告があるときだけ画面が出る
  const cli = (rest) => repo.bash('node .claude/hooks/loop-cli.js ' + rest, { cwd: repo.main });
  for (const rest of ['change 1 C:/x/ticket.json', 'accept 1 security', 'accept 1 breaker', 'repair 1', 'repair shared', 'close 1 7', 'search-program C:/x/search.js C:/x/words.txt']) {
    const { decision, reason } = cli(rest);
    assert.strictEqual(decision, 'ask', rest);
    assert.match(reason, /許します/);
  }
  // 許可の効く範囲の説明。壊す役の食い違いだけは、今のコミットに限らない。
  for (const what of ['security', 'serious', 'search']) assert.match(cli('accept 1 ' + what).reason, /今のコミットと今の依頼の内容だけです/);
  assert.match(cli('accept 1 breaker').reason, /これまでに見つかった食い違いのすべてです（今のコミットのものに限りません/);
  for (const rest of ['start C:/x/ticket.json', 'sync 1', 'status', 'ci 1', 'github 1 7']) assert.strictEqual(cli(rest).decision, 'pass', rest);
});

test('重大な欠陥の許可: 確認の画面に、どの役の何回目の報告かが出て、待っている報告がなければ止まる', (t) => {
  const repo = makeRepo(t);
  repo.start();
  repo.commit();
  const accept = () => repo.bash('node .claude/hooks/loop-cli.js accept 1 serious', { cwd: repo.main });
  repo.putReport('security');
  expectBlock(accept(), /許可を待っている「重大な欠陥」の報告がありません/);

  repo.putReport('security', { serious: true });
  const first = accept();
  assert.strictEqual(first.decision, 'ask');
  assert.match(first.reason, /セキュリティ確認役（1回目）が報告した「重大な欠陥」を、直さずに通すこと/);
  assert.doesNotMatch(first.reason, /壊す役|検証役/);

  repo.putReport('verifier', { verdict: '直し' }); // ここから2回目
  repo.putReport('breaker', { serious: true });
  assert.match(accept().reason, /セキュリティ確認役（1回目）、壊す役（2回目）が報告した/);

  // 許可したものと、前のコミットのものは、もう出ない。
  repo.cliOk('accept', '1', 'serious');
  expectBlock(accept(), /報告がありません/);
  repo.putReport('verifier', { serious: true, verdict: '直し' });
  assert.match(accept().reason, /で、検証役（2回目）が報告した/);
  repo.commit();
  expectBlock(accept(), /報告がありません/);
});

test('登録の確かめ: 8つの道具のどれか、止め方、時間の上限が1つでも欠けると始められず、何が足りないかが出る', (t) => {
  const repo = makeRepo(t);
  const settings = path.join(repo.main, '.claude', 'settings.json');
  const { hooks } = JSON.parse(fs.readFileSync(settings, 'utf8'));
  const [gate] = hooks.PreToolUse;
  const [end] = hooks.SubagentStop;
  // 登録の1つを変えた設定。undefined にした項目は、書かれない。
  const changed = (event, group, groupChange, hookChange) => (
    { hooks: { ...hooks, [event]: [{ ...group, ...groupChange, hooks: [{ ...group.hooks[0], ...hookChange }] }] } });
  const tools = ['Read', 'Edit', 'Write', 'MultiEdit', 'NotebookEdit', 'Bash', 'PowerShell', 'Monitor'];
  const wrongHooks = [{ onFailure: undefined }, { onFailure: 'allow' }, { timeout: undefined }, { timeout: 60 }];
  const variants = [
    ...tools.map((tool) => [changed('PreToolUse', gate, { matcher: tools.filter((one) => one !== tool).join('|') }, {}), [tool]]),
    ...wrongHooks.map((change) => [changed('PreToolUse', gate, {}, change), tools]),
    ...wrongHooks.map((change) => [changed('SubagentStop', end, {}, change), []]),
  ];
  const ticket = repo.writeTicket();
  for (const [variant, lacking] of variants) {
    fs.writeFileSync(settings, JSON.stringify(variant));
    const said = repo.cliOk('status');
    assert.match(said, /登録: 足りない.*onFailure: "block" と timeout: 600 が要る/);
    assert.deepStrictEqual([...said.matchAll(/PreToolUse の (\w+)/g)].map((found) => found[1]), lacking);
    assert.strictEqual(said.includes('loop-finish.js（SubagentStop）'), lacking.length === 0);
    assert.match(repo.cli('start', ticket).stderr, /まだ設定につながれていません/);
  }
  assert.ok(!fs.existsSync(repo.storeDir));

  // 道具ごとに分けて登録した形と、すべての道具に掛ける形は、足りている。
  for (const PreToolUse of [tools.map((matcher) => ({ ...gate, matcher })), [{ ...gate, matcher: '*' }]]) {
    fs.writeFileSync(settings, JSON.stringify({ hooks: { ...hooks, PreToolUse } }));
    assert.match(repo.cliOk('status'), /^登録: 済み/);
  }
});

test('登録の確かめ: hook をすべて止める指定か、読めない設定がどこかにあると始められず、設定の中身は画面に出ない', (t) => {
  const repo = makeRepo(t);
  const ticket = repo.writeTicket();
  const own = path.join(repo.main, '.claude');
  const full = JSON.parse(fs.readFileSync(path.join(own, 'settings.json'), 'utf8'));
  const secret = '見せない値';
  const off = JSON.stringify({ env: { SAMPLE: secret }, disableAllHooks: true });
  const unreadable = '{"env": {"SAMPLE": "' + secret + '"';
  const places = [
    [own, 'settings.other.json', /（\.claude\/settings\.other\.json）/],
    [own, 'settings-more.json', /（\.claude\/settings-more\.json）/],
    [path.join(repo.home, '.claude'), 'settings.json', /（利用者のフォルダの \.claude\/settings\.json）/],
  ];
  const expectOff = (reason, place) => {
    const result = repo.cli('start', ticket);
    const said = repo.cliOk('status');
    assert.strictEqual(result.status, 1);
    for (const text of [result.stderr, said]) {
      assert.match(text, reason);
      assert.match(text, place);
      assert.ok(!text.includes(secret));
    }
  };
  for (const [folder, name, place] of places) {
    repo.write(folder, { [name]: off });
    expectOff(/すべての hook を止める指定がある/, place);
    for (const text of [unreadable, 'null', '[]', '']) {
      repo.write(folder, { [name]: text });
      expectOff(/設定のファイルを読めない/, place);
    }
    // 止める指定がなければ、ほかの設定があっても始められる。
    for (const data of [{ disableAllHooks: false }, { env: { SAMPLE: secret } }]) {
      repo.write(folder, { [name]: JSON.stringify(data) });
      assert.match(repo.cliOk('status'), /^登録: 済み/);
    }
  }
  // 名前が settings で始まらないファイルは、設定として読まれないので見ない。
  repo.write(own, { 'other.json': off });
  assert.match(repo.cliOk('status'), /^登録: 済み/);

  repo.write(own, { 'settings.json': JSON.stringify({ ...full, disableAllHooks: true }) });
  expectOff(/すべての hook を止める指定がある/, /（\.claude\/settings\.json）/);
  repo.write(own, { 'settings.json': unreadable });
  expectOff(/設定のファイルを読めない/, /（\.claude\/settings\.json）/);
  assert.ok(!fs.existsSync(repo.storeDir));
});

test('完了条件15: 登録がないか足りないと、status のほかは動かず、記録も作られない', (t) => {
  const repo = makeRepo(t);
  const settings = path.join(repo.main, '.claude', 'settings.json');
  const full = JSON.parse(fs.readFileSync(settings, 'utf8'));
  const variants = [
    {},
    { hooks: { PreToolUse: full.hooks.PreToolUse } },
    { hooks: { SubagentStop: full.hooks.SubagentStop } },
    { hooks: { ...full.hooks, PreToolUse: [{ ...full.hooks.PreToolUse[0], matcher: 'Read' }] } },
    { ...full, disableAllHooks: true },
  ];
  const ticket = repo.writeTicket();
  for (const variant of variants) {
    fs.writeFileSync(settings, JSON.stringify(variant));
    for (const args of [['start', ticket], ['change', '1', ticket], ['sync', '1'], ['ci', '1'], ['github', '1', '7'], ['extend', '1'],
      ['accept', '1', 'security'], ['repair', '1'], ['close', '1', '7'], ['search-program', ticket]]) {
      const result = repo.cli(...args);
      assert.strictEqual(result.status, 1, args[0]);
      assert.match(result.stderr, /まだ設定につながれていません/);
    }
    assert.match(repo.cliOk('status'), /登録: 足りない/);
  }
  assert.ok(!fs.existsSync(repo.storeDir));
});

test('完了条件15: 依頼票が1つもなければ、役のふつうの操作は止まらない', (t) => {
  const repo = makeRepo(t);
  const { agent } = repo.agent('executor');
  assert.strictEqual(repo.gate('Write', { file_path: path.join(repo.work, 'src/New.java') }, { agent }).decision, 'pass');
  for (const command of ["git commit -m 'x'", 'rm -f "$TMPDIR/x"', './mvnw test > result.txt', 'git switch -c feat/2-x']) {
    assert.strictEqual(repo.bash(command, { agent }).decision, 'pass', command);
  }
  assert.strictEqual(repo.finish({ ...agent, last_assistant_message: '終わりました' }).decision, 'pass');
});
